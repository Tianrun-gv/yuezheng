package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.ApiException;
import com.yuezheng.common.Input;
import com.yuezheng.config.Me;
import com.yuezheng.entity.*;
import com.yuezheng.mapper.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.*;

/** 佳作：老师推荐，写的人同意，本班才能看到。不带代号和分数，写的人随时可以收回。 */
@Service
@RequiredArgsConstructor
public class ShowcaseService {
    private final Access access;
    private final ShowcaseMapper shows;
    private final Audit audit;

    @Transactional
    public void invite(long versionId, JsonNode body) {
        Access.Paper p = access.paper(versionId, true);
        EssayVersion v = p.version();
        if (v.getPublicationId() == null) throw ApiException.conflict("先把结果发给学生，再推荐");
        Showcase old = find(versionId);
        if (old != null) throw ApiException.conflict(old.getStatus().equals("DECLINED") ? "学生不想分享这一篇" : "这一篇已经推荐过了");
        List<String> found = Input.personal(v.getTitle() + "\n" + v.getContent());
        if (!found.isEmpty()) throw ApiException.conflict("文中好像有" + String.join("、", found) + "，不能分享给全班");
        Showcase s = new Showcase();
        s.setVersionId(versionId);
        s.setTeacherId(Me.now().id());
        s.setNote(Input.text(body, "note", 200, "推荐理由", true));
        s.setStatus("ASKED");
        s.setAskedAt(LocalDateTime.now());
        shows.insert(s);
        audit.me("推荐佳作", access.about(p), s.getNote());
    }

    /** 老师撤下。学生已经说了不愿意的，记录要留着，不能撤了再问。 */
    @Transactional
    public void withdraw(long versionId) {
        Access.Paper p = access.paper(versionId, true);
        Showcase s = find(versionId);
        if (s == null || s.getStatus().equals("DECLINED")) throw ApiException.missing("这条推荐");
        shows.deleteById(s.getId());
        audit.me("撤下佳作", access.about(p), "");
    }

    /** 学生同意、不同意、收回，或者改了主意又同意。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)  // 等到锁以后要看到别人刚写的
    public void decide(long assignmentId, JsonNode body) {
        Access.Paper p = access.mine(assignmentId, Input.integer(body, "n", 1, 10000, "第几版"));
        Showcase s = find(p.version().getId());
        if (s == null) throw ApiException.missing("这条推荐");
        if (body.get("agree") == null || !body.get("agree").isBoolean()) throw ApiException.bad("请选同意还是不同意");
        boolean yes = Input.flag(body, "agree"), was = s.getStatus().equals("SHARED");
        s.setStatus(yes ? "SHARED" : "DECLINED");
        s.setDecidedAt(LocalDateTime.now());
        shows.updateById(s);
        audit.me(yes ? "同意分享" : was ? "收回分享" : "不同意分享", access.about(p), "");
    }

    /** 本班佳作。同一道题自己还没交的先不给看，免得照着写。 */
    public List<Map<String, Object>> list() {
        long me = Me.now().id();
        return shows.shared(me).stream().map(x -> {
            boolean mine = x.studentId() == me, open = x.handed() == 1 || x.dueAt() != null && x.dueAt().isBefore(LocalDateTime.now());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", x.id());
            m.put("topic", x.topic());
            m.put("open", open);
            m.put("mine", mine);
            if (!open || mine) m.put("assignment_id", x.assignmentId());
            if (!open) return m;
            m.put("title", x.title());
            m.put("text", x.content());
            m.put("note", x.note());
            return m;
        }).toList();
    }

    Map<String, Object> of(long versionId) {
        Showcase s = find(versionId);
        return s == null ? null : Map.of("status", s.getStatus(), "note", s.getNote());
    }

    Set<Long> invited() {
        return new HashSet<>(shows.invited(Me.now().id()));
    }

    Set<Long> studentsOf(long assignmentId) {
        return new HashSet<>(shows.studentsOf(assignmentId));
    }

    private Showcase find(long versionId) {
        return shows.selectOne(Wrappers.<Showcase>lambdaQuery().eq(Showcase::getVersionId, versionId));
    }
}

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

/** 学生对结果有疑问，老师回复。改不改分由老师定，仍走原来的改分和更新发布。 */
@Service
@RequiredArgsConstructor
public class QuestionService {
    static final List<String> ABOUT = List.of("内容", "表达", "发展等级", "扣分", "修改建议", "其他");
    private static final int MOST = 5;
    private final Access access;
    private final QuestionMapper questions;
    private final EssayVersionMapper versions;
    private final Audit audit;

    @Transactional(isolation = Isolation.READ_COMMITTED)  // 等到锁以后要看到别人刚写的
    public void ask(long assignmentId, JsonNode body) {
        Access.Paper p = access.mine(assignmentId, null);
        long id = p.version().getId();
        if (p.version().getPublicationId() == null) throw ApiException.conflict("老师还没有评好，等看到结果再问");
        String about = Input.pick(ABOUT, body, "about", "想问的是哪一项"), text = Input.text(body, "text", 300, "疑问", true);
        List<Question> before = questions.selectList(Wrappers.<Question>lambdaQuery().eq(Question::getVersionId, id));
        if (before.stream().anyMatch(q -> q.getReply() == null)) throw ApiException.conflict("上一个问题老师还没有回复，等回复了再问");
        if (before.size() >= MOST) throw ApiException.conflict("这一版已经问了 " + MOST + " 次，请当面找老师聊聊");
        Question q = new Question();
        q.setVersionId(id);
        q.setAbout(about);
        q.setContent(text);
        q.setAskedAt(LocalDateTime.now());
        questions.insert(q);
        audit.me("提出疑问", access.about(p), about + "：" + text);
    }

    @Transactional
    public void reply(long versionId, JsonNode body) {
        Access.Paper p = access.paper(versionId, true);
        Question q = questions.selectById(Input.id(body, "question_id", "要回复的问题"));
        // 学生交了新版，也可以在新版的页面回复旧版的问题
        if (q == null || !versions.selectById(q.getVersionId()).getEssayId().equals(p.essay().getId())) throw ApiException.missing("这个问题");
        String text = Input.text(body, "reply", 500, "回复", true);
        int done = questions.update(null, Wrappers.<Question>lambdaUpdate().eq(Question::getId, q.getId()).isNull(Question::getReply)
                .set(Question::getReply, text).set(Question::getTeacherId, Me.now().id()).set(Question::getRepliedAt, LocalDateTime.now()));
        if (done == 0) throw ApiException.conflict("这个问题已经回复过了");
        audit.me("回复疑问", access.about(p), text);
    }

    /** 一篇作文的全部疑问，老师和写作文的学生都看这一份。 */
    List<Map<String, Object>> of(long essayId) {
        Map<Long, Integer> n = new HashMap<>();
        return questions.ofEssay(essayId).stream().map(q -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", q.getId());
            m.put("n", n.computeIfAbsent(q.getVersionId(), k -> versions.selectById(k).getN()));
            m.put("about", q.getAbout());
            m.put("text", q.getContent());
            m.put("asked_at", q.getAskedAt());
            m.put("reply", q.getReply());
            m.put("replied_at", q.getRepliedAt());
            return m;
        }).toList();
    }

    /** 我的班里等回复的：作业 → 学生。 */
    Map<Long, Set<Long>> open() {
        Map<Long, Set<Long>> out = new HashMap<>();
        questions.open(Me.now().id()).forEach(o -> out.computeIfAbsent(o.assignmentId(), k -> new HashSet<>()).add(o.studentId()));
        return out;
    }

    /** 我各次作业最近一条疑问：waiting 等回复 / replied 回复了。 */
    Map<Long, String> mine() {
        Map<Long, String> out = new HashMap<>();
        questions.mine(Me.now().id()).forEach(q -> out.put(q.assignmentId(), q.replied() == 1 ? "replied" : "waiting"));
        return out;
    }
}

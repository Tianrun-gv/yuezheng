package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.ApiException;
import com.yuezheng.common.Input;
import com.yuezheng.common.Json;
import com.yuezheng.config.Me;
import com.yuezheng.entity.*;
import com.yuezheng.mapper.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.*;

/** 学生写作、存草稿、提交、看结果。这里返回的东西学生都看得到，不能带上 AI 草稿、疑点和范文。 */
@Service
@RequiredArgsConstructor
public class EssayService {
    private final Access access;
    private final AssignmentMapper assignments;
    private final TopicMapper topics;
    private final EssayMapper essays;
    private final EssayVersionMapper versions;
    private final PublicationMapper publications;
    private final WritingDraftMapper drafts;
    private final ClazzMemberMapper members;
    private final UserMapper users;
    private final AiClient ai;
    private final GradingQueue queue;
    private final Audit audit;
    private final QuestionService questions;
    private final ShowcaseService shows;
    private final PhotoService photos;

    public List<Map<String, Object>> mine() {
        List<Long> clazzes = members.clazzesOf(Me.now().id()).stream().map(Clazz::getId).toList();
        if (clazzes.isEmpty()) return List.of();
        List<Assignment> list = assignments.selectList(Wrappers.<Assignment>lambdaQuery().in(Assignment::getClazzId, clazzes).orderByDesc(Assignment::getCreatedAt).orderByDesc(Assignment::getId));
        if (list.isEmpty()) return List.of();
        Map<Long, EssayVersionMapper.Progress> at = new HashMap<>();
        versions.latest(list.stream().map(Assignment::getId).toList(), Me.now().id()).forEach(p -> at.put(p.assignmentId(), p));
        Set<Long> writing = new HashSet<>();
        drafts.selectList(Wrappers.<WritingDraft>lambdaQuery().eq(WritingDraft::getStudentId, Me.now().id())).forEach(d -> writing.add(d.getAssignmentId()));
        Map<Long, String> asked = questions.mine();
        Set<Long> invited = shows.invited();
        return list.stream().map(a -> {
            EssayVersionMapper.Progress p = at.get(a.getId());
            Map<String, Object> m = head(a);
            m.put("topic", topics.selectById(a.getTopicId()).getName());
            m.put("state", p == null || p.versionId() == null ? writing.contains(a.getId()) ? "writing" : "new" : p.finalScore() != null ? "published" : "reviewing");
            m.put("final", p == null ? null : p.finalScore());
            m.put("n", p == null ? null : p.n());
            m.put("asked", asked.get(a.getId()));
            m.put("invited", invited.contains(a.getId()));
            return m;
        }).toList();
    }

    public Map<String, Object> view(long assignmentId) {
        Assignment a = access.assignment(assignmentId);
        Map<String, Object> m = head(a);
        m.put("guide", GuideService.allowed(a));
        m.put("topic", TopicService.open(topics.selectById(a.getTopicId())));
        Essay e = find(a.getId(), Me.now().id());
        List<Map<String, Object>> list = new ArrayList<>();
        if (e != null) for (EssayVersion v : versions.selectList(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getEssayId, e.getId()).orderByAsc(EssayVersion::getN))) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("n", v.getN());
            x.put("title", v.getTitle());
            x.put("text", v.getContent());
            x.put("submitted_at", v.getSubmittedAt());
            Publication p = v.getPublicationId() == null ? null : publications.selectById(v.getPublicationId());
            x.put("published_at", p == null ? null : p.getPublishedAt());
            x.put("result", p == null ? null : Json.read(p.getContent()));
            x.put("share", shows.of(v.getId()));
            x.put("photos", photos.of(v.getId()));
            list.add(x);
        }
        m.put("versions", list);
        m.put("questions", e == null ? List.of() : questions.of(e.getId()));
        WritingDraft d = writing(a.getId());
        m.put("writing", d == null ? null : Map.of("title", d.getTitle(), "text", d.getContent(), "saved_at", d.getUpdatedAt()));
        return m;
    }

    private static Map<String, Object> head(Assignment a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("due_at", a.getDueAt());
        m.put("timed", a.getTimed());
        m.put("closed", closed(a));
        return m;
    }

    private static boolean closed(Assignment a) {
        return a.getDueAt() != null && a.getDueAt().isBefore(LocalDateTime.now());
    }

    @Transactional
    public Map<String, Object> saveWriting(long assignmentId, JsonNode body) {
        access.assignment(assignmentId);
        String title = Input.text(body, "title", 60, "标题").replace("\n", " "), text = Input.text(body, "text", 4000, "正文");
        WritingDraft d = writing(assignmentId);
        boolean fresh = d == null;
        if (fresh) d = new WritingDraft();
        d.setAssignmentId(assignmentId);
        d.setStudentId(Me.now().id());
        d.setTitle(title);
        d.setContent(text);
        d.setUpdatedAt(LocalDateTime.now());
        if (fresh) drafts.insert(d);
        else drafts.updateById(d);
        return Map.of("saved_at", d.getUpdatedAt());
    }

    /** 边写边数字数。规则和评分时一样。 */
    public JsonNode check(long assignmentId, JsonNode body) {
        Assignment a = access.assignment(assignmentId);
        JsonNode r = ai.inspect(Map.of("min_chars", topics.selectById(a.getTopicId()).getMinChars()), Input.text(body, "title", 60, "标题"), Input.text(body, "text", 4000, "正文"));
        return Json.tree(Map.of("chars", r.path("chars"), "min_chars", r.path("min_chars"), "short_by", r.path("short_by"), "title_missing", r.path("title_missing")));
    }

    @Transactional
    public Map<String, Object> submit(long assignmentId, JsonNode body) {
        Assignment a = access.assignment(assignmentId);
        long me = Me.now().id();
        if (closed(a) && find(a.getId(), me) == null) throw ApiException.conflict("这次作业已经截止了，请联系老师");
        Map<String, Object> made = add(a, me, body);
        drafts.delete(Wrappers.<WritingDraft>lambdaQuery().eq(WritingDraft::getAssignmentId, assignmentId).eq(WritingDraft::getStudentId, me));
        return made;
    }

    /** 老师替学生录入，截止后也可以。 */
    @Transactional
    public Map<String, Object> enter(long assignmentId, JsonNode body) {
        Assignment a = access.assignment(assignmentId);
        long student = Input.id(body, "student_id", "学生");
        User u = users.selectById(student);
        if (u == null || !u.getRole().equals("STUDENT") || members.belongs(a.getClazzId(), student) == 0) throw ApiException.missing("这位学生");
        return add(a, student, body);
    }

    private Map<String, Object> add(Assignment a, long student, JsonNode body) {
        String title = Input.text(body, "title", 60, "标题").replace("\n", " "), text = Input.text(body, "text", 4000, "正文", true);
        List<String> found = Input.personal(title + "\n" + text);
        if (!found.isEmpty() && !Input.flag(body, "confirmed"))
            throw new ApiException(422, "文中好像有" + String.join("、", found) + "。题目要求不泄露个人信息，建议先删掉", Map.of("personal", found));
        Essay e = find(a.getId(), student);
        int n = 1;
        if (e == null) {
            e = new Essay();
            e.setAssignmentId(a.getId());
            e.setStudentId(student);
            e.setCreatedAt(LocalDateTime.now());
            essays.insert(e);
        } else {
            EssayVersion last = versions.selectList(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getEssayId, e.getId()).orderByDesc(EssayVersion::getN).last("LIMIT 1")).get(0);
            if (last.getPublicationId() == null) throw ApiException.conflict("上一版老师还在评阅，评完再交");
            if (last.getTitle().equals(title) && last.getContent().equals(text)) throw ApiException.conflict("和上一版一样，还没有修改");
            n = last.getN() + 1;
        }
        EssayVersion v = new EssayVersion();
        v.setEssayId(e.getId());
        v.setN(n);
        v.setTitle(title);
        v.setContent(text);
        v.setStatus("queued");
        v.setTries(0);
        v.setSubmittedAt(LocalDateTime.now());
        versions.insert(v);
        photos.attach(a.getId(), student, v.getId());
        audit.me(student == Me.now().id() ? "提交作文" : "录入作文", new Audit.About(a.getClazzId(), v.getId(), a.getTopicId(),
                users.selectById(student).getName() + "，《" + topics.selectById(a.getTopicId()).getName() + "》第 " + n + " 版"), "");
        afterCommit(queue::wake);
        return Map.of("id", v.getId(), "n", n);
    }

    static void afterCommit(Runnable run) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                run.run();
            }
        });
    }

    private Essay find(long assignment, long student) {
        return essays.selectOne(Wrappers.<Essay>lambdaQuery().eq(Essay::getAssignmentId, assignment).eq(Essay::getStudentId, student));
    }

    private WritingDraft writing(long assignment) {
        return drafts.selectOne(Wrappers.<WritingDraft>lambdaQuery().eq(WritingDraft::getAssignmentId, assignment).eq(WritingDraft::getStudentId, Me.now().id()));
    }
}

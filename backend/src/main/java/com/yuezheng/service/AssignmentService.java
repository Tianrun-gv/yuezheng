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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;

/** 老师布置作业、看全班进度、查记录、导出改过的例子。 */
@Service
@RequiredArgsConstructor
public class AssignmentService {
    private final Access access;
    private final AssignmentMapper assignments;
    private final ClazzMemberMapper members;
    private final ClazzMapper clazzes;
    private final TopicMapper topics;
    private final EssayMapper essays;
    private final EssayVersionMapper versions;
    private final AiDraftMapper drafts;
    private final WritingDraftMapper writings;
    private final PhotoMapper photos;
    private final AuditLogMapper logs;
    private final TopicService topicService;
    private final ReviewStore store;
    private final Audit audit;
    private final GuideService guide;
    private final QuestionService questions;
    private final ShowcaseService shows;

    /** 我的班和这些班的作业，每次作业带各状态的人数。 */
    public Map<String, Object> home() {
        List<Clazz> mine = members.clazzesOf(Me.now().id());
        List<Assignment> list = mine.isEmpty() ? List.of() : assignments.selectList(Wrappers.<Assignment>lambdaQuery()
                .in(Assignment::getClazzId, mine.stream().map(Clazz::getId).toList()).orderByDesc(Assignment::getCreatedAt).orderByDesc(Assignment::getId));
        Map<Long, Map<String, Integer>> count = new HashMap<>();
        if (!list.isEmpty()) versions.latest(list.stream().map(Assignment::getId).toList(), null)
                .forEach(p -> count.computeIfAbsent(p.assignmentId(), k -> new TreeMap<>()).merge(state(p), 1, Integer::sum));
        Map<Long, Set<Long>> asking = questions.open();
        return Map.of(
                "clazzes", mine.stream().map(c -> Map.of("id", c.getId(), "name", c.getName(),
                        "students", members.people(c.getId(), "STUDENT").stream().map(u -> Map.of("id", u.getId(), "name", u.getName())).toList())).toList(),
                "assignments", list.stream().map(a -> {
                    Map<String, Object> m = head(a);
                    m.put("counts", count.getOrDefault(a.getId(), Map.of()));
                    m.put("asking", asking.getOrDefault(a.getId(), Set.of()).size());
                    return m;
                }).toList());
    }

    private Map<String, Object> head(Assignment a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("topic_id", a.getTopicId());
        m.put("topic", topics.selectById(a.getTopicId()).getName());
        m.put("clazz_id", a.getClazzId());
        m.put("clazz", clazzes.selectById(a.getClazzId()).getName());
        m.put("due_at", a.getDueAt());
        m.put("timed", a.getTimed());
        m.put("allow_guide", a.getAllowGuide());
        m.put("created_at", a.getCreatedAt());
        return m;
    }

    /** none 没交 / queued / running / waiting / error / attention 有疑点 / ready 等老师确认 / published */
    private static String state(EssayVersionMapper.Progress p) {
        if (p.versionId() == null) return "none";
        if (p.finalScore() != null) return "published";
        if (!p.status().equals("done")) return p.status();
        return p.draftStatus().equals("ready") ? "ready" : p.draftStatus().equals("manual") ? "waiting" : "attention";
    }

    public Map<String, Object> view(long id) {
        Map<String, Object> m = head(access.assignment(id));
        Map<Long, Map<String, Object>> guided = guide.used(id);
        Set<Long> asking = questions.open().getOrDefault(id, Set.of()), shared = shows.studentsOf(id);
        m.put("rows", versions.latest(List.of(id), null).stream().map(p -> {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("student_id", p.studentId());
            x.put("student", p.student());
            x.put("version_id", p.versionId());
            x.put("n", p.n());
            x.put("title", p.title());
            x.put("state", state(p));
            x.put("asking", asking.contains(p.studentId()));
            x.put("shared", shared.contains(p.studentId()));
            Map<String, Object> g = guided.getOrDefault(p.studentId(), Map.of("rounds", 0, "care", false));
            x.put("rounds", g.get("rounds"));
            x.put("care", g.get("care"));
            JsonNode o = Json.read(p.outcome());
            x.put("final", p.finalScore() != null ? p.finalScore() : o != null && o.path("ready").asBoolean() ? (Object) o.path("final").asInt() : null);
            return x;
        }).toList());
        return m;
    }

    @Transactional
    public long save(Long id, JsonNode body) {
        Assignment a;
        if (id == null) {
            a = new Assignment();
            a.setTopicId(access.topic(Input.id(body, "topic_id", "题目")).getId());
            a.setClazzId(Input.id(body, "clazz_id", "班级"));
            access.inClazz(a.getClazzId());
            a.setTeacherId(Me.now().id());
            a.setCreatedAt(LocalDateTime.now());
        } else {
            a = access.assignment(id);
        }
        a.setDueAt(due(Input.text(body, "due_at", 30, "截止时间"), a.getDueAt()));
        a.setTimed(Input.flag(body, "timed"));
        a.setAllowGuide(Input.flag(body, "allow_guide") && !a.getTimed());
        if (id == null) assignments.insert(a);
        else assignments.updateById(a);
        audit.me(id == null ? "布置作业" : "修改作业", about(a), a.getDueAt() == null ? "不限时间" : "截止 " + a.getDueAt().toString().replace('T', ' '));
        return a.getId();
    }

    private static LocalDateTime due(String s, LocalDateTime before) {
        if (s.isEmpty()) return null;
        try {
            LocalDateTime t = LocalDateTime.parse(s);
            if (!t.equals(before) && t.isBefore(LocalDateTime.now())) throw ApiException.bad("截止时间已经过了");
            return t;
        } catch (DateTimeParseException e) {
            throw ApiException.bad("截止时间的格式不对");
        }
    }

    @Transactional
    public void remove(long id) {
        Assignment a = access.assignment(id);
        if (essays.selectCount(Wrappers.<Essay>lambdaQuery().eq(Essay::getAssignmentId, id)) > 0
                || writings.selectCount(Wrappers.<WritingDraft>lambdaQuery().eq(WritingDraft::getAssignmentId, id)) > 0 || guide.started(id)
                || photos.selectCount(Wrappers.<Photo>lambdaQuery().eq(Photo::getAssignmentId, id)) > 0)
            throw ApiException.conflict("已经有学生在写或者交过了，不能删除");
        assignments.deleteById(id);
        audit.me("删除作业", about(a), "");
    }

    private Audit.About about(Assignment a) {
        return new Audit.About(a.getClazzId(), null, a.getTopicId(), "《" + topics.selectById(a.getTopicId()).getName() + "》，" + clazzes.selectById(a.getClazzId()).getName());
    }

    /** 自己班的记录，和自己做过的事。 */
    public List<AuditLog> logs() {
        List<Long> mine = members.clazzesOf(Me.now().id()).stream().map(Clazz::getId).toList();
        return logs.selectList(Wrappers.<AuditLog>lambdaQuery().and(w -> {
            w.eq(AuditLog::getWhoId, Me.now().id());
            if (!mine.isEmpty()) w.or().in(AuditLog::getClazzId, mine);
        }).orderByDesc(AuditLog::getId).last("LIMIT 300"));
    }

    /** 老师改过分或错别字的作文，导出成题集，以后改流程时拿来复查。 */
    public JsonNode regression() {
        ArrayNode cases = Json.array();
        List<Long> mine = members.clazzesOf(Me.now().id()).stream().map(Clazz::getId).toList();
        if (mine.isEmpty()) return cases;
        for (Assignment a : assignments.selectList(Wrappers.<Assignment>lambdaQuery().in(Assignment::getClazzId, mine).orderByAsc(Assignment::getId)))
            for (Essay e : essays.selectList(Wrappers.<Essay>lambdaQuery().eq(Essay::getAssignmentId, a.getId())))
                for (EssayVersion v : versions.selectList(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getEssayId, e.getId()).eq(EssayVersion::getStatus, "done"))) {
                    ObjectNode one = regressionCase(a, v);
                    if (one != null) cases.add(one);
                }
        return cases;
    }

    private ObjectNode regressionCase(Assignment a, EssayVersion v) {
        AiDraft d = drafts.selectById(v.getDraftId());
        JsonNode draft = Json.read(d.getContent());
        TeacherReview r = store.get(v.getId());
        JsonNode o = Json.read(r.getOutcome());
        ArrayNode fixed = Json.array(), wrong = Json.array(), typos = Json.array();
        store.items(v.getId()).forEach((dim, i) -> {
            JsonNode ai = draft.path("items").path(dim).path("score");
            if (i.getReason() != null && ai.isInt())
                fixed.addObject().put("item", dim).put("ai", ai.asInt()).put("teacher", i.getScore()).put("reason", i.getReason()).put("note", i.getNote());
        });
        Set<String> off = ReviewStore.strings(r.getOffTypos());
        draft.path("typos").forEach(t -> {
            if (off.contains(ReviewStore.key(t))) wrong.addObject().set("wrong", t.path("wrong")).set("right", t.path("right"));
        });
        if (!o.path("ready").asBoolean() || fixed.isEmpty() && wrong.isEmpty() && Json.read(r.getMoreTypos()).isEmpty()) return null;
        ReviewStore.activeTypos(draft, r).forEach(t -> typos.add(t.path("wrong")));
        ObjectNode c = Json.object().put("id", "R-" + v.getId()).put("kind", "老师改过");
        c.set("topic", Json.tree(topicService.pack(topics.selectById(a.getTopicId()))));
        c.putObject("essay").put("title", v.getTitle()).put("text", v.getContent());
        ObjectNode gold = c.putObject("gold");
        gold.set("scores", o.path("scores"));
        gold.set("final", o.path("final"));
        gold.set("typos", typos);
        c.set("changes", fixed);
        c.set("false_typos", wrong);
        c.put("model", d.getModel()).put("version", d.getGrader());
        return c;
    }
}

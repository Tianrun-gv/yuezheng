package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.Json;
import com.yuezheng.config.Me;
import com.yuezheng.entity.*;
import com.yuezheng.mapper.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.*;

/** 班级情况和学生成长。都只用已经发布的结果，AI 草稿不算进去。 */
@Service
@RequiredArgsConstructor
public class StatsService {
    private final Access access;
    private final ClazzMemberMapper members;
    private final AssignmentMapper assignments;
    private final TopicMapper topics;
    private final EssayMapper essays;
    private final EssayVersionMapper versions;
    private final PublicationMapper publications;
    private final AiDraftMapper drafts;
    private final ReviewStore store;
    private final UserMapper users;

    /** 一个班历次作业的进度，按布置的先后。 */
    public List<Map<String, Object>> clazz(long id) {
        access.inClazz(id);
        List<Assignment> list = assignments.selectList(Wrappers.<Assignment>lambdaQuery().eq(Assignment::getClazzId, id)
                .orderByDesc(Assignment::getCreatedAt).orderByDesc(Assignment::getId));
        if (list.isEmpty()) return List.of();
        Map<Long, List<EssayVersionMapper.Progress>> at = new HashMap<>();
        versions.latest(list.stream().map(Assignment::getId).toList(), null).forEach(p -> at.computeIfAbsent(p.assignmentId(), k -> new ArrayList<>()).add(p));
        return list.stream().map(a -> {
            List<EssayVersionMapper.Progress> rows = at.getOrDefault(a.getId(), List.of());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("topic", topics.selectById(a.getTopicId()).getName());
            m.put("created_at", a.getCreatedAt());
            m.put("total", rows.size());
            m.put("missing", rows.stream().filter(p -> p.versionId() == null).map(EssayVersionMapper.Progress::student).toList());
            m.put("handed", rows.stream().filter(p -> p.versionId() != null).count());
            m.put("published", rows.stream().filter(p -> p.everPublished()).count());
            return m;
        }).toList();
    }

    /** 一次作业里每个学生最近一次发布的结果。怎么分组、怎么画由页面决定。 */
    public Map<String, Object> assignment(long id) {
        access.assignment(id);
        List<Map<String, Object>> rows = new ArrayList<>();
        int same = 0, up = 0, down = 0;
        Map<String, Integer> reasons = new TreeMap<>();
        for (Essay e : essays.selectList(Wrappers.<Essay>lambdaQuery().eq(Essay::getAssignmentId, id).orderByAsc(Essay::getStudentId))) {
            List<EssayVersion> done = published(e);
            if (done.isEmpty()) continue;
            EssayVersion v = done.get(done.size() - 1);
            JsonNode r = Json.read(publications.selectById(v.getPublicationId()).getContent());
            Map<String, Object> m = brief(r);
            m.put("version_id", v.getId());
            m.put("student", users.selectById(e.getStudentId()).getName());
            m.put("typos", r.path("typos"));
            m.put("advice", problems(r));
            rows.add(m);
            JsonNode ai = Json.read(drafts.selectById(v.getDraftId()).getContent()).path("items");
            Map<String, TeacherReviewItem> mine = store.items(v.getId());
            for (String d : ReviewStore.DIMS) {
                if (!ai.path(d).path("score").isInt()) continue;
                int gap = r.path("items").path(d).path("score").asInt() - ai.path(d).path("score").asInt();
                if (gap == 0) same++;
                else if (gap > 0) up++;
                else down++;
                TeacherReviewItem i = mine.get(d);
                if (gap != 0 && i != null && i.getReason() != null) reasons.merge(i.getReason(), 1, Integer::sum);
            }
        }
        return Map.of("rows", rows, "ai", Map.of("same", same, "up", up, "down", down, "reasons", reasons));
    }

    /** 我自己的历次作文，从早到晚。只有发布过的。 */
    public List<Map<String, Object>> growth() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Essay e : essays.selectList(Wrappers.<Essay>lambdaQuery().eq(Essay::getStudentId, Me.now().id()).orderByAsc(Essay::getCreatedAt).orderByAsc(Essay::getId))) {
            List<EssayVersion> done = published(e);
            if (done.isEmpty()) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.getAssignmentId());
            m.put("topic", topics.selectById(assignments.selectById(e.getAssignmentId()).getTopicId()).getName());
            m.put("versions", done.stream().map(v -> {
                JsonNode r = Json.read(publications.selectById(v.getPublicationId()).getContent());
                Map<String, Object> x = brief(r);
                x.put("n", v.getN());
                x.put("title", v.getTitle());
                x.put("submitted_at", v.getSubmittedAt());
                x.put("typos", r.path("typos"));
                x.put("advice", problems(r));
                x.put("note", r.path("note"));
                x.put("followup", r.path("followup").isArray() ? r.path("followup") : Json.array());
                return x;
            }).toList());
            out.add(m);
        }
        return out;
    }

    private List<EssayVersion> published(Essay e) {
        return versions.selectList(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getEssayId, e.getId()).isNotNull(EssayVersion::getPublicationId).orderByAsc(EssayVersion::getN));
    }

    private static Map<String, Object> brief(JsonNode result) {
        Map<String, Object> m = new LinkedHashMap<>(), scores = new LinkedHashMap<>();
        for (String d : ReviewStore.DIMS) scores.put(d, result.path("items").path(d).path("score"));
        m.put("scores", scores);
        m.put("final", result.path("total").path("final"));
        m.put("deductions", result.path("deductions"));
        return m;
    }

    /** 问题里说到“这一句”时，带上是哪一句。 */
    private static List<Map<String, String>> problems(JsonNode result) {
        return result.path("advice").valueStream().map(a -> {
            String p = a.path("problem").asString();
            return Map.of("problem", p, "quote", p.contains("这一句") || p.contains("这几句") ? a.path("quote").asString("") : "");
        }).toList();
    }
}

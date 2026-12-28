package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.ApiException;
import com.yuezheng.common.Input;
import com.yuezheng.common.Json;
import com.yuezheng.entity.*;
import com.yuezheng.mapper.*;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.util.*;

/** 改稿核对：上次发布的建议，这一版改了没有。AI 先判断，老师确认过的才发给学生。 */
@Service
@RequiredArgsConstructor
public class RecheckService {
    static final List<String> STATES = List.of("改好了", "改了一些", "没改");
    private static final Logger log = LoggerFactory.getLogger(RecheckService.class);
    private final RecheckMapper rechecks;
    private final EssayVersionMapper versions;
    private final PublicationMapper publications;
    private final AiClient ai;
    private final Audit audit;

    /** 评分前先核对。没有上一版、上一版没有建议、已经核对过，都不用做。没做成也不影响评分。 */
    void run(EssayVersion v) {
        try {
            if (v.getN() < 2 || rechecks.selectById(v.getId()) != null) return;
            EssayVersion old = versions.selectList(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getEssayId, v.getEssayId()).lt(EssayVersion::getN, v.getN())
                    .isNotNull(EssayVersion::getPublicationId).orderByDesc(EssayVersion::getN).last("LIMIT 1")).stream().findFirst().orElse(null);
            if (old == null) return;
            JsonNode advice = Json.read(publications.selectById(old.getPublicationId()).getContent()).path("advice");
            if (advice.isEmpty()) return;
            put(v, old, advice, ai.recheck(Map.of("old", essay(old), "new", essay(v), "advice", advice)));
        } catch (RuntimeException e) {
            log.warn("第 {} 篇的改稿核对没有做成", v.getId(), e);
        }
    }

    Recheck put(EssayVersion v, EssayVersion old, JsonNode advice, JsonNode got) {
        ArrayNode list = Json.array();
        for (int i = 0; i < advice.size(); i++) {
            ObjectNode one = list.addObject();
            for (String k : List.of("problem", "suggestion", "quote")) one.set(k, advice.get(i).path(k));
            JsonNode g = got.path("items").path(i);
            one.put("state", g.path("state").isString() ? g.path("state").asString() : null);
            one.set("changes", g.path("changes").isArray() ? g.path("changes") : Json.array());
        }
        Recheck r = new Recheck();
        r.setVersionId(v.getId());
        r.setBaseId(old.getId());
        r.setContent(Json.write(list));
        r.setTeacher("{}");
        r.setCreatedAt(LocalDateTime.now());
        rechecks.insert(r);
        return r;
    }

    private static Map<String, String> essay(EssayVersion v) {
        return Map.of("title", v.getTitle(), "text", v.getContent());
    }

    /** 老师看的：AI 的判断和自己的结论都有。 */
    Map<String, Object> view(long version) {
        Recheck r = rechecks.selectById(version);
        if (r == null) return null;
        return Map.of("n", versions.selectById(r.getBaseId()).getN(), "items", Json.read(r.getContent()), "teacher", Json.read(r.getTeacher()));
    }

    /** 老师确认。body 是 {index, state}；all 表示其余的都同意 AI 的判断。 */
    void confirm(long version, JsonNode body, Audit.About about) {
        Recheck r = rechecks.selectById(version);
        if (r == null) throw ApiException.missing("改稿核对");
        JsonNode items = Json.read(r.getContent());
        ObjectNode mine = (ObjectNode) Json.read(r.getTeacher());
        if (Input.flag(body, "all")) {
            int n = 0;
            for (int i = 0; i < items.size(); i++)
                if (items.get(i).path("state").isString() && !mine.has(String.valueOf(i))) {
                    mine.put(String.valueOf(i), items.get(i).path("state").asString());
                    n++;
                }
            if (n == 0) throw ApiException.conflict("没有还要确认的");
            audit.me("确认改稿核对", about, "同意 AI 的 " + n + " 条判断");
        } else {
            int i = Input.integer(body, "index", 0, items.size() - 1, "建议的序号");
            String state = Input.pick(STATES, body, "state", "结论"), was = items.get(i).path("state").isString() ? items.get(i).path("state").asString() : "没有判断";
            mine.put(String.valueOf(i), state);
            audit.me(state.equals(was) ? "确认改稿核对" : "更正改稿核对", about, items.get(i).path("problem").asString() + "：AI " + was + "，老师 " + state);
        }
        r.setTeacher(Json.write(mine));
        rechecks.updateById(r);
    }

    /** 发给学生的内容里加上老师确认过的几条。一条都没确认就什么也不加。 */
    ObjectNode attach(long version, ObjectNode result) {
        Recheck r = rechecks.selectById(version);
        if (r == null) return result;
        JsonNode items = Json.read(r.getContent()), mine = Json.read(r.getTeacher());
        ArrayNode list = Json.array();
        for (int i = 0; i < items.size(); i++) {
            JsonNode state = mine.path(String.valueOf(i));
            if (!state.isString()) continue;
            ObjectNode one = list.addObject();
            one.set("problem", items.get(i).path("problem"));
            one.set("quote", items.get(i).path("quote"));
            one.set("state", state);
            // 老师说没改的，就不再摆 AI 找到的改动
            one.set("changes", state.asString().equals("没改") ? Json.array() : items.get(i).path("changes"));
        }
        if (!list.isEmpty()) result.set("followup", list);
        return result;
    }
}

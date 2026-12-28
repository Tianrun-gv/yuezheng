package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.Json;
import com.yuezheng.entity.TeacherReview;
import com.yuezheng.entity.TeacherReviewItem;
import com.yuezheng.mapper.TeacherReviewItemMapper;
import com.yuezheng.mapper.TeacherReviewMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.util.*;

/** 老师的意见怎么存，合起来怎么算总分。加减在 Python 的 rules.settle 里，这里只准备数据。 */
@Component
@RequiredArgsConstructor
public class ReviewStore {
    static final List<String> DIMS = List.of("内容", "表达", "发展等级");
    private final TeacherReviewMapper reviews;
    private final TeacherReviewItemMapper items;
    private final AiClient ai;

    /** 有了新草稿，老师的意见从头开始。 */
    void reset(long version) {
        items.delete(Wrappers.<TeacherReviewItem>lambdaQuery().eq(TeacherReviewItem::getVersionId, version));
        reviews.deleteById(version);
        TeacherReview r = new TeacherReview();
        r.setVersionId(version);
        r.setAccepted(false);
        r.setPunct(0);
        r.setShowStem(true);
        r.setNote("");
        r.setOffTypos("[]");
        r.setMoreTypos("[]");
        r.setOffAdvice("[]");
        r.setUpdatedAt(LocalDateTime.now());
        reviews.insert(r);
    }

    TeacherReview get(long version) {
        return reviews.selectById(version);
    }

    void save(TeacherReview r) {
        r.setUpdatedAt(LocalDateTime.now());
        reviews.updateById(r);
    }

    Map<String, TeacherReviewItem> items(long version) {
        Map<String, TeacherReviewItem> m = new HashMap<>();
        items.selectList(Wrappers.<TeacherReviewItem>lambdaQuery().eq(TeacherReviewItem::getVersionId, version)).forEach(i -> m.put(i.getDim(), i));
        return m;
    }

    void put(TeacherReviewItem i) {
        if (i.getId() == null) items.insert(i);
        else items.updateById(i);
    }

    void drop(TeacherReviewItem i) {
        items.deleteById(i.getId());
    }

    static String key(JsonNode typo) {
        return typo.path("start").asInt() + "-" + typo.path("end").asInt();
    }

    static Set<String> strings(String json) {
        Set<String> out = new LinkedHashSet<>();
        Json.read(json).forEach(x -> out.add(x.asString()));
        return out;
    }

    /** 老师没有取消的错别字，加上老师补的。 */
    static List<JsonNode> activeTypos(JsonNode draft, TeacherReview r) {
        Set<String> off = strings(r.getOffTypos());
        List<JsonNode> out = new ArrayList<>();
        draft.path("typos").forEach(t -> {
            if (!off.contains(key(t))) out.add(t);
        });
        Json.read(r.getMoreTypos()).forEach(out::add);
        return out;
    }

    /** 按老师目前的意见重算总分并存下来。 */
    JsonNode settle(long version, JsonNode draft) {
        TeacherReview r = get(version);
        JsonNode o = outcome(draft, r, items(version));
        r.setOutcome(Json.write(o));
        save(r);
        return o;
    }

    private JsonNode outcome(JsonNode draft, TeacherReview r, Map<String, TeacherReviewItem> mine) {
        Map<String, Integer> scores = new LinkedHashMap<>();
        ArrayNode waiting = Json.array();
        boolean doubt = draft.path("status").asString().equals("attention") && !r.getAccepted();
        for (String d : DIMS) {
            JsonNode a = draft.path("items").path(d).path("score");
            Integer s = mine.containsKey(d) ? mine.get(d).getScore() : a.isInt() ? Integer.valueOf(a.asInt()) : null;
            if (s == null || doubt && !mine.containsKey(d)) waiting.add(d);
            else scores.put(d, s);
        }
        ObjectNode o = Json.object();
        if (!waiting.isEmpty()) {
            o.put("ready", false).set("waiting", waiting);
            return o;
        }
        Set<String> typos = new HashSet<>();  // 同一个错字重复不计
        activeTypos(draft, r).forEach(t -> typos.add(t.path("wrong").asString() + "\0" + t.path("right").asString()));
        JsonNode rules = draft.path("rules"), s = ai.settle(scores, rules, typos.size(), r.getPunct());
        o.put("ready", true);
        for (String k : List.of("base", "deduct", "final", "notes", "scores", "grades")) o.set(k, s.path(k));
        ObjectNode x = o.putObject("deductions");
        for (String k : List.of("chars", "min_chars", "short_by", "short_points", "title_missing", "title_points")) x.set(k, rules.path(k));
        x.put("typo_count", typos.size());
        x.set("typo_points", s.path("typo_points"));
        x.set("punct_points", s.path("punct_points"));
        return o;
    }

    /** 学生能看到的内容。逐项列出，草稿里的其他东西不会带过去。 */
    static ObjectNode result(JsonNode draft, TeacherReview r, Map<String, TeacherReviewItem> mine, JsonNode o) {
        ObjectNode out = Json.object();
        ObjectNode items = out.putObject("items");
        for (String d : DIMS) {
            JsonNode a = draft.path("items").path(d);
            TeacherReviewItem m = mine.get(d);
            ObjectNode i = items.putObject(d);
            i.set("score", o.path("scores").path(d));
            i.set("grade", o.path("grades").path(d));
            i.put("reason", m != null && m.getComment() != null ? m.getComment() : a.path("reason").asString(""));
            ArrayNode q = i.putArray("quotes");
            a.path("quotes").forEach(x -> q.add(only(x, "text", "start", "end")));
        }
        out.set("total", only(o, "base", "deduct", "final", "notes"));
        out.set("deductions", o.path("deductions"));
        ArrayNode typos = out.putArray("typos");
        activeTypos(draft, r).forEach(t -> typos.add(only(t, "wrong", "right", "start", "end")));
        JsonNode stem = draft.path("stem");
        if (r.getShowStem() && stem.isObject()) {
            ObjectNode s = out.putObject("stem");
            s.set("total", stem.path("total"));
            ObjectNode dims = s.putObject("dims");
            stem.path("dims").properties().forEach(e -> dims.set(e.getKey(), only(e.getValue(), "score", "reason", "quote")));
        } else {
            out.putNull("stem");
        }
        Set<String> off = strings(r.getOffAdvice());
        ArrayNode advice = out.putArray("advice");
        int i = 0;
        for (JsonNode a : draft.path("advice")) if (!off.contains(String.valueOf(i++))) advice.add(only(a, "problem", "suggestion", "quote"));
        out.put("note", r.getNote());
        return out;
    }

    private static ObjectNode only(JsonNode from, String... keys) {
        ObjectNode o = Json.object();
        for (String k : keys) o.set(k, Json.none(from.get(k)) ? null : from.get(k));
        return o;
    }
}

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
import java.util.*;

/** 老师审核：看草稿和依据，改分、改评语、驳回、发布。 */
@Service
@RequiredArgsConstructor
public class ReviewService {
    static final List<String> REASONS = List.of("给高了", "给低了", "切题判断不对", "引文不支持", "其他");
    static final List<String> REJECTS = List.of("没读懂文章", "切题判断不对", "理由和分数对不上", "其他");
    private final Access access;
    private final EssayVersionMapper versions;
    private final AiDraftMapper drafts;
    private final PublicationMapper publications;
    private final AgentRunMapper runs;
    private final AgentStepMapper steps;
    private final TopicMapper topics;
    private final UserMapper users;
    private final TopicService topicService;
    private final ReviewStore store;
    private final GradingQueue queue;
    private final AiClient ai;
    private final GuideService guide;
    private final Audit audit;
    private final QuestionService questions;
    private final ShowcaseService shows;
    private final PhotoService photos;
    private final RecheckService rechecks;

    public Map<String, Object> meta() {
        JsonNode m = ai.meta();
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : List.of("mode", "model", "dims", "bands", "rubric", "deductions")) out.put(k, m.path(k));
        out.put("reasons", REASONS);
        out.put("rejects", REJECTS);
        return out;
    }

    public Map<String, Object> view(long id) {
        Access.Paper p = access.paper(id, false);
        EssayVersion v = p.version();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("n", v.getN());
        m.put("versions", versions.selectList(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getEssayId, v.getEssayId()).orderByAsc(EssayVersion::getN))
                .stream().map(x -> Map.of("id", x.getId(), "n", x.getN())).toList());
        m.put("student", users.selectById(p.essay().getStudentId()).getName());
        m.put("assignment_id", p.assignment().getId());
        m.put("student_id", p.essay().getStudentId());
        m.put("rounds", guide.used(p.assignment().getId()).getOrDefault(p.essay().getStudentId(), Map.of("rounds", 0)).get("rounds"));
        m.put("topic", topicService.view(topics.selectById(p.assignment().getTopicId())));
        m.put("title", v.getTitle());
        m.put("text", v.getContent());
        m.put("status", v.getStatus());
        m.put("message", v.getMessage());
        m.put("questions", questions.of(v.getEssayId()));
        m.put("share", shows.of(id));
        m.put("photos", photos.of(id));
        m.put("recheck", rechecks.view(id));
        m.put("steps", v.getStatus().equals("running") || v.getStatus().equals("done") ? stepsOf(id) : List.of());
        if (v.getDraftId() == null || !v.getStatus().equals("done")) return m;

        AiDraft d = drafts.selectById(v.getDraftId());
        JsonNode draft = Json.read(d.getContent());
        TeacherReview r = store.get(id);
        Map<String, TeacherReviewItem> mine = store.items(id);
        JsonNode o = Json.read(r.getOutcome());
        ObjectNode shown = (ObjectNode) draft;
        shown.remove(List.of("steps", "fit"));
        m.put("draft", shown);
        m.put("evidence", Json.read(d.getEvidence()));
        m.put("recorded_at", d.getRecordedAt());
        Map<String, Object> x = new LinkedHashMap<>();
        Map<String, Object> its = new LinkedHashMap<>();
        mine.forEach((k, i) -> {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("score", i.getScore());
            one.put("comment", i.getComment());
            one.put("reason", i.getReason());
            one.put("note", i.getNote());
            its.put(k, one);
        });
        x.put("items", its);
        x.put("accepted", r.getAccepted());
        x.put("punct", r.getPunct());
        x.put("show_stem", r.getShowStem());
        x.put("note", r.getNote());
        x.put("off_typos", Json.read(r.getOffTypos()));
        x.put("more_typos", Json.read(r.getMoreTypos()));
        x.put("off_advice", Json.read(r.getOffAdvice()));
        m.put("review", x);
        m.put("outcome", o);
        if (v.getPublicationId() != null) {
            Publication pub = publications.selectById(v.getPublicationId());
            m.put("published_at", pub.getPublishedAt());
            m.put("changed", !o.path("ready").asBoolean() || !same(rechecks.attach(id, ReviewStore.result(draft, r, mine, o)), pub));
        }
        return m;
    }

    /** 最近一次评分的步骤。复核 agent 只列它做了什么动作，不带结论。 */
    private List<Map<String, Object>> stepsOf(long version) {
        List<AgentRun> list = runs.selectList(Wrappers.<AgentRun>lambdaQuery().eq(AgentRun::getVersionId, version).orderByDesc(AgentRun::getId).last("LIMIT 2"));
        AgentRun main = list.stream().filter(x -> x.getKind().equals("grade")).findFirst().orElse(null);
        if (main == null) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentStep s : steps.selectList(Wrappers.<AgentStep>lambdaQuery().eq(AgentStep::getRunId, main.getId()).orderByAsc(AgentStep::getN)))
            out.add(Map.of("name", s.getName(), "detail", s.getDetail(), "seconds", s.getSeconds()));
        AgentRun look = list.get(0);
        if (look.getKind().equals("review")) {
            List<String> did = new ArrayList<>();
            for (AgentStep s : steps.selectList(Wrappers.<AgentStep>lambdaQuery().eq(AgentStep::getRunId, look.getId()).orderByAsc(AgentStep::getN))) {
                JsonNode a = Json.read(s.getDetail());
                switch (s.getName()) {
                    case "read" -> did.add("读第 " + String.join("、", nums(a.path("paragraphs"))) + " 段");
                    case "search" -> did.add("查“" + a.path("word").asString() + "”在哪几段");
                    case "sort" -> did.add("逐段看和题目有没有关系");
                    case "past" -> did.add("看你以前在这道题上怎么判");
                    default -> {
                    }
                }
            }
            String said = did.isEmpty() ? "正在看原文" : String.join("，", did);
            out.add(Map.of("name", "复核疑点，找两方面的原句", "detail", said + (look.getStatus().equals("failed") ? "。这一步没有成功" : ""), "seconds", look.getSeconds()));
        }
        return out;
    }

    private static List<String> nums(JsonNode a) {
        List<String> out = new ArrayList<>();
        a.forEach(x -> out.add(String.valueOf(x.asInt())));
        return out;
    }

    private static boolean same(JsonNode now, Publication p) {
        return Json.read(Json.write(now)).equals(Json.read(p.getContent()));
    }

    /** 一次修改要用到的东西。 */
    private record Work(EssayVersion v, Access.Paper paper, JsonNode draft, TeacherReview r, Audit.About about) {
    }

    @Transactional
    public void act(long id, String action, JsonNode body) {
        Access.Paper p = access.paper(id, true);
        EssayVersion v = p.version();
        if (versions.selectCount(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getEssayId, v.getEssayId()).gt(EssayVersion::getN, v.getN())) > 0)
            throw ApiException.conflict("学生已经交了新的一版，旧版只能看");
        Audit.About about = access.about(p);
        if (action.equals("grade") || action.equals("manual")) {
            if (!Set.of("waiting", "error", "queued").contains(v.getStatus()) || action.equals("grade") && v.getStatus().equals("queued"))
                throw ApiException.conflict("这篇已经在评，或者评过了");
            if (action.equals("grade")) queueAgain(v);
            else blank(v, p, about);
            return;
        }
        if (!v.getStatus().equals("done")) throw ApiException.conflict("评分草稿还没有出来");
        Work w = new Work(v, p, Json.read(drafts.selectById(v.getDraftId()).getContent()), store.get(id), about);
        switch (action) {
            case "item" -> item(w, body);
            case "accept" -> accept(w);
            case "typo" -> typo(w, body);
            case "punct" -> {
                w.r.setPunct(Input.integer(body, "points", 0, 5, "标点扣分"));
                audit.me("标点扣分", about, "扣 " + w.r.getPunct() + " 分");
            }
            case "advice" -> advice(w, body);
            case "note" -> w.r.setNote(Input.text(body, "note", 500, "给学生的话"));
            case "recheck" -> rechecks.confirm(id, body, about);
            case "stem" -> w.r.setShowStem(Input.flag(body, "show"));
            case "reject" -> {
                reject(w, body);
                return;
            }
            case "publish" -> {
                publish(w);
                return;
            }
            default -> throw ApiException.missing("这个操作");
        }
        store.save(w.r);
        store.settle(id, w.draft);
    }

    private void queueAgain(EssayVersion v) {
        v.setStatus("queued");
        v.setMessage(null);
        versions.updateById(v);
        EssayService.afterCommit(queue::wake);
    }

    /** 不用 AI，老师自己打分。字数和标题仍由代码检查。 */
    private void blank(EssayVersion v, Access.Paper p, Audit.About about) {
        ObjectNode d = Json.object();
        d.put("status", "manual");
        d.set("flags", Json.array());
        d.set("items", Json.object());
        d.set("typos", Json.array());
        d.set("rules", ai.inspect(Map.of("min_chars", topics.selectById(p.assignment().getTopicId()).getMinChars()), v.getTitle(), v.getContent()));
        d.set("advice", Json.array());
        d.putNull("stem");
        AiDraft row = new AiDraft();
        row.setVersionId(v.getId());
        row.setStatus("manual");
        row.setFlags("");
        row.setContent(Json.write(d));
        row.setCreatedAt(LocalDateTime.now());
        drafts.insert(row);
        v.setDraftId(row.getId());
        v.setStatus("done");
        v.setMessage(null);
        versions.updateById(v);
        store.reset(v.getId());
        store.settle(v.getId(), d);
        audit.me("老师自己评", about, "");
    }

    /** 改一项的分数或评语。undo 恢复成 AI 的草稿。 */
    private void item(Work w, JsonNode body) {
        String dim = Input.pick(ReviewStore.DIMS, body, "item", "要改的项目");
        TeacherReviewItem old = store.items(w.v.getId()).get(dim);
        JsonNode aiItem = w.draft.path("items").path(dim);
        Integer aiScore = aiItem.path("score").isInt() ? Integer.valueOf(aiItem.path("score").asInt()) : null;
        if (Input.flag(body, "undo")) {
            if (old != null) store.drop(old);
            audit.me("恢复草稿", w.about, dim);
            return;
        }
        int score = Input.integer(body, "score", 0, 20, "分数");
        String comment = Input.text(body, "comment", 500, "评语"), note = Input.text(body, "note", 200, "说明"), reason = null;
        if (aiScore != null && score != aiScore) {
            reason = Input.pick(REASONS, body, "reason", "改分的原因");
            if (reason.equals("其他") && note.isEmpty()) throw ApiException.bad("选“其他”时请写一句说明");
        }
        TeacherReviewItem i = old == null ? new TeacherReviewItem() : old;
        i.setVersionId(w.v.getId());
        i.setDim(dim);
        i.setScore(score);
        i.setComment(comment.equals(aiItem.path("reason").asString("")) ? null : comment);
        i.setReason(reason);
        i.setNote(note);
        store.put(i);
        audit.me(reason != null ? "改分" : aiScore == null ? "定分" : "确认分数", w.about,
                dim + (aiScore == null ? "" : "：AI " + aiScore + " 分") + "，老师 " + score + " 分" + (reason == null ? "" : "。原因：" + reason) + (note.isEmpty() ? "" : "，" + note));
    }

    private void accept(Work w) {
        boolean all = ReviewStore.DIMS.stream().allMatch(d -> w.draft.path("items").path(d).path("score").isInt());
        if (!w.draft.path("status").asString().equals("attention") || !all) throw ApiException.bad("请逐项打分");
        w.r.setAccepted(true);
        audit.me("看过疑点，采用两遍的平均分", w.about, "");
    }

    private void typo(Work w, JsonNode body) {
        if (!Json.none(body.get("wrong"))) {
            addTypo(w, Input.text(body, "wrong", 10, "错字", true), Input.text(body, "right", 10, "正确写法", true));
            return;
        }
        String key = Input.text(body, "key", 20, "错别字", true);
        boolean off = Input.flag(body, "off");
        ArrayNode more = (ArrayNode) Json.read(w.r.getMoreTypos());
        for (int i = 0; i < more.size(); i++)
            if (ReviewStore.key(more.get(i)).equals(key)) {
                audit.me("取消错别字", w.about, say(more.get(i)));
                more.remove(i);
                w.r.setMoreTypos(Json.write(more));
                return;
            }
        for (JsonNode t : w.draft.path("typos"))
            if (ReviewStore.key(t).equals(key)) {
                Set<String> keys = ReviewStore.strings(w.r.getOffTypos());
                if (off) keys.add(key);
                else keys.remove(key);
                w.r.setOffTypos(Json.write(keys));
                audit.me(off ? "取消错别字" : "恢复错别字", w.about, say(t));
                return;
            }
        throw ApiException.missing("这个错别字");
    }

    private void addTypo(Work w, String wrong, String right) {
        String text = w.v.getContent();
        int at = text.indexOf(wrong);
        if (at < 0) throw ApiException.bad("作文里没有找到“" + wrong + "”");
        if (text.indexOf(wrong, at + 1) >= 0) throw ApiException.bad("“" + wrong + "”在作文里不止一处，请连着前后的字多写几个，好找准是哪一处");
        if (wrong.equals(right)) throw ApiException.bad("两种写法一样");
        // 位置按字数算，和 Python、页面一致；生僻字在 Java 里占两个位置
        int start = text.codePointCount(0, at), end = start + wrong.codePointCount(0, wrong.length());
        ObjectNode t = Json.object().put("wrong", wrong).put("right", right).put("quote", wrong).put("start", start).put("end", end);
        for (JsonNode x : ReviewStore.activeTypos(w.draft, w.r))
            if (x.path("start").asInt() < end && start < x.path("end").asInt())
                throw ApiException.bad("和列表里的“" + x.path("wrong").asString() + "”是同一处，不用重复加");
        Set<String> off = ReviewStore.strings(w.r.getOffTypos());
        if (off.remove(ReviewStore.key(t))) {
            w.r.setOffTypos(Json.write(off));
        } else {
            ArrayNode more = (ArrayNode) Json.read(w.r.getMoreTypos());
            more.add(t);
            w.r.setMoreTypos(Json.write(more));
        }
        audit.me("补错别字", w.about, say(t));
    }

    private static String say(JsonNode t) {
        return t.path("wrong").asString() + " → " + t.path("right").asString();
    }

    private void advice(Work w, JsonNode body) {
        JsonNode list = w.draft.path("advice");
        int i = Input.integer(body, "index", 0, Math.max(0, list.size() - 1), "建议的序号");
        if (list.isEmpty()) throw ApiException.missing("这条建议");
        boolean off = Input.flag(body, "off");
        Set<String> keys = ReviewStore.strings(w.r.getOffAdvice());
        if (off) keys.add(String.valueOf(i));
        else keys.remove(String.valueOf(i));
        w.r.setOffAdvice(Json.write(keys.stream().map(Integer::valueOf).sorted().toList()));
        audit.me(off ? "去掉建议" : "恢复建议", w.about, list.get(i).path("problem").asString());
    }

    private void reject(Work w, JsonNode body) {
        String reason = Input.pick(REJECTS, body, "reason", "驳回的原因"), note = Input.text(body, "note", 200, "说明");
        if (w.v.getPublicationId() != null) throw ApiException.conflict("已经发布过，不能整篇驳回，可以逐项改");
        if (w.draft.path("status").asString().equals("manual")) throw ApiException.bad("这篇没有 AI 草稿");
        if (reason.equals("其他") && note.isEmpty()) throw ApiException.bad("选“其他”时请写一句说明");
        audit.me("驳回草稿", w.about, reason + (note.isEmpty() ? "" : "，" + note));
        w.v.setTries(w.v.getTries() + 1);
        w.v.setFeedback(note.isEmpty() ? reason : reason + "。" + note);
        if (ai.replay()) blank(w.v, w.paper, w.about);
        else queueAgain(w.v);
    }

    private void publish(Work w) {
        JsonNode o = store.settle(w.v.getId(), w.draft);
        if (!o.path("ready").asBoolean()) {
            List<String> left = new ArrayList<>();
            o.path("waiting").forEach(x -> left.add(x.asString()));
            throw ApiException.conflict("还有没定分的项目：" + String.join("、", left));
        }
        JsonNode result = rechecks.attach(w.v.getId(), ReviewStore.result(w.draft, w.r, store.items(w.v.getId()), o));
        boolean again = w.v.getPublicationId() != null;
        if (again && same(result, publications.selectById(w.v.getPublicationId()))) throw ApiException.conflict("内容没有变化，不用再发布");
        Publication p = new Publication();
        p.setVersionId(w.v.getId());
        p.setContent(Json.write(result));
        p.setFinalScore(o.path("final").asInt());
        p.setTeacherId(Me.now().id());
        p.setPublishedAt(LocalDateTime.now());
        publications.insert(p);
        w.v.setPublicationId(p.getId());
        versions.updateById(w.v);
        audit.me(again ? "更新发布" : "发布给学生", w.about, "总分 " + p.getFinalScore());
    }
}

package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.ApiException;
import com.yuezheng.common.Input;
import com.yuezheng.common.Json;
import com.yuezheng.config.Me;
import com.yuezheng.entity.Topic;
import com.yuezheng.entity.TopicCard;
import com.yuezheng.entity.TopicExemplar;
import com.yuezheng.mapper.TopicCardMapper;
import com.yuezheng.mapper.TopicExemplarMapper;
import com.yuezheng.mapper.TopicMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 题目包：题目、要求、范文和审题卡。范文和审题卡只给老师看。 */
@Service
@RequiredArgsConstructor
public class TopicService {
    private static final List<String> GRADES = List.of("一等", "二等", "三等", "四等");
    private final TopicMapper topics;
    private final TopicExemplarMapper exemplars;
    private final TopicCardMapper cards;
    private final Access access;
    private final AiClient ai;
    private final Audit audit;

    /** 学生能看到的部分。 */
    public static Map<String, Object> open(Topic t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("name", t.getName());
        m.put("genre", t.getGenre());
        m.put("min_chars", t.getMinChars());
        m.put("material", t.getMaterial());
        m.put("requirements", t.getRequirements());
        return m;
    }

    /** 交给 AI 服务的题目包。 */
    public Map<String, Object> pack(Topic t) {
        Map<String, Object> m = open(t);
        m.put("source", t.getSource());
        m.put("exemplars", exemplarsOf(t.getId()));
        return m;
    }

    private List<Map<String, Object>> exemplarsOf(long topicId) {
        return exemplars.selectList(Wrappers.<TopicExemplar>lambdaQuery().eq(TopicExemplar::getTopicId, topicId).orderByAsc(TopicExemplar::getSeq)).stream().map(e -> {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("title", e.getTitle());
            x.put("text", e.getContent());
            x.put("grade", e.getGrade());
            x.put("note", e.getNote());
            x.put("source", e.getSource());
            return x;
        }).toList();
    }

    public List<Map<String, Object>> list() {
        return topics.selectList(Wrappers.<Topic>lambdaQuery().and(w -> w.isNull(Topic::getOwnerId).or().eq(Topic::getOwnerId, Me.now().id())).orderByAsc(Topic::getId)).stream().map(t -> {
            Map<String, Object> m = open(t);
            m.put("own", t.getOwnerId() != null);
            m.put("exemplars", exemplars.selectCount(Wrappers.<TopicExemplar>lambdaQuery().eq(TopicExemplar::getTopicId, t.getId())));
            m.put("card", cards.selectById(t.getId()) != null);
            return m;
        }).toList();
    }

    public Map<String, Object> view(Topic t) {
        Map<String, Object> m = pack(t);
        m.put("own", t.getOwnerId() != null);
        TopicCard c = cards.selectById(t.getId());
        if (c != null) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("card", Json.read(c.getContent()));
            x.put("by", c.getAuthor());
            x.put("time", c.getUpdatedAt());
            x.put("stale", !c.getTopicHash().equals(ai.topicHash(pack(t))));
            m.put("card", x);
        }
        return m;
    }

    @Transactional
    public long save(Long id, JsonNode body) {
        Topic t = id == null ? new Topic() : access.ownTopic(id);
        return write(t, body, Me.now().id(), null);
    }

    /** 新建、修改、复制、导入和内置题目都走这里，规则一样。 */
    long write(Topic t, JsonNode body, Long owner, String code) {
        boolean fresh = t.getId() == null;
        t.setName(Input.text(body, "name", 40, "题目名称", true));
        t.setSource(Input.text(body, "source", 200, "出处"));
        String genre = Input.text(body, "genre", 40, "文体");
        t.setGenre(genre.isEmpty() ? "不限" : genre);
        t.setMinChars(Input.integer(body, "min_chars", 400, 3000, "最低字数"));  // 不足 400 字按残篇算，要求不能比它低
        t.setMaterial(Input.text(body, "material", 4000, "作文材料", true));
        t.setRequirements(Input.text(body, "requirements", 2000, "写作要求", true));
        t.setUpdatedAt(LocalDateTime.now());
        List<TopicExemplar> rows = new ArrayList<>();
        JsonNode list = body.path("exemplars");
        if (list.size() > 8) throw ApiException.bad("范文最多 8 篇");
        for (JsonNode e : list) {
            TopicExemplar x = new TopicExemplar();
            x.setSeq(rows.size() + 1);
            x.setTitle(Input.text(e, "title", 60, "范文标题"));
            x.setContent(Input.text(e, "text", 4000, "范文正文", true));
            x.setGrade(Input.pick(GRADES, e, "grade", "范文的档次"));
            x.setNote(Input.text(e, "note", 500, "定档理由"));
            x.setSource(Input.text(e, "source", 200, "范文出处"));
            rows.add(x);
        }
        if (fresh) {
            t.setOwnerId(owner);
            t.setCode(code);
            t.setCreatedAt(t.getUpdatedAt());
            topics.insert(t);
        } else {
            topics.updateById(t);
            exemplars.delete(Wrappers.<TopicExemplar>lambdaQuery().eq(TopicExemplar::getTopicId, t.getId()));
        }
        for (TopicExemplar x : rows) {
            x.setTopicId(t.getId());
            exemplars.insert(x);
        }
        if (owner != null) audit.me(fresh ? "新建题目" : "修改题目", about(t), "");
        return t.getId();
    }

    @Transactional
    public long copy(long id) {
        ObjectNode body = (ObjectNode) Json.tree(pack(access.topic(id)));
        String name = body.path("name").asString();
        body.put("name", Audit.cut(name, 36) + "（副本）");
        if (body.path("name").asString().length() > 40) body.put("name", name);
        long made = write(new Topic(), body, Me.now().id(), null);
        TopicCard c = cards.selectById(id);
        if (c != null) {
            c.setTopicId(made);
            cards.insert(c);
        }
        return made;
    }

    @Transactional
    public void saveCard(long id, JsonNode body) {
        Topic t = access.ownTopic(id);
        ObjectNode card = Json.object();
        card.put("core", Input.text(body, "core", 300, "这道题要谈什么", true));
        card.set("on_topic", Json.tree(Input.lines(body, "on_topic", "切题的写法")));
        card.set("off_topic", Json.tree(Input.lines(body, "off_topic", "跑题的写法")));
        card.set("limits", Json.tree(Input.lines(body, "limits", "限制条件")));
        putCard(t.getId(), card, "老师", ai.topicHash(pack(t)));
        audit.me("修改审题卡", about(t), "");
    }

    /** 老师让 AI 重写。模型要跑一会儿，不放在事务里。 */
    public void analyze(long id) {
        Topic t = access.ownTopic(id);
        JsonNode r = ai.analyze(pack(t));
        putCard(id, r.path("card"), "AI", r.path("topic_hash").asString());
        audit.me("让 AI 写审题卡", about(t), "");
    }

    /** 评分要用的审题卡。没有就让 AI 写；题目改过，AI 写的要重写，老师写的不动。写不出来返回 null，评分照常。 */
    Card cardFor(Topic t) {
        Map<String, Object> pack = pack(t);
        String hash = ai.topicHash(pack);
        TopicCard c = cards.selectById(t.getId());
        if (c == null || c.getAuthor().equals("AI") && !c.getTopicHash().equals(hash)) {
            try {
                JsonNode r = ai.analyze(pack);
                putCard(t.getId(), r.path("card"), "AI", hash);
                audit.ai("AI 审题", about(t), "");
            } catch (ApiException e) {
                if (e.status == 503) throw e;
            }
            c = cards.selectById(t.getId());
        }
        if (c == null) return null;
        ObjectNode card = (ObjectNode) Json.read(c.getContent());
        if (c.getAuthor().equals("老师")) card.put("by", "老师");  // 老师改过的卡，切题判断直接照它来
        return new Card(card, !Objects.equals(c.getTopicHash(), hash));
    }

    record Card(JsonNode content, boolean stale) {
    }

    private void putCard(long topicId, JsonNode content, String author, String hash) {
        TopicCard c = new TopicCard();
        c.setTopicId(topicId);
        c.setContent(Json.write(content));
        c.setAuthor(author);
        c.setTopicHash(hash);
        c.setUpdatedAt(LocalDateTime.now());
        if (cards.updateById(c) == 0) cards.insert(c);
    }

    private static Audit.About about(Topic t) {
        return new Audit.About(null, null, t.getId(), "《" + t.getName() + "》");
    }
}

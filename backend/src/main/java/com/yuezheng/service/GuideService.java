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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 构思引导和构思卡。老师逐次作业开启，限时测试一律关闭；对话老师都能看到。 */
@Service
@RequiredArgsConstructor
public class GuideService {
    static final int ROUNDS = 10, CARDS = 12;
    private final Access access;
    private final GuideMessageMapper messages;
    private final IdeaCardMapper cards;
    private final EssayMapper essays;
    private final EssayVersionMapper versions;
    private final AssignmentMapper assignments;
    private final TopicMapper topics;
    private final UserMapper users;
    private final ClazzMemberMapper members;
    private final MaterialService materials;
    private final AiClient ai;
    private final Audit audit;
    private final TransactionTemplate tx;
    private final Set<String> thinking = ConcurrentHashMap.newKeySet();  // 正在等回复的，同一个人不能连着发

    static boolean allowed(Assignment a) {
        return a.getAllowGuide() && !a.getTimed();
    }

    private Assignment open(long assignment) {
        Assignment a = access.assignment(assignment);
        if (!allowed(a)) throw new ApiException(403, "老师没有为这次作业开启构思引导");
        return a;
    }

    private List<GuideMessage> talk(long assignment, long student) {
        return messages.selectList(Wrappers.<GuideMessage>lambdaQuery().eq(GuideMessage::getAssignmentId, assignment).eq(GuideMessage::getStudentId, student).orderByAsc(GuideMessage::getN));
    }

    private List<IdeaCard> cardsOf(long assignment, long student) {
        return cards.selectList(Wrappers.<IdeaCard>lambdaQuery().eq(IdeaCard::getAssignmentId, assignment).eq(IdeaCard::getStudentId, student).orderByAsc(IdeaCard::getId));
    }

    // ---------- 学生 ----------
    public Map<String, Object> mine(long assignment) {
        Assignment a = open(assignment);
        Map<String, Object> m = show(a.getId(), Me.now().id(), false);
        int said = rounds(a.getId(), Me.now().id());
        m.put("left", Math.max(0, ROUNDS - said));
        // 演示模式没有模型，只能照录好的对话往下走
        if (ai.replay()) m.put("suggest", ai.meta().path("guide").path(ai.topicHash(pack(a))).path(said).asString(""));
        return m;
    }

    private int rounds(long assignment, long student) {
        return (int) talk(assignment, student).stream().filter(x -> x.getWho().equals("student")).count();
    }

    private Map<String, Object> pack(Assignment a) {
        return TopicService.open(topics.selectById(a.getTopicId()));
    }

    private Map<String, Object> show(long assignment, long student, boolean teacher) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messages", talk(assignment, student).stream().map(x -> {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("n", x.getN());
            o.put("who", x.getWho());
            o.put("kind", x.getKind());
            o.put("text", x.getContent());
            o.put("ref", Json.read(x.getRef()));
            if (teacher) {
                o.put("time", x.getCreatedAt());
                o.put("steps", Json.read(x.getSteps()));
            }
            return o;
        }).toList());
        m.put("cards", cardsOf(assignment, student).stream().map(c -> Map.of("id", c.getId(), "text", c.getContent())).toList());
        return m;
    }

    /** 模型要想几秒，不放在事务里。想好了才把学生的话和回复一起存，失败了学生可以重发。 */
    public void say(long assignment, JsonNode body) {
        Assignment a = open(assignment);
        long me = Me.now().id();
        if (a.getDueAt() != null && a.getDueAt().isBefore(LocalDateTime.now())) throw ApiException.conflict("这次作业已经截止了");
        String text = Input.text(body, "text", 300, "想说的话", true);
        List<String> found = Input.personal(text);
        if (!found.isEmpty()) throw ApiException.bad("里面好像有" + String.join("、", found) + "，请删掉再发");
        String key = assignment + "-" + me;
        if (!thinking.add(key)) throw ApiException.conflict("上一句还在想，请等一下");
        try {
            List<GuideMessage> before = talk(assignment, me);
            if (before.stream().filter(x -> x.getWho().equals("student")).count() >= ROUNDS) throw ApiException.conflict("这次已经聊了 " + ROUNDS + " 轮，先动笔试试吧");
            JsonNode r = ai.guide(ask(a, me, before, text));
            tx.executeWithoutResult(s -> keep(a, me, before.size(), text, r));
        } finally {
            thinking.remove(key);
        }
    }

    private Map<String, Object> ask(Assignment a, long me, List<GuideMessage> before, String text) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (GuideMessage x : before) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("who", x.getWho());
            o.put("text", x.getContent());
            o.put("question", x.getQuestion());
            o.put("ref", Json.read(x.getRef()));
            o.put("steps", Json.read(x.getSteps()));  // 用过哪些问法，下次换一种
            list.add(o);
        }
        list.add(Map.of("who", "student", "text", text));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("topic", pack(a));
        m.put("messages", list);
        m.put("cards", cardsOf(a.getId(), me).stream().map(IdeaCard::getContent).toList());
        m.put("texts", materials.learned(a.getClazzId()));
        m.put("news", materials.approvedNews());
        m.put("past", past(a.getId(), me));
        return m;
    }

    /** 他在别的作业里写过的作文，各取最新一版的开头。 */
    private List<Map<String, Object>> past(long now, long me) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Essay e : essays.selectList(Wrappers.<Essay>lambdaQuery().eq(Essay::getStudentId, me).ne(Essay::getAssignmentId, now).orderByDesc(Essay::getId).last("LIMIT 5"))) {
            EssayVersion v = versions.selectList(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getEssayId, e.getId()).orderByDesc(EssayVersion::getN).last("LIMIT 1")).get(0);
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("id", v.getId());
            x.put("title", v.getTitle());
            x.put("topic", topics.selectById(assignments.selectById(e.getAssignmentId()).getTopicId()).getName());
            x.put("text", v.getContent().substring(0, v.getContent().offsetByCodePoints(0, Math.min(100, v.getContent().codePointCount(0, v.getContent().length())))));
            out.add(x);
        }
        return out;
    }

    private void keep(Assignment a, long me, int n, String text, JsonNode r) {
        put(a.getId(), me, n + 1, "student", null, text, null, null, null);
        String kind = r.path("kind").asString();
        put(a.getId(), me, n + 2, "guide", kind, r.path("text").asString(), r.path("question").asString(""), clue(a, me, r.path("ref")), Json.write(r.path("steps")));
        User u = users.selectById(me);
        if (kind.equals("care")) audit.ai("请尽快关心这位学生", new Audit.About(a.getClazzId(), null, a.getTopicId(), u.getName()), "构思时说了可能有危险的话，请看构思记录，并当面了解情况");
        else if (n == 0) audit.me("开始构思引导", new Audit.About(a.getClazzId(), null, a.getTopicId(), "《" + topics.selectById(a.getTopicId()).getName() + "》"), "");
    }

    /** 线索只认编号，内容从自己的库里取。库里没有、没学过、没审核过的，整条回复都不要。 */
    private String clue(Assignment a, long me, JsonNode ref) {
        if (!ref.isObject()) return null;
        String kind = ref.path("kind").asString();
        List<Map<String, Object>> from = switch (kind) {
            case "text" -> materials.learned(a.getClazzId());
            case "news" -> materials.approvedNews();
            case "past" -> past(a.getId(), me);
            default -> List.of();
        };
        Map<String, Object> row = from.stream().filter(x -> x.get("id").equals(ref.path("id").asLong())).findFirst().orElseThrow(() -> new ApiException(502, "这次的线索对不上，请再发一次"));
        ObjectNode o = (ObjectNode) Json.tree(row);
        o.put("kind", kind);
        o.remove("themes");
        return Json.write(o);
    }

    private void put(long assignment, long student, int n, String who, String kind, String text, String question, String ref, String steps) {
        GuideMessage x = new GuideMessage();
        x.setAssignmentId(assignment);
        x.setStudentId(student);
        x.setN(n);
        x.setWho(who);
        x.setKind(kind);
        x.setContent(text);
        x.setQuestion(question);
        x.setRef(ref);
        x.setSteps(steps);
        x.setCreatedAt(LocalDateTime.now());
        messages.insert(x);
    }

    @Transactional
    public void addCard(long assignment, JsonNode body) {
        open(assignment);
        List<IdeaCard> have = cardsOf(assignment, Me.now().id());
        String text = Input.text(body, "text", 200, "构思卡", true);
        if (have.size() >= CARDS) throw ApiException.conflict("最多记 " + CARDS + " 条，先删掉用不上的");
        if (have.stream().anyMatch(c -> c.getContent().equals(text))) throw ApiException.conflict("已经记过了");
        IdeaCard c = new IdeaCard();
        c.setAssignmentId(assignment);
        c.setStudentId(Me.now().id());
        c.setContent(text);
        c.setCreatedAt(LocalDateTime.now());
        cards.insert(c);
    }

    @Transactional
    public void dropCard(long assignment, long id) {
        open(assignment);
        if (cards.delete(Wrappers.<IdeaCard>lambdaQuery().eq(IdeaCard::getId, id).eq(IdeaCard::getAssignmentId, assignment).eq(IdeaCard::getStudentId, Me.now().id())) == 0)
            throw ApiException.missing("这张卡");
    }

    // ---------- 老师 ----------
    /** 每个学生聊了几轮，有没有需要关心的话。 */
    Map<Long, Map<String, Object>> used(long assignment) {
        Map<Long, Map<String, Object>> out = new HashMap<>();
        messages.selectList(Wrappers.<GuideMessage>lambdaQuery().select(GuideMessage::getStudentId, GuideMessage::getWho, GuideMessage::getKind).eq(GuideMessage::getAssignmentId, assignment)).forEach(x -> {
            Map<String, Object> m = out.computeIfAbsent(x.getStudentId(), k -> new HashMap<>(Map.of("rounds", 0, "care", false)));
            if (x.getWho().equals("student")) m.merge("rounds", 1, (p, q) -> (int) p + (int) q);
            if ("care".equals(x.getKind())) m.put("care", true);
        });
        return out;
    }

    public Map<String, Object> look(long assignment, long student) {
        Assignment a = access.assignment(assignment);
        if (members.belongs(a.getClazzId(), student) == 0) throw ApiException.missing("这位学生");
        Map<String, Object> m = show(assignment, student, true);
        m.put("student", users.selectById(student).getName());
        m.put("topic", topics.selectById(a.getTopicId()).getName());
        m.put("clazz_book", materials.bookOf(a.getClazzId()));
        return m;
    }

    boolean started(long assignment) {
        return messages.exists(Wrappers.<GuideMessage>lambdaQuery().eq(GuideMessage::getAssignmentId, assignment))
                || cards.exists(Wrappers.<IdeaCard>lambdaQuery().eq(IdeaCard::getAssignmentId, assignment));
    }
}

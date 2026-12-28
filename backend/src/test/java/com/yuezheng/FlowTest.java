package com.yuezheng;

import com.yuezheng.common.Json;
import com.yuezheng.entity.*;
import com.yuezheng.mapper.*;
import com.yuezheng.service.GradingQueue;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * 从接口到数据库整条走一遍，AI 用真的 Python 服务回放录制。
 * 默认用内存里的 H2；设了 YZ_TEST_MYSQL 就用 MySQL（库要是空的），跑的是同一组测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.MethodName.class)
class FlowTest {
    static final Path HOME = Path.of("..").toAbsolutePath().normalize();
    static final String LONG = "春天的河边，我和祖父一起修那条旧船。".repeat(50);
    static Process ai;
    @Autowired MockMvc mvc;
    @Autowired EssayVersionMapper versions;
    @Autowired EssayMapper essays;
    @Autowired AgentRunMapper runs;
    @Autowired AuditLogMapper logs;
    @Autowired com.yuezheng.service.FeedPeek materials;
    @Autowired UserMapper users;
    @Autowired GradingQueue queue;
    final Map<String, MockHttpSession> sessions = new HashMap<>();
    final Map<String, Long> version = new HashMap<>();  // E1..E5 -> 版本编号
    long clazz, otherClazz;

    @DynamicPropertySource
    static void setup(DynamicPropertyRegistry r) throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        String key = UUID.randomUUID().toString();
        ProcessBuilder b = new ProcessBuilder(Objects.requireNonNullElse(System.getenv("YZ_PYTHON"), "python"), "-B", "-m", "ai.server", "--replay", "--port", "" + port);
        b.directory(HOME.toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
        b.environment().put("YZ_AI_KEY", key);
        b.environment().put("PYTHONUTF8", "1");
        b.environment().put("YZ_REPLAY_SECONDS", "0");
        ai = b.start();
        for (int i = 0; ; i++) {
            try (Socket s = new Socket("127.0.0.1", port)) {
                break;
            } catch (Exception e) {
                if (i > 100 || !ai.isAlive()) throw new IllegalStateException("AI 服务没有启动", e);
                Thread.sleep(100);
            }
        }
        r.add("yz.ai.url", () -> "http://127.0.0.1:" + port);
        r.add("yz.ai.key", () -> key);
        r.add("yz.home", HOME::toString);
        r.add("yz.demo", () -> "true");
        String mysql = System.getenv("YZ_TEST_MYSQL");
        if (mysql == null) {
            r.add("spring.datasource.url", () -> "jdbc:h2:mem:t;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE");
        } else {
            r.add("spring.datasource.url", () -> mysql);
            r.add("spring.datasource.username", () -> System.getenv("YZ_TEST_MYSQL_USER"));
            r.add("spring.datasource.password", () -> System.getenv("YZ_TEST_MYSQL_PASSWORD"));
        }
    }

    @AfterAll
    static void stop() {
        ai.destroy();
    }

    record Reply(int status, JsonNode body, String raw) {
        Reply ok() {
            assertEquals(200, status, raw);
            return this;
        }
    }

    Reply call(String who, HttpMethod method, String path, Object body) throws Exception {
        MockHttpServletRequestBuilder q = request(method, path).with(csrf());
        if (who != null) q.session(sessions.get(who));
        if (body != null) q.contentType(MediaType.APPLICATION_JSON).content(body instanceof String s ? s : Json.write(body));
        MvcResult r = mvc.perform(q).andReturn();
        String raw = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new Reply(r.getResponse().getStatus(), raw.isEmpty() ? null : Json.read(raw), raw);
    }

    Reply get(String who, String path) throws Exception {
        return call(who, HttpMethod.GET, path, null);
    }

    Reply post(String who, String path, Object body) throws Exception {
        return call(who, HttpMethod.POST, path, body);
    }

    Reply act(String essay, String action, Object body) throws Exception {
        return post("demo-teacher", "/api/teacher/versions/" + version.get(essay) + "/" + action, body);
    }

    void enter(String username, String password) throws Exception {
        MockHttpServletRequestBuilder q = request(HttpMethod.POST, "/api/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(Json.write(Map.of("username", username, "password", password)));
        MvcResult r = mvc.perform(q).andReturn();
        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        sessions.put(username, (MockHttpSession) r.getRequest().getSession(false));
    }

    JsonNode waitFor(String who, long id) throws Exception {
        for (int i = 0; i < 600; i++) {
            JsonNode v = get(who, "/api/teacher/versions/" + id).ok().body;
            if (!List.of("queued", "running").contains(v.path("status").asString())) return v;
            Thread.sleep(100);
        }
        return fail("一直没有评完：" + id);
    }

    static JsonNode file(String name) throws Exception {
        return Json.read(Files.readString(HOME.resolve(name)));
    }

    @BeforeAll
    void start() throws Exception {
        String password = file("demo/accounts.json").path("password").asString();
        for (String u : List.of("demo-admin", "demo-teacher", "demo-s1", "demo-s2", "demo-s3", "demo-s4", "demo-s5")) enter(u, password);
        List<EssayVersion> list = versions.selectList(Wrappers.<EssayVersion>lambdaQuery().orderByAsc(EssayVersion::getId));
        for (int i = 0; i < 5; i++) version.put("E" + (i + 1), list.get(i).getId());
        clazz = get("demo-teacher", "/api/teacher/home").ok().body.path("clazzes").get(0).path("id").asLong();
        // 另一个班的老师和学生，用来测越权
        otherClazz = post("demo-admin", "/api/admin/clazzes", Map.of("name", "别的班")).ok().body.path("id").asLong();
        for (String[] p : new String[][]{{"TEACHER", "other-t"}, {"STUDENT", "other-s"}}) {
            JsonNode made = post("demo-admin", "/api/admin/users", Map.of("role", p[0], "clazz_id", otherClazz, "rows", p[1] + "，" + p[1])).ok().body.get(0);
            enter(p[1], made.path("password").asString());
        }
    }

    // ---------- 权限 ----------
    @Test
    void a1_rolesAreSeparated() throws Exception {
        for (String p : List.of("/api/admin/overview", "/api/teacher/home", "/api/student/assignments")) assertEquals(401, get(null, p).status, p);
        for (String p : List.of("/api/admin/overview", "/api/admin/logs", "/api/student/assignments")) assertEquals(403, get("demo-teacher", p).status, p);
        for (String p : List.of("/api/admin/overview", "/api/teacher/home", "/api/teacher/topics", "/api/teacher/meta", "/api/teacher/versions/" + version.get("E1")))
            assertEquals(403, get("demo-s1", p).status, p);
        for (String p : List.of("/api/teacher/home", "/api/teacher/versions/" + version.get("E1"), "/api/student/assignments")) assertEquals(403, get("demo-admin", p).status, p);
        int noToken = mvc.perform(request(HttpMethod.POST, "/api/teacher/topics").session(sessions.get("demo-teacher")).contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getStatus();
        assertEquals(403, noToken);
    }

    @Test
    void a2_otherClazzIsInvisible() throws Exception {
        long a = get("demo-teacher", "/api/teacher/home").ok().body.path("assignments").get(0).path("id").asLong(), v = version.get("E1");
        assertEquals(404, get("other-t", "/api/teacher/versions/" + v).status);
        assertEquals(404, post("other-t", "/api/teacher/versions/" + v + "/publish", Map.of()).status);
        assertEquals(404, get("other-t", "/api/teacher/assignments/" + a).status);
        assertEquals(404, call("other-t", HttpMethod.PUT, "/api/teacher/assignments/" + a, Map.of()).status);
        assertEquals(404, call("other-t", HttpMethod.DELETE, "/api/teacher/assignments/" + a, null).status);
        assertEquals(404, post("other-t", "/api/teacher/assignments", Map.of("topic_id", 1, "clazz_id", clazz)).status);
        assertEquals(0, get("other-t", "/api/teacher/home").ok().body.path("assignments").size());
        assertEquals(404, get("other-s", "/api/student/assignments/" + a).status);
        assertEquals(404, post("other-s", "/api/student/assignments/" + a + "/submit", Map.of("text", LONG)).status);
        assertEquals(404, call("other-s", HttpMethod.PUT, "/api/student/assignments/" + a + "/writing", Map.of("text", "x")).status);
    }

    // ---------- 评分和迁移 ----------
    @Test
    void b1_gradesMatchRecordings() throws Exception {
        for (String e : version.keySet()) {
            JsonNode v = waitFor("demo-teacher", version.get(e)), rec = file("demo/rec-" + e + ".json"), want = rec.path("draft");
            assertEquals("done", v.path("status").asString(), e);
            for (String k : List.of("items", "typos", "rules", "total", "advice", "stem", "flags")) assertEquals(want.path(k), v.path("draft").path(k), e + k);
            if (want.path("status").asString().equals("ready")) {
                assertTrue(v.path("outcome").path("ready").asBoolean(), e);
                for (String k : List.of("base", "deduct", "final")) assertEquals(want.path("total").path(k), v.path("outcome").path(k), e + k);
            } else {
                assertFalse(v.path("outcome").path("ready").asBoolean(), e);
            }
            assertEquals(want.path("steps").size(), v.path("steps").size() - (rec.path("review").isObject() ? 1 : 0), e);
        }
    }

    @Test
    void b2_evidenceIsQuotedAndVerdictStaysHidden() throws Exception {
        JsonNode rec = file("demo/rec-E4.json").path("review");
        assertTrue(rec.isObject(), "E4 应该触发复核");
        Reply v = get("demo-teacher", "/api/teacher/versions/" + version.get("E4")).ok();
        String text = v.body.path("text").asString();
        int n = 0;
        for (String side : List.of("on", "off")) for (JsonNode q : v.body.path("evidence").path(side)) {
            assertEquals(q.path("text").asString(), text.substring(text.offsetByCodePoints(0, q.path("start").asInt()), text.offsetByCodePoints(0, q.path("end").asInt())));
            n++;
        }
        assertTrue(n > 0);
        AgentRun run = runs.selectOne(Wrappers.<AgentRun>lambdaQuery().eq(AgentRun::getVersionId, version.get("E4")).eq(AgentRun::getKind, "review"));
        assertEquals(rec.path("verdict").asString(), run.getVerdict());
        assertFalse(v.raw.contains("verdict"));
        assertFalse(v.raw.contains(rec.path("reason").asString()));
        assertTrue(v.body.path("draft").path("flags").toString().contains("off_topic"), "复核不能取消提醒");
    }

    // ---------- 老师审核 ----------
    @Test
    void c1_doubtNeedsTeacher() throws Exception {
        assertEquals(409, act("E4", "publish", Map.of()).status);
        assertEquals(400, act("E1", "accept", Map.of()).status);
        JsonNode want = file("demo/rec-E4.json").path("draft").path("total");
        JsonNode o = act("E4", "accept", Map.of()).ok().body.path("outcome");
        assertEquals(want.path("base").asInt() - want.path("deduct").asInt(), o.path("final").asInt());
    }

    @Test
    void c2_editScoreAndTypos() throws Exception {
        JsonNode before = get("demo-teacher", "/api/teacher/versions/" + version.get("E2")).ok().body;
        int old = before.path("draft").path("items").path("内容").path("score").asInt(), now = old - 1, total = before.path("outcome").path("final").asInt();
        assertEquals(400, act("E2", "item", Map.of("item", "内容", "score", now, "comment", "")).status, "改分要写原因");
        assertEquals(400, act("E2", "item", Map.of("item", "内容", "score", 21, "reason", "给高了")).status);
        JsonNode v = act("E2", "item", Map.of("item", "内容", "score", now, "comment", "论证还可以更实", "reason", "给高了")).ok().body;
        assertEquals(total - 1, v.path("outcome").path("final").asInt());
        assertEquals(old, v.path("draft").path("items").path("内容").path("score").asInt(), "AI 的分数要留着");
        String one = v.path("text").asString().substring(0, 6);
        v = act("E2", "typo", Map.of("wrong", one, "right", "测试写法")).ok().body;
        assertEquals(1, v.path("review").path("more_typos").size());
        assertEquals(400, act("E2", "typo", Map.of("wrong", one, "right", "又一次")).status);
        String key = "0-6";
        assertEquals(0, act("E2", "typo", Map.of("key", key, "off", true)).ok().body.path("review").path("more_typos").size());
        assertEquals(400, act("E2", "typo", Map.of("wrong", "文中没有的字", "right", "x")).status);
        v = act("E2", "punct", Map.of("points", 1)).ok().body;
        assertEquals(total - 2, v.path("outcome").path("final").asInt());
        act("E2", "note", Map.of("note", "立意不错，继续改")).ok();
        JsonNode cases = get("demo-teacher", "/api/teacher/regression").ok().body;
        assertEquals("给高了", cases.get(0).path("changes").get(0).path("reason").asString());
    }

    @Test
    void c3_publishThenStudentSeesOnlyAllowed() throws Exception {
        long a = get("demo-teacher", "/api/teacher/versions/" + version.get("E2")).ok().body.path("assignment_id").asLong();
        Reply s = get("demo-s2", "/api/student/assignments/" + a).ok();
        assertTrue(s.body.path("versions").get(0).path("result").isNull());
        assertFalse(s.raw.contains("论证还可以更实"));
        // 两个窗口同时点发布，只能成功一次
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<Integer> go = () -> act("E2", "publish", Map.of()).status;
        List<Integer> got = new ArrayList<>();
        for (Future<Integer> f : pool.invokeAll(List.of(go, go))) got.add(f.get());
        pool.shutdown();
        Collections.sort(got);
        assertEquals(List.of(200, 409), got);
        s = get("demo-s2", "/api/student/assignments/" + a).ok();
        JsonNode r = s.body.path("versions").get(0).path("result");
        assertEquals("论证还可以更实", r.path("items").path("内容").path("reason").asString());
        assertEquals("立意不错，继续改", r.path("note").asString());
        for (String no : List.of("flags", "exemplars", "off_topic", "markers", "evidence", "给高了", "\"card\"", "verdict", "model")) assertFalse(s.raw.contains(no), no);
        assertEquals("published", get("demo-s2", "/api/student/assignments").ok().body.valueStream().filter(x -> x.path("id").asLong() == a).findFirst().orElseThrow().path("state").asString());
        assertTrue(get("demo-s1", "/api/student/assignments/" + a).ok().body.path("versions").isEmpty(), "看不到同学的");
    }

    // ---------- 写作和提交 ----------
    @Test
    void d1_writeSaveSubmitAgain() throws Exception {
        long a = get("demo-teacher", "/api/teacher/versions/" + version.get("E2")).ok().body.path("assignment_id").asLong();
        String base = "/api/student/assignments/" + a;
        JsonNode v1 = get("demo-s2", base).ok().body.path("versions").get(0);
        assertEquals(409, post("demo-s2", base + "/submit", Map.of("title", v1.path("title"), "text", v1.path("text"))).status);
        call("demo-s2", HttpMethod.PUT, base + "/writing", Map.of("title", "旧船", "text", "写了一半")).ok();
        call("demo-s2", HttpMethod.PUT, base + "/writing", Map.of("title", "旧船", "text", LONG)).ok();
        assertEquals(LONG, get("demo-s2", base).ok().body.path("writing").path("text").asString());
        assertEquals(900, post("demo-s2", base + "/check", Map.of("title", "旧船", "text", LONG)).ok().body.path("chars").asInt());
        assertEquals(422, post("demo-s2", base + "/submit", Map.of("title", "旧船", "text", LONG + "13800138000")).status);
        assertEquals(400, post("demo-s2", base + "/submit", Map.of("title", "旧船", "text", " ")).status);
        JsonNode s = post("demo-s2", base + "/submit", Map.of("title", "旧船", "text", LONG)).ok().body;
        assertEquals(2, s.path("versions").size());
        assertTrue(s.path("writing").isNull());
        assertFalse(s.path("versions").get(0).path("result").isNull(), "第一版的结果还在");
        assertEquals(409, post("demo-s2", base + "/submit", Map.of("title", "旧船", "text", LONG + "再改")).status);
        assertEquals(409, act("E2", "note", Map.of("note", "x")).status, "旧版只能看");
        // 没有录制过，要老师自己评
        long id = versions.selectList(Wrappers.<EssayVersion>lambdaQuery().orderByDesc(EssayVersion::getId)).get(0).getId();
        assertEquals("waiting", waitFor("demo-teacher", id).path("status").asString());
        version.put("E2b", id);
        JsonNode v = act("E2b", "manual", Map.of()).ok().body;
        assertEquals(3, v.path("outcome").path("waiting").size());
        for (String d : List.of("内容", "表达", "发展等级")) v = act("E2b", "item", Map.of("item", d, "score", 12, "comment", "好")).ok().body;
        assertEquals(36, v.path("outcome").path("final").asInt());
        act("E2b", "publish", Map.of()).ok();
        assertEquals(36, get("demo-s2", base).ok().body.path("versions").get(1).path("result").path("total").path("final").asInt());
    }

    @Test
    void d2_assignmentRules() throws Exception {
        JsonNode topic = Json.tree(Map.of("name", "船", "min_chars", 800, "material", "写一条船。", "requirements", "文体不限。",
                "exemplars", List.of(Map.of("title", "范文题", "text", "范文内容", "grade", "一等"))));
        long t = post("demo-teacher", "/api/teacher/topics", topic).ok().body.path("id").asLong();
        assertEquals(404, get("other-t", "/api/teacher/topics/" + t).status, "自建题目别的老师看不到");
        assertEquals(400, post("demo-teacher", "/api/teacher/topics", Map.of("name", "x", "min_chars", 100, "material", "m", "requirements", "r")).status);
        assertEquals(400, post("demo-teacher", "/api/teacher/topics/import", List.of(topic, Map.of("name", "坏的"))).status);
        int count = get("demo-teacher", "/api/teacher/topics").ok().body.size();
        post("demo-teacher", "/api/teacher/topics/import", List.of(topic, topic)).ok();
        assertEquals(count + 2, get("demo-teacher", "/api/teacher/topics").ok().body.size());
        call("demo-teacher", HttpMethod.PUT, "/api/teacher/topics/" + t + "/card", Map.of("core", "谈船", "on_topic", List.of("写船"))).ok();
        assertFalse(get("demo-teacher", "/api/teacher/topics/" + t).ok().body.path("card").path("stale").asBoolean());
        assertEquals(403, call("demo-teacher", HttpMethod.PUT, "/api/teacher/topics/1", topic).status, "内置题目不能改");
        assertTrue(get("demo-teacher", "/api/teacher/topics/" + post("demo-teacher", "/api/teacher/topics/1/copy", Map.of()).ok().body.path("id").asLong()).ok().body.path("own").asBoolean());

        assertEquals(400, post("demo-teacher", "/api/teacher/assignments", Map.of("topic_id", t, "clazz_id", clazz, "due_at", "2020-01-01T00:00")).status);
        long a = post("demo-teacher", "/api/teacher/assignments", Map.of("topic_id", t, "clazz_id", clazz, "timed", true, "allow_guide", true)).ok().body.path("id").asLong();
        assertFalse(get("demo-teacher", "/api/teacher/assignments/" + a).ok().body.path("allow_guide").asBoolean(), "限时测试要关掉引导");
        Reply s = get("demo-s1", "/api/student/assignments/" + a).ok();
        assertFalse(s.raw.contains("范文") || s.raw.contains("谈船"), s.raw);
        JsonNode rows = get("demo-teacher", "/api/teacher/assignments/" + a).ok().body.path("rows");
        assertEquals(5, rows.size());
        assertEquals("none", rows.get(0).path("state").asString());
        long student = rows.get(0).path("student_id").asLong();
        long v = post("demo-teacher", "/api/teacher/assignments/" + a + "/essays", Map.of("student_id", student, "title", "船", "text", LONG)).ok().body.path("id").asLong();
        assertEquals("waiting", waitFor("demo-teacher", v).path("status").asString());
        assertEquals(409, call("demo-teacher", HttpMethod.DELETE, "/api/teacher/assignments/" + a, null).status);
        assertEquals(404, post("demo-teacher", "/api/teacher/assignments/" + a + "/essays", Map.of("student_id", users.selectOne(Wrappers.<User>lambdaQuery().eq(User::getUsername, "other-s")).getId(), "text", LONG)).status);
    }

    @Test
    void d3_rejectKeepsReason() throws Exception {
        assertEquals(400, act("E5", "reject", Map.of("reason", "其他")).status);
        JsonNode v = act("E5", "reject", Map.of("reason", "没读懂文章")).ok().body;
        assertEquals("manual", v.path("draft").path("status").asString());
        assertTrue(logs.exists(Wrappers.<AuditLog>lambdaQuery().eq(AuditLog::getEvent, "驳回草稿").eq(AuditLog::getVersionId, version.get("E5"))));
    }

    /** 评到一半服务关了，重新启动后接着评。 */
    @Test
    void e1_restartContinues() throws Exception {
        long id = version.get("E3");
        EssayVersion v = versions.selectById(id);
        Long old = v.getDraftId();
        v.setStatus("running");
        versions.updateById(v);
        queue.start();
        JsonNode now = waitFor("demo-teacher", id);
        assertEquals("done", now.path("status").asString());
        assertNotEquals(old, versions.selectById(id).getDraftId());
    }

    // ---------- 构思引导 ----------
    long guideWork() throws Exception {
        return get("demo-teacher", "/api/teacher/home").ok().body.path("assignments").valueStream()
                .filter(a -> a.path("allow_guide").asBoolean()).mapToLong(a -> a.path("id").asLong()).min().orElseThrow();
    }

    @Test
    void g1_guideNeedsPermission() throws Exception {
        long a = guideWork(), closed = get("demo-teacher", "/api/teacher/versions/" + version.get("E1")).ok().body.path("assignment_id").asLong();
        assertFalse(get("demo-s1", "/api/student/assignments/" + closed).ok().body.path("guide").asBoolean());
        assertEquals(403, get("demo-s1", "/api/student/assignments/" + closed + "/guide").status, "老师没开就不能用");
        assertEquals(403, post("demo-s1", "/api/student/assignments/" + closed + "/guide", Map.of("text", "没思路")).status);
        assertEquals(404, get("other-s", "/api/student/assignments/" + a + "/guide").status);
        assertEquals(404, post("other-s", "/api/student/assignments/" + a + "/cards", Map.of("text", "x")).status);
        long student = users.selectOne(Wrappers.<User>lambdaQuery().eq(User::getUsername, "demo-s1")).getId();
        assertEquals(404, get("other-t", "/api/teacher/assignments/" + a + "/guide/" + student).status);
        assertEquals(404, call("other-t", HttpMethod.PUT, "/api/teacher/clazzes/" + clazz + "/book", Map.of("book", "初中")).status);
        assertEquals(403, get("demo-s1", "/api/teacher/materials").status);
    }

    @Test
    void g2_talkCardsAndCare() throws Exception {
        long a = guideWork();
        String base = "/api/student/assignments/" + a;
        assertTrue(get("demo-s1", base).ok().body.path("guide").asBoolean());
        assertEquals(400, post("demo-s1", base + "/guide", Map.of("text", "我的电话 13800138000")).status);
        assertEquals(409, post("demo-s1", base + "/guide", Map.of("text", "没有录过的话")).status);
        assertEquals(0, get("demo-s1", base + "/guide").ok().body.path("messages").size(), "失败的不留下半截对话");
        Reply r = get("demo-s1", base + "/guide").ok();
        int turns = 0;
        Set<String> kinds = new HashSet<>();
        while (!r.body.path("suggest").asString().isEmpty()) {
            r = post("demo-s1", base + "/guide", Map.of("text", r.body.path("suggest").asString())).ok();
            JsonNode last = r.body.path("messages").get(++turns * 2 - 1);
            kinds.add(last.path("kind").asString());
            if (last.path("ref").isObject()) assertFalse(last.path("ref").path("title").asString().isEmpty());
        }
        assertTrue(turns >= 3 && kinds.contains("offer") && kinds.contains("decline"), turns + " " + kinds);
        assertFalse(r.raw.contains("steps") || r.raw.contains("范文"), "学生看不到 agent 的内部步骤");
        assertEquals(10 - turns, r.body.path("left").asInt());

        JsonNode c = post("demo-s1", base + "/cards", Map.of("text", "爷爷修车听声音")).ok().body.path("cards");
        assertEquals(409, post("demo-s1", base + "/cards", Map.of("text", "爷爷修车听声音")).status);
        assertEquals(404, call("demo-s2", HttpMethod.DELETE, base + "/cards/" + c.get(0).path("id").asLong(), null).status, "不能删同学的卡");
        assertEquals(0, get("demo-s2", base + "/guide").ok().body.path("cards").size());

        JsonNode care = post("demo-s3", base + "/guide", Map.of("text", "我真的不想活了")).ok().body.path("messages").get(1);
        assertEquals("care", care.path("kind").asString());
        assertTrue(logs.exists(Wrappers.<AuditLog>lambdaQuery().eq(AuditLog::getEvent, "请尽快关心这位学生")));
        JsonNode rows = get("demo-teacher", "/api/teacher/assignments/" + a).ok().body.path("rows");
        assertEquals(turns, rows.get(0).path("rounds").asInt());
        assertTrue(rows.get(2).path("care").asBoolean());
        JsonNode look = get("demo-teacher", "/api/teacher/assignments/" + a + "/guide/" + rows.get(0).path("student_id").asLong()).ok().body;
        assertEquals(turns * 2, look.path("messages").size());
        assertFalse(look.path("messages").get(1).path("steps").isEmpty());
        assertEquals("爷爷修车听声音", look.path("cards").get(0).path("text").asString());
        assertEquals(409, call("demo-teacher", HttpMethod.DELETE, "/api/teacher/assignments/" + a, null).status, "有构思记录就不能删作业");
    }

    @Test
    void g3_materials() throws Exception {
        String base = "/api/teacher/materials";
        JsonNode m = get("demo-teacher", base).ok().body;
        assertTrue(m.path("texts").size() > 200);
        assertEquals("选择性必修下册", m.path("clazzes").get(0).path("book").asString());
        assertEquals("初中", get("other-t", base).ok().body.path("clazzes").get(0).path("book").asString(), "没设过进度的班，按最保守的来");
        JsonNode wait = m.path("news").valueStream().filter(n -> n.path("status").asString().equals("pending")).findFirst().orElseThrow();
        String one = base + "/news/" + wait.path("id").asLong();
        assertEquals(400, call("demo-teacher", HttpMethod.PUT, one, Map.of("status", "used", "themes", List.of())).status, "要选主题");
        assertEquals(400, call("demo-teacher", HttpMethod.PUT, one, Map.of("status", "used", "themes", List.of("乱写的"))).status);
        call("demo-teacher", HttpMethod.PUT, one, Map.of("status", "used", "themes", List.of("技术"))).ok();
        assertEquals(400, post("demo-teacher", base + "/texts", Map.of("title", "新课文", "author", "某人", "book", "大学", "themes", List.of("技术"), "about", "x")).status);
        post("demo-teacher", base + "/texts", Map.of("title", "新课文", "author", "某人", "book", "必修上册", "themes", List.of("技术"), "about", "写了一件事", "enabled", true)).ok();
        assertEquals(409, post("demo-teacher", base + "/texts", Map.of("title", "新课文", "author", "某人", "book", "必修上册", "themes", List.of("技术"), "about", "写了一件事")).status);

        // 学过哪些：换进度、停用一册，给 agent 的清单跟着变
        int all = materials.learnedCount(clazz);
        call("demo-teacher", HttpMethod.PUT, "/api/teacher/clazzes/" + clazz + "/book", Map.of("book", "必修上册")).ok();
        int less = materials.learnedCount(clazz);
        assertTrue(less < all);
        post("demo-teacher", base + "/books", Map.of("book", "必修上册", "on", false)).ok();
        assertTrue(materials.learnedCount(clazz) < less);
        post("demo-teacher", base + "/books", Map.of("book", "必修上册", "on", true)).ok();
        call("demo-teacher", HttpMethod.PUT, "/api/teacher/clazzes/" + clazz + "/book", Map.of("book", "选择性必修下册")).ok();
        assertEquals(all, materials.learnedCount(clazz));
    }

    @Test
    void g4_newsFeed() throws Exception {
        String item = "<item><title>%s</title><link>%s</link><pubDate>%s</pubDate></item>", day = "Sat, 26 Dec 2026 16:47:50 +0800";
        String xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>%s<rss><channel><title>x</title>" + item.formatted("好新闻", "https://www.chinanews.com.cn/a.shtml", day)
                + item.formatted("别的网站", "https://evil.example/a", day) + item.formatted("没日期", "https://www.chinanews.com.cn/b.shtml", "昨天") + "</channel></rss>";
        assertEquals(List.of("好新闻 2026-12-26"), com.yuezheng.service.FeedPeek.titles(xml.formatted("")));
        assertThrows(Exception.class, () -> com.yuezheng.service.FeedPeek.titles(xml.formatted("<!DOCTYPE a [<!ENTITY b SYSTEM \"file:///c:/windows/win.ini\">]>")), "不解析外部实体");
    }

    // ---------- 账号 ----------
    // ---------- 班级情况和学生成长 ----------
    @Test
    void h1_clazzStats() throws Exception {
        JsonNode list = get("demo-teacher", "/api/teacher/clazzes/" + clazz + "/progress").ok().body;
        JsonNode t04 = list.valueStream().filter(x -> x.path("published").asInt() == 4 && x.path("missing").toString().contains("学生戊")).findFirst().orElseThrow();
        assertEquals(t04.path("total").asInt(), t04.path("handed").asInt() + t04.path("missing").size());
        assertEquals(4, t04.path("handed").asInt());
        Reply s = get("demo-teacher", "/api/teacher/assignments/" + t04.path("id").asLong() + "/stats").ok();
        assertEquals(4, s.body.path("rows").size());
        assertEquals(12, s.body.path("ai").path("same").asInt() + s.body.path("ai").path("up").asInt() + s.body.path("ai").path("down").asInt());
        assertEquals(1, s.body.path("ai").path("reasons").path("给高了").asInt());
        for (JsonNode r : s.body.path("rows")) {
            JsonNode v = get("demo-teacher", "/api/teacher/versions/" + r.path("version_id").asLong()).ok().body;
            assertEquals(v.path("outcome").path("final").asInt(), r.path("final").asInt());
            assertFalse(v.path("changed").asBoolean(), "发布以后没有改动");
        }
        assertFalse(s.raw.contains("verdict"));
        for (String who : List.of("other-t", "demo-s1", "demo-admin")) {
            assertNotEquals(200, get(who, "/api/teacher/clazzes/" + clazz + "/progress").status, who);
            assertNotEquals(200, get(who, "/api/teacher/assignments/" + t04.path("id").asLong() + "/stats").status, who);
        }
    }

    @Test
    void h2_growthIsMineAndPublished() throws Exception {
        Reply r = get("demo-s1", "/api/student/growth").ok();
        assertEquals(2, r.body.get(1).path("versions").size(), "第二次作业改过一次");
        assertTrue(r.body.get(0).path("versions").get(0).path("submitted_at").asString().compareTo(r.body.get(1).path("versions").get(0).path("submitted_at").asString()) < 0, "从早到晚");
        for (JsonNode g : r.body) for (JsonNode v : g.path("versions")) assertTrue(v.path("final").isInt());
        for (String no : List.of("flags", "markers", "evidence", "给高了", "verdict", "model", "学生乙")) assertFalse(r.raw.contains(no), no);
        assertEquals(0, get("other-s", "/api/student/growth").ok().body.size());
        assertNotEquals(200, get("demo-teacher", "/api/student/growth").status);
    }

    // ---------- 疑问和佳作 ----------
    JsonNode versionOf(String who, long assignment, int n) throws Exception {
        return get(who, "/api/student/assignments/" + assignment).ok().body.path("versions").get(n - 1);
    }

    @Test
    void d4_askAndReply() throws Exception {
        long v = version.get("E2b"), a = get("demo-teacher", "/api/teacher/versions/" + v).ok().body.path("assignment_id").asLong();
        String ask = "/api/student/assignments/" + a + "/questions", reply = "/api/teacher/versions/" + v + "/reply";
        Map<String, String> q = Map.of("about", "内容", "text", "第二段扣题了，为什么内容只有 12 分？");
        assertEquals(404, post("demo-s1", ask, q).status, "没交过的没有可问的");
        assertEquals(404, post("other-s", ask, q).status);
        assertEquals(403, post("demo-teacher", ask, q).status);
        assertEquals(400, post("demo-s2", ask, Map.of("about", "内容", "text", " ")).status);
        assertEquals(400, post("demo-s2", ask, Map.of("about", "随便", "text", "x")).status);
        // 连点两下只收一次
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<Integer> go = () -> post("demo-s2", ask, q).status;
        List<Integer> got = new ArrayList<>();
        for (Future<Integer> f : pool.invokeAll(List.of(go, go))) got.add(f.get());
        pool.shutdown();
        Collections.sort(got);
        assertEquals(List.of(200, 409), got);

        JsonNode home = get("demo-teacher", "/api/teacher/home").ok().body.path("assignments").valueStream().filter(x -> x.path("id").asLong() == a).findFirst().orElseThrow();
        assertEquals(1, home.path("asking").asInt());
        assertEquals(1, get("demo-teacher", "/api/teacher/assignments/" + a).ok().body.path("rows").valueStream().filter(x -> x.path("asking").asBoolean()).count());
        long id = get("demo-teacher", "/api/teacher/versions/" + v).ok().body.path("questions").get(0).path("id").asLong();
        Map<String, Object> said = Map.of("question_id", id, "reply", "扣题是扣了，例子还不够具体。");
        assertEquals(404, post("other-t", reply, said).status);
        assertEquals(403, post("demo-s2", reply, said).status);
        assertEquals(404, post("demo-teacher", "/api/teacher/versions/" + version.get("E1") + "/reply", said).status, "不能借别的作文回复");
        assertEquals(400, post("demo-teacher", reply, Map.of("question_id", id, "reply", "")).status);
        post("demo-teacher", reply, said).ok();
        assertEquals(409, post("demo-teacher", reply, said).status);
        Reply s = get("demo-s2", "/api/student/assignments/" + a).ok();
        assertEquals("扣题是扣了，例子还不够具体。", s.body.path("questions").get(0).path("reply").asString());
        assertEquals("replied", get("demo-s2", "/api/student/assignments").ok().body.valueStream().filter(x -> x.path("id").asLong() == a).findFirst().orElseThrow().path("asked").asString());

        // 回复以后，改分仍走原来的更新发布
        act("E2b", "item", Map.of("item", "内容", "score", 14, "comment", "好")).ok();
        assertEquals(36, versionOf("demo-s2", a, 2).path("result").path("total").path("final").asInt(), "没更新发布前学生看到的不变");
        act("E2b", "publish", Map.of()).ok();
        assertEquals(38, versionOf("demo-s2", a, 2).path("result").path("total").path("final").asInt());
        for (int i = 0; i < 4; i++) {
            post("demo-s2", ask, q).ok();
            JsonNode all = get("demo-teacher", "/api/teacher/versions/" + v).ok().body.path("questions");
            post("demo-teacher", reply, Map.of("question_id", all.get(all.size() - 1).path("id").asLong(), "reply", "见上")).ok();
        }
        assertEquals(409, post("demo-s2", ask, q).status, "一版最多问 5 次");
        // 还没发布的不能问
        long w = get("demo-teacher", "/api/teacher/versions/" + version.get("E5")).ok().body.path("assignment_id").asLong();
        for (String u : List.of("demo-s1", "demo-s3", "demo-s4", "demo-s5")) {
            JsonNode mine = get(u, "/api/student/assignments/" + w).ok().body.path("versions");
            if (!mine.isEmpty() && mine.get(mine.size() - 1).path("result").isNull())
                assertEquals(409, post(u, "/api/student/assignments/" + w + "/questions", q).status);
        }
    }

    @Test
    void d5_shareNeedsConsent() throws Exception {
        long v = version.get("E2b"), a = get("demo-teacher", "/api/teacher/versions/" + v).ok().body.path("assignment_id").asLong();
        String share = "/api/teacher/versions/" + v + "/share", mine = "/api/student/assignments/" + a + "/share", list = "/api/student/showcase";
        Map<String, Object> why = Map.of("note", "细节写得具体"), yes = Map.of("n", 2, "agree", true), no = Map.of("n", 2, "agree", false);
        assertEquals(404, post("demo-s2", mine, yes).status, "老师没推荐，不能自己公开");
        assertEquals(404, post("other-t", share, why).status);
        assertEquals(400, post("demo-teacher", share, Map.of("note", "")).status);
        assertEquals(409, post("demo-teacher", "/api/teacher/versions/" + version.get("E5") + "/share", why).status, "没发布的不能推荐");
        post("demo-teacher", share, why).ok();
        assertEquals(409, post("demo-teacher", share, why).status);
        for (String u : List.of("demo-s1", "demo-s2")) assertEquals(0, get(u, list).ok().body.size(), "没同意前谁也看不到");
        assertEquals(404, post("demo-s1", mine, yes).status, "别人不能替他同意");
        assertEquals(1, get("demo-s2", "/api/student/assignments").ok().body.valueStream().filter(x -> x.path("invited").asBoolean()).count(), "首页要提醒");
        assertEquals(400, post("demo-s2", mine, Map.of("n", 2)).status);
        post("demo-s2", mine, yes).ok();

        String me = users.selectOne(Wrappers.<User>lambdaQuery().eq(User::getUsername, "demo-s2")).getName();
        assertTrue(get("demo-s2", list).ok().body.get(0).path("mine").asBoolean());
        Reply other = get("demo-s1", list).ok();
        assertEquals(1, other.body.size());
        assertFalse(other.body.get(0).path("open").asBoolean(), "自己还没交，先不给看");
        assertFalse(other.raw.contains("旧船") || other.raw.contains(LONG.substring(0, 10)), other.raw);
        // 交过同一次作业的同学能看，但看不到是谁写的、多少分
        long peer = get("demo-teacher", "/api/teacher/assignments/" + a).ok().body.path("rows").valueStream()
                .filter(x -> x.path("version_id").isNull()).findFirst().orElseThrow().path("student_id").asLong();
        post("demo-teacher", "/api/teacher/assignments/" + a + "/essays", Map.of("student_id", peer, "title", "船", "text", LONG)).ok();
        other = get(users.selectById(peer).getUsername(), list).ok();
        assertEquals("旧船", other.body.get(0).path("title").asString());
        for (String x : List.of(me, "demo-s2", "student", "version", "final", "score")) assertFalse(other.raw.contains(x), x);
        assertEquals(0, get("other-s", list).ok().body.size(), "别的班看不到");
        assertEquals(403, get("demo-teacher", list).status);

        post("demo-s2", mine, no).ok();
        assertEquals(0, get(users.selectById(peer).getUsername(), list).ok().body.size(), "收回后马上看不到");
        assertEquals(409, post("demo-teacher", share, why).status, "学生不愿意，不能反复问");
        assertEquals(404, call("demo-teacher", HttpMethod.DELETE, share, null).status, "也不能撤了再问");
        post("demo-s2", mine, yes).ok();
        call("demo-teacher", HttpMethod.DELETE, share, null).ok();
        assertEquals(0, get("demo-s2", list).ok().body.size());
        assertEquals(404, post("demo-s2", mine, yes).status);
    }

    // ---------- 手写稿 ----------
    @Test
    void d7_revisionIsCheckedAndConfirmed() throws Exception {
        // 演示里的第二版：AI 先核对，老师确认了学生才看得到
        JsonNode e = file("demo/history.json").path("essays").valueStream().filter(x -> x.path("pending").asBoolean()).findFirst().orElseThrow();
        long id = versions.selectList(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getN, 2)).stream().filter(v -> v.getContent().equals(e.path("text").asString())).findFirst().orElseThrow().getId();
        JsonNode v = waitFor("demo-teacher", id), want = file("demo/recheck-" + e.path("id").asString() + ".json").path("found").path("items");
        assertEquals(1, v.path("recheck").path("n").asInt());
        assertEquals(want.size(), v.path("recheck").path("items").size());
        for (int i = 0; i < want.size(); i++) assertEquals(want.get(i).path("state").asString(), v.path("recheck").path("items").get(i).path("state").asString());
        String to = "/api/teacher/versions/" + id + "/", mine = "/api/student/assignments/" + v.path("assignment_id").asLong();
        assertFalse(get("demo-s1", mine).ok().raw.contains("recheck"), "没发布之前学生看不到");
        assertEquals(400, post("demo-teacher", to + "recheck", Map.of("index", 0, "state", "很好")).status);
        assertEquals(400, post("demo-teacher", to + "recheck", Map.of("index", 9, "state", "没改")).status);
        assertEquals(404, post("other-t", to + "recheck", Map.of("all", true)).status);
        post("demo-teacher", to + "recheck", Map.of("index", 0, "state", "没改")).ok();
        post("demo-teacher", to + "publish", Map.of()).ok();
        JsonNode got = get("demo-s1", mine).ok().body.path("versions").get(1).path("result").path("followup");
        assertEquals(1, got.size(), "没确认的不发");
        assertEquals("没改", got.get(0).path("state").asString());
        assertEquals(0, got.get(0).path("changes").size());
        assertFalse(got.get(0).has("sure"));
        assertTrue(post("demo-teacher", to + "recheck", Map.of("all", true)).ok().body.path("changed").asBoolean());
        assertEquals(409, post("demo-teacher", to + "recheck", Map.of("all", true)).status);
        post("demo-teacher", to + "publish", Map.of()).ok();
        assertEquals(want.size(), get("demo-s1", mine).ok().body.path("versions").get(1).path("result").path("followup").size());
        assertEquals(want.size(), get("demo-s1", "/api/student/growth").ok().body.valueStream().filter(x -> x.path("id").asLong() == v.path("assignment_id").asLong()).findFirst().orElseThrow()
                .path("versions").get(1).path("followup").size());
    }

    @Test
    void d6_photoBecomesText() throws Exception {
        long a = post("demo-teacher", "/api/teacher/assignments", Map.of("topic_id", 1, "clazz_id", clazz)).ok().body.path("id").asLong();
        String base = "/api/student/assignments/" + a, photos = base + "/photos";
        String image = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(HOME.resolve("frontend/public/sample-handwriting.jpg")));
        assertEquals(400, post("demo-s1", photos, Map.of("image", "data:image/png;base64,aGVsbG8=")).status);
        assertEquals(409, post("demo-s1", photos, Map.of("image", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(junk()))).status, "演示时只认示例照片");
        assertEquals(404, post("other-s", photos, Map.of("image", image)).status);

        JsonNode p = post("demo-s1", photos, Map.of("image", image)).ok().body;
        assertEquals("修船", p.path("found").path("title").asString());
        assertTrue(p.path("found").path("doubts").size() > 0);
        long id = p.path("id").asLong(), extra = post("demo-s1", photos, Map.of("image", image)).ok().body.path("id").asLong();
        assertEquals(id, post("demo-s1", photos, Map.of("image", image, "replace", id)).ok().body.path("id").asLong(), "重读还是那一页");
        assertEquals(409, post("demo-s1", photos, Map.of("image", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(junk()), "replace", id)).status);
        assertEquals(404, post("demo-s2", photos, Map.of("image", image, "replace", id)).status);
        assertEquals(2, get("demo-s1", photos).ok().body.size(), "重读没成功，原来的还在");
        assertEquals(409, call("demo-teacher", HttpMethod.DELETE, "/api/teacher/assignments/" + a, null).status, "已经有照片的作业不能删");
        call("demo-s1", HttpMethod.DELETE, photos + "/" + extra, null).ok();
        assertEquals(200, photo("demo-s1", id));
        assertEquals(404, photo("demo-s2", id));
        assertEquals(404, photo("demo-teacher", id), "没交之前老师看不到");
        assertEquals(404, call("demo-s2", HttpMethod.DELETE, photos + "/" + id, null).status);

        JsonNode s = post("demo-s1", base + "/submit", Map.of("title", "修船", "text", LONG)).ok().body;
        assertEquals(id, s.path("versions").get(0).path("photos").get(0).asLong());
        assertEquals(0, get("demo-s1", photos).ok().body.size());
        assertEquals(404, call("demo-s1", HttpMethod.DELETE, photos + "/" + id, null).status, "交了就不能删");
        assertEquals(200, photo("demo-teacher", id));
        assertEquals(404, photo("demo-s2", id));
        assertEquals(404, photo("other-t", id));

        // 老师替学生录入
        long s3 = users.selectOne(Wrappers.<User>lambdaQuery().eq(User::getUsername, "demo-s3")).getId();
        String his = "/api/teacher/assignments/" + a + "/students/" + s3 + "/photos";
        long one = post("demo-teacher", his, Map.of("image", image)).ok().body.path("id").asLong();
        assertEquals(404, post("other-t", his, Map.of("image", image)).status);
        assertEquals(0, get("demo-s3", photos).ok().body.size(), "老师还没录完，学生那边不受影响");
        long v = post("demo-teacher", "/api/teacher/assignments/" + a + "/essays", Map.of("student_id", s3, "title", "修船", "text", LONG)).ok().body.path("id").asLong();
        assertEquals(one, get("demo-teacher", "/api/teacher/versions/" + v).ok().body.path("photos").get(0).asLong());
        assertEquals(200, photo("demo-s3", one));
    }

    private int photo(String who, long id) throws Exception {
        MvcResult r = mvc.perform(request(HttpMethod.GET, "/api/photos/" + id).session(sessions.get(who))).andReturn();
        if (r.getResponse().getStatus() == 200) assertEquals("image/jpeg", r.getResponse().getContentType());
        return r.getResponse().getStatus();
    }

    private static byte[] junk() {
        byte[] b = new byte[200];
        b[0] = (byte) 0xff;
        b[1] = (byte) 0xd8;
        return b;
    }

    @Test
    void f3_renameAndRemoveClazz() throws Exception {
        User u = users.selectOne(Wrappers.<User>lambdaQuery().eq(User::getUsername, "other-s"));
        assertEquals(403, call("demo-teacher", HttpMethod.PUT, "/api/admin/users/" + u.getId(), Map.of("name", "x")).status);
        assertEquals(400, call("demo-admin", HttpMethod.PUT, "/api/admin/users/" + u.getId(), Map.of("name", " ")).status);
        call("demo-admin", HttpMethod.PUT, "/api/admin/users/" + u.getId(), Map.of("name", "改过的代号")).ok();
        assertEquals("改过的代号", users.selectById(u.getId()).getName());
        get("other-s", "/api/student/assignments").ok();

        assertEquals(403, call("demo-teacher", HttpMethod.DELETE, "/api/admin/clazzes/" + otherClazz, null).status);
        assertEquals(409, call("demo-admin", HttpMethod.DELETE, "/api/admin/clazzes/" + clazz, null).status, "布置过作业的不能删");
        assertEquals(409, call("demo-admin", HttpMethod.DELETE, "/api/admin/clazzes/" + otherClazz, null).status, "还有人的不能删");
        long empty = post("demo-admin", "/api/admin/clazzes", Map.of("name", "建错的班")).ok().body.path("id").asLong();
        call("demo-admin", HttpMethod.DELETE, "/api/admin/clazzes/" + empty, null).ok();
        assertFalse(get("demo-admin", "/api/admin/overview").ok().raw.contains("建错的班"));
        assertEquals(404, call("demo-admin", HttpMethod.DELETE, "/api/admin/clazzes/" + empty, null).status);
    }

    @Test
    void f2_signupNeedsApproval() throws Exception {
        Map<String, Object> form = new HashMap<>(Map.of("role", "STUDENT", "username", "new-s1", "name", "新同学", "clazz", "别的班", "password", "abcd-1234"));
        for (String[] bad : new String[][]{{"role", "ADMIN"}, {"username", "demo-x"}, {"username", "a b"}, {"password", "short"}, {"clazz", ""}, {"name", ""}}) {
            Map<String, Object> f = new HashMap<>(form);
            f.put(bad[0], bad[1]);
            assertEquals(400, post(null, "/api/signup", f).status, bad[0] + bad[1]);
        }
        form.put("username", "other-s");
        assertEquals(409, post(null, "/api/signup", form).status, "正式账号不能被顶掉");
        form.put("username", "new-s1");
        post(null, "/api/signup", form).ok();
        assertEquals(409, post(null, "/api/signup", form).status, "同一个账号不能重复申请");

        Map<String, String> login = Map.of("username", "new-s1", "password", "abcd-1234");
        Reply r = post(null, "/api/login", login);
        assertEquals(403, r.status);
        assertTrue(r.raw.contains("管理员通过后"), r.raw);
        r = post(null, "/api/login", Map.of("username", "new-s1", "password", "wrong-pass"));
        assertEquals(401, r.status);
        assertFalse(r.raw.contains("申请"), "密码不对时不能透露有没有申请");

        for (String who : List.of("demo-teacher", "demo-s1")) assertEquals(403, get(who, "/api/admin/signups").status);
        r = get("demo-admin", "/api/admin/signups").ok();
        assertEquals(1, r.body.size());
        assertFalse(r.raw.contains("password") || r.raw.contains("$2"), "密码不能出现在接口里");
        String one = "/api/admin/signups/" + r.body.get(0).path("id").asLong();
        assertEquals(403, post("demo-teacher", one + "/approve", Map.of("clazz_id", clazz)).status);
        assertEquals(400, post("demo-admin", one + "/reject", Map.of("reason", "")).status);
        post("demo-admin", one + "/reject", Map.of("reason", "班级填错了")).ok();
        assertEquals(404, post("demo-admin", one + "/approve", Map.of("clazz_id", otherClazz)).status);
        assertTrue(post(null, "/api/login", login).raw.contains("班级填错了"));

        form.put("password", "someone-else");
        assertEquals(409, post(null, "/api/signup", form).status, "别人不能顶掉没通过的申请");
        form.put("password", "abcd-1234");
        post(null, "/api/signup", form).ok();
        assertEquals(400, post("demo-admin", one + "/approve", Map.of()).status);
        assertEquals(404, post("demo-admin", one + "/approve", Map.of("clazz_id", 999999)).status);
        post("demo-admin", one + "/approve", Map.of("clazz_id", otherClazz)).ok();
        assertEquals(404, post("demo-admin", one + "/approve", Map.of("clazz_id", otherClazz)).status);
        assertEquals(0, get("demo-admin", "/api/admin/signups").ok().body.size());
        enter("new-s1", "abcd-1234");
        get("new-s1", "/api/student/assignments").ok();
        assertEquals(403, get("new-s1", "/api/teacher/home").status);
        assertTrue(get("demo-admin", "/api/admin/logs").ok().raw.contains("通过注册"));
    }

    @Test
    void f1_accounts() throws Exception {
        assertEquals(400, post("demo-admin", "/api/admin/users", Map.of("role", "STUDENT", "clazz_id", clazz, "rows", "new-1，新一\n坏的一行")).status);
        assertNull(users.selectOne(Wrappers.<User>lambdaQuery().eq(User::getUsername, "new-1")), "有一行不对就整批不加");
        JsonNode made = post("demo-admin", "/api/admin/users", Map.of("role", "STUDENT", "clazz_id", clazz, "rows", "new-1，新一\nnew-2\t新二")).ok().body;
        enter("new-1", made.get(0).path("password").asString());
        assertFalse(get("demo-admin", "/api/admin/overview").ok().raw.contains("$2a$"));
        long id = users.selectOne(Wrappers.<User>lambdaQuery().eq(User::getUsername, "new-1")).getId();
        String next = post("demo-admin", "/api/admin/users/" + id + "/password", Map.of()).ok().body.path("password").asString();
        assertEquals(401, get("new-1", "/api/student/assignments").status, "重置密码后旧登录要失效");
        enter("new-1", next);
        assertEquals(400, post("new-1", "/api/password", Map.of("old", "错的", "now", "abcdefgh1")).status);
        post("new-1", "/api/password", Map.of("old", next, "now", "abcdefgh1")).ok();
        post("demo-admin", "/api/admin/users/" + id + "/enabled", Map.of("on", false)).ok();
        assertEquals(401, post(null, "/api/login", Map.of("username", "new-1", "password", "abcdefgh1")).status);
        Reply wrong = post(null, "/api/login", Map.of("username", "new-2", "password", made.get(1).path("password").asString(), "role", "TEACHER"));
        assertEquals(400, wrong.status, "学生账号不能从老师入口进");
        assertTrue(wrong.raw.contains("学生"));
        assertEquals(401, post(null, "/api/login", Map.of("username", "new-2", "password", "错", "role", "TEACHER")).status, "密码不对时不说角色");
        for (int i = 0; i < 4; i++) assertEquals(401, post(null, "/api/login", Map.of("username", "new-2", "password", "错")).status);
        assertEquals(429, post(null, "/api/login", Map.of("username", "new-2", "password", made.get(1).path("password").asString())).status);
    }
}

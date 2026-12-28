package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.Json;
import com.yuezheng.entity.*;
import com.yuezheng.mapper.*;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;

/** 第一次启动时准备数据，准备好才开放网页。内置题目；演示模式再加示例班级和 5 篇作文，正式使用只建一个管理员。 */
@Component
@DependsOnDatabaseInitialization
@RequiredArgsConstructor
public class Seed {
    private static final Logger log = LoggerFactory.getLogger(Seed.class);
    private final TopicService topicService;
    private final AccountService accounts;
    private final TopicMapper topics;
    private final UserMapper users;
    private final ClazzMapper clazzes;
    private final AssignmentMapper assignments;
    private final EssayMapper essays;
    private final EssayVersionMapper versions;
    private final ClazzProgressMapper progress;
    private final MaterialService materials;
    private final PublicationMapper publications;
    private final DraftStore draftStore;
    private final ReviewStore store;
    private final RecheckService rechecker;
    private final RecheckMapper rechecks;
    private final TransactionTemplate tx;
    @Value("${yz.home}")
    private String home;
    @Value("${yz.demo}")
    private boolean demo;
    @Value("${YZ_ADMIN_PASSWORD:}")
    private String adminPassword;

    @PostConstruct
    void prepare() {
        tx.executeWithoutResult(s -> {
            try {
                run();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    private void run() throws IOException {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(Path.of(home, "data", "topics"), "*.json")) {
            List<Path> sorted = new ArrayList<>();
            files.forEach(sorted::add);
            Collections.sort(sorted);
            for (Path f : sorted) {
                JsonNode t = Json.read(Files.readString(f));
                if (!topics.exists(Wrappers.<Topic>lambdaQuery().eq(Topic::getCode, t.path("id").asString()))) topicService.write(new Topic(), t, null, t.path("id").asString());
            }
        }
        materials.seed(home, demo);
        if (users.selectCount(null) == 0) {
            if (demo) demo();
            else admin();
        }
        if (demo && progress.selectCount(null) == 0) guideDemo();
        if (demo) {
            history();
            revisions();
        }
    }

    private void admin() throws IOException {
        if (!adminPassword.isEmpty()) {
            accounts.create("admin", "管理员", "ADMIN", adminPassword);
            return;
        }
        String p = accounts.newPassword();
        accounts.create("admin", "管理员", "ADMIN", p);
        Path f = Path.of(home, "data", "管理员初始密码.txt");
        Files.writeString(f, "账号 admin\n密码 " + p + "\n登录后请修改密码，然后删掉这个文件。\n");
        log.info("已建立管理员账号，初始密码写在 {}", f.toAbsolutePath().normalize());
    }

    /** 演示用：示例班学到最后一册，再布置一次开了引导的作业。 */
    private void guideDemo() {
        User teacher = accounts.byName("demo-teacher");
        Topic t = topics.selectOne(Wrappers.<Topic>lambdaQuery().eq(Topic::getCode, "T07"));
        Assignment old = teacher == null ? null : assignments.selectList(Wrappers.<Assignment>lambdaQuery().eq(Assignment::getTeacherId, teacher.getId()).orderByAsc(Assignment::getId).last("LIMIT 1")).stream().findFirst().orElse(null);
        if (old == null || t == null) return;
        ClazzProgress p = new ClazzProgress();
        p.setClazzId(old.getClazzId());
        p.setBook("选择性必修下册");
        p.setUpdatedAt(LocalDateTime.now());
        progress.insert(p);
        Assignment x = new Assignment();
        x.setTopicId(t.getId());
        x.setClazzId(old.getClazzId());
        x.setTeacherId(teacher.getId());
        x.setTimed(false);
        x.setAllowGuide(true);
        x.setCreatedAt(LocalDateTime.now());
        assignments.insert(x);
    }

    /** 演示用：前两次作业，已经评完发布。AI 草稿是真实录制，老师的改动写在 demo/history.json，是示例。 */
    private void history() throws IOException {
        JsonNode h = Json.read(Files.readString(Path.of(home, "demo", "history.json")));
        User teacher = accounts.byName("demo-teacher");
        if (teacher == null) return;
        Assignment first = assignments.selectList(Wrappers.<Assignment>lambdaQuery().eq(Assignment::getTeacherId, teacher.getId()).orderByAsc(Assignment::getId).last("LIMIT 1")).stream().findFirst().orElse(null);
        if (first == null) return;
        LocalDateTime start = first.getCreatedAt();
        Map<String, Assignment> made = new HashMap<>();
        for (JsonNode a : h.path("assignments")) {
            Topic t = topics.selectOne(Wrappers.<Topic>lambdaQuery().eq(Topic::getCode, a.path("topic").asString()));
            LocalDateTime at = start.minusDays(a.path("days_ago").asInt());
            if (assignments.exists(Wrappers.<Assignment>lambdaQuery().eq(Assignment::getClazzId, first.getClazzId()).eq(Assignment::getTopicId, t.getId()).lt(Assignment::getCreatedAt, start))) return;  // 已经有了
            Assignment x = new Assignment();
            x.setTopicId(t.getId());
            x.setClazzId(first.getClazzId());
            x.setTeacherId(teacher.getId());
            x.setDueAt(at.plusDays(7));
            x.setTimed(false);
            x.setAllowGuide(false);
            x.setCreatedAt(at);
            assignments.insert(x);
            made.put(a.path("topic").asString(), x);
        }
        for (JsonNode e : h.path("essays")) {
            if (e.path("pending").asBoolean()) continue;
            Assignment a = made.get(e.path("topic").asString());
            long student = accounts.byName(e.path("student").asString()).getId();
            Essay x = essays.selectOne(Wrappers.<Essay>lambdaQuery().eq(Essay::getAssignmentId, a.getId()).eq(Essay::getStudentId, student));
            LocalDateTime at = a.getCreatedAt().plusDays(e.path("day").asInt());
            if (x == null) {
                x = new Essay();
                x.setAssignmentId(a.getId());
                x.setStudentId(student);
                x.setCreatedAt(at);
                essays.insert(x);
            }
            JsonNode rec = Json.read(Files.readString(Path.of(home, "demo", "rec-" + e.path("id").asString() + ".json")));
            EssayVersion v = new EssayVersion();
            v.setEssayId(x.getId());
            v.setN(e.path("n").asInt());
            v.setTitle(e.path("title").asString());
            v.setContent(e.path("text").asString());
            v.setStatus("done");
            v.setTries(0);
            v.setSubmittedAt(at);
            versions.insert(v);
            JsonNode draft = rec.path("draft");
            draftStore.put(v, draft, rec.path("review"), rec.path("recorded_at").asString());
            for (JsonNode c : e.path("changes")) {
                TeacherReviewItem i = new TeacherReviewItem();
                i.setVersionId(v.getId());
                i.setDim(c.path("item").asString());
                i.setScore(c.path("score").asInt());
                i.setComment(c.path("comment").isString() ? c.path("comment").asString() : null);
                i.setReason(c.path("reason").asString());
                i.setNote("");
                store.put(i);
            }
            TeacherReview r = store.get(v.getId());
            r.setAccepted(draft.path("status").asString().equals("attention"));
            r.setNote(e.path("note").asString(""));
            store.save(r);
            JsonNode o = store.settle(v.getId(), draft);
            Publication p = new Publication();
            p.setVersionId(v.getId());
            p.setContent(Json.write(ReviewStore.result(draft, store.get(v.getId()), store.items(v.getId()), o)));
            p.setFinalScore(o.path("final").asInt());
            p.setTeacherId(teacher.getId());
            p.setPublishedAt(at.plusDays(1));
            publications.insert(p);
            v.setPublicationId(p.getId());
            versions.updateById(v);
        }
    }

    /** 演示用：改稿核对。已经发布的第二版补上核对结果，再放一篇等老师看的第二版。以前建的演示库也会补上。 */
    private void revisions() throws IOException {
        User teacher = accounts.byName("demo-teacher");
        if (teacher == null || rechecks.selectCount(null) > 0) return;
        for (JsonNode e : Json.read(Files.readString(Path.of(home, "demo", "history.json"))).path("essays")) {
            if (e.path("n").asInt() < 2) continue;
            User student = accounts.byName(e.path("student").asString());
            Topic t = topics.selectOne(Wrappers.<Topic>lambdaQuery().eq(Topic::getCode, e.path("topic").asString()));
            if (student == null) continue;
            for (Assignment a : assignments.selectList(Wrappers.<Assignment>lambdaQuery().eq(Assignment::getTopicId, t.getId()).eq(Assignment::getTeacherId, teacher.getId()).orderByAsc(Assignment::getCreatedAt).last("LIMIT 1"))) {
                Essay x = essays.selectOne(Wrappers.<Essay>lambdaQuery().eq(Essay::getAssignmentId, a.getId()).eq(Essay::getStudentId, student.getId()));
                List<EssayVersion> list = x == null ? List.of() : versions.selectList(Wrappers.<EssayVersion>lambdaQuery().eq(EssayVersion::getEssayId, x.getId()).orderByAsc(EssayVersion::getN));
                if (e.path("pending").asBoolean()) {
                    if (list.size() != 1 || list.get(0).getPublicationId() == null) continue;
                    EssayVersion v = new EssayVersion();
                    v.setEssayId(x.getId());
                    v.setN(2);
                    v.setTitle(e.path("title").asString());
                    v.setContent(e.path("text").asString());
                    v.setStatus("queued");
                    v.setTries(0);
                    v.setSubmittedAt(LocalDateTime.now());
                    versions.insert(v);
                } else if (list.size() > 1 && list.get(1).getPublicationId() != null && list.get(1).getContent().equals(e.path("text").asString())) {
                    EssayVersion v = list.get(1);
                    Publication p = publications.selectById(v.getPublicationId());
                    JsonNode rec = Json.read(Files.readString(Path.of(home, "demo", "recheck-" + e.path("id").asString() + ".json")));
                    Recheck r = rechecker.put(v, list.get(0), rec.path("advice"), rec.path("found"));
                    r.setTeacher(Json.write(e.path("followup")));
                    rechecks.updateById(r);
                    p.setContent(Json.write(rechecker.attach(v.getId(), (ObjectNode) Json.read(p.getContent()))));
                    publications.updateById(p);
                }
            }
        }
    }

    private void demo() throws IOException {
        JsonNode a = Json.read(Files.readString(Path.of(home, "demo", "accounts.json")));
        String password = a.path("password").asString();
        LocalDateTime now = LocalDateTime.now();
        accounts.create(a.path("admin").path("username").asString(), a.path("admin").path("name").asString(), "ADMIN", password);
        User teacher = accounts.create(a.path("teacher").path("username").asString(), a.path("teacher").path("name").asString(), "TEACHER", password);
        Clazz c = new Clazz();
        c.setName(a.path("clazz").asString());
        c.setCreatedAt(now);
        clazzes.insert(c);
        accounts.join(c.getId(), teacher.getId());
        Map<String, Long> students = new HashMap<>();
        for (JsonNode s : a.path("students")) {
            User u = accounts.create(s.path("username").asString(), s.path("name").asString(), "STUDENT", password);
            accounts.join(c.getId(), u.getId());
            students.put(u.getName(), u.getId());
        }
        Map<String, Long> made = new TreeMap<>();
        JsonNode list = Json.read(Files.readString(Path.of(home, "demo", "essays.json")));
        for (JsonNode e : list) made.put(e.path("topic").asString(), null);
        for (String code : made.keySet()) {
            Assignment x = new Assignment();
            x.setTopicId(topics.selectOne(Wrappers.<Topic>lambdaQuery().eq(Topic::getCode, code)).getId());
            x.setClazzId(c.getId());
            x.setTeacherId(teacher.getId());
            x.setTimed(false);
            x.setAllowGuide(false);
            x.setCreatedAt(now);
            assignments.insert(x);
            made.put(code, x.getId());
        }
        for (JsonNode e : list) {
            Essay x = new Essay();
            x.setAssignmentId(made.get(e.path("topic").asString()));
            x.setStudentId(students.get(e.path("student").asString()));
            x.setCreatedAt(now);
            essays.insert(x);
            EssayVersion v = new EssayVersion();
            v.setEssayId(x.getId());
            v.setN(1);
            v.setTitle(e.path("title").asString());
            v.setContent(e.path("text").asString());
            v.setStatus("queued");
            v.setTries(0);
            v.setSubmittedAt(now);
            versions.insert(v);
        }
    }
}

package com.yuezheng.controller;

import com.yuezheng.common.ApiException;
import com.yuezheng.entity.AuditLog;
import com.yuezheng.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/teacher")
@RequiredArgsConstructor
public class TeacherController {
    private final AssignmentService assignments;
    private final TopicService topics;
    private final EssayService essays;
    private final ReviewService reviews;
    private final MaterialService materials;
    private final GuideService guide;
    private final Access access;
    private final StatsService stats;
    private final QuestionService questions;
    private final ShowcaseService shows;
    private final TransactionTemplate tx;

    @GetMapping("/meta")
    Map<String, Object> meta() {
        return reviews.meta();
    }

    @GetMapping("/home")
    Map<String, Object> home() {
        return assignments.home();
    }

    // ---------- 班级情况 ----------
    @GetMapping("/clazzes/{id}/progress")
    List<Map<String, Object>> clazz(@PathVariable long id) {
        return stats.clazz(id);
    }

    @GetMapping("/assignments/{id}/stats")
    Map<String, Object> stats(@PathVariable long id) {
        return stats.assignment(id);
    }

    // ---------- 题目 ----------
    @GetMapping("/topics")
    List<Map<String, Object>> topics() {
        return topics.list();
    }

    @GetMapping("/topics/{id}")
    Map<String, Object> topic(@PathVariable long id) {
        return topics.view(access.topic(id));
    }

    @PostMapping("/topics")
    Map<String, Object> addTopic(@RequestBody JsonNode body) {
        return Map.of("id", topics.save(null, body));
    }

    /** 一次导入多道，有一道不对就都不导入。 */
    @PostMapping("/topics/import")
    Map<String, Object> importTopics(@RequestBody JsonNode body) {
        if (!body.isArray() || body.isEmpty() || body.size() > 50) throw ApiException.bad("文件里要有 1 到 50 道题");
        tx.executeWithoutResult(s -> {
            int n = 0;
            for (JsonNode t : body) {
                n++;
                try {
                    topics.save(null, t);
                } catch (ApiException e) {
                    throw ApiException.bad("第 " + n + " 道：" + e.getMessage());
                }
            }
        });
        return Map.of("count", body.size());
    }

    @PutMapping("/topics/{id}")
    void editTopic(@PathVariable long id, @RequestBody JsonNode body) {
        topics.save(id, body);
    }

    @PostMapping("/topics/{id}/copy")
    Map<String, Object> copyTopic(@PathVariable long id) {
        return Map.of("id", topics.copy(id));
    }

    @PutMapping("/topics/{id}/card")
    void saveCard(@PathVariable long id, @RequestBody JsonNode body) {
        topics.saveCard(id, body);
    }

    @PostMapping("/topics/{id}/analyze")
    void analyze(@PathVariable long id) {
        topics.analyze(id);
    }

    // ---------- 作业 ----------
    @PostMapping("/assignments")
    Map<String, Object> assign(@RequestBody JsonNode body) {
        return Map.of("id", assignments.save(null, body));
    }

    @GetMapping("/assignments/{id}")
    Map<String, Object> assignment(@PathVariable long id) {
        return assignments.view(id);
    }

    @PutMapping("/assignments/{id}")
    void editAssignment(@PathVariable long id, @RequestBody JsonNode body) {
        assignments.save(id, body);
    }

    @DeleteMapping("/assignments/{id}")
    void removeAssignment(@PathVariable long id) {
        assignments.remove(id);
    }

    @PostMapping("/assignments/{id}/essays")
    Map<String, Object> enter(@PathVariable long id, @RequestBody JsonNode body) {
        return essays.enter(id, body);
    }

    /** 一个学生的构思记录。 */
    @GetMapping("/assignments/{id}/guide/{student}")
    Map<String, Object> guide(@PathVariable long id, @PathVariable long student) {
        return guide.look(id, student);
    }

    // ---------- 素材 ----------
    @GetMapping("/materials")
    Map<String, Object> materials() {
        return materials.view();
    }

    @PostMapping("/materials/texts")
    void addText(@RequestBody JsonNode body) {
        materials.saveText(null, body);
    }

    @PutMapping("/materials/texts/{id}")
    void editText(@PathVariable long id, @RequestBody JsonNode body) {
        materials.saveText(id, body);
    }

    @PostMapping("/materials/books")
    void switchBook(@RequestBody JsonNode body) {
        materials.switchBook(body);
    }

    @PostMapping("/materials/news/fetch")
    Map<String, Object> fetchNews() {
        return Map.of("count", materials.fetchNews());
    }

    @PutMapping("/materials/news/{id}")
    void judgeNews(@PathVariable long id, @RequestBody JsonNode body) {
        materials.judgeNews(id, body);
    }

    @PutMapping("/clazzes/{id}/book")
    void setBook(@PathVariable long id, @RequestBody JsonNode body) {
        materials.setBook(id, body);
    }

    // ---------- 评阅 ----------
    @GetMapping("/versions/{id}")
    Map<String, Object> version(@PathVariable long id) {
        return reviews.view(id);
    }

    @PostMapping("/versions/{id}/reply")
    Map<String, Object> reply(@PathVariable long id, @RequestBody JsonNode body) {
        questions.reply(id, body);
        return reviews.view(id);
    }

    @PostMapping("/versions/{id}/share")
    Map<String, Object> invite(@PathVariable long id, @RequestBody JsonNode body) {
        shows.invite(id, body);
        return reviews.view(id);
    }

    @DeleteMapping("/versions/{id}/share")
    Map<String, Object> withdraw(@PathVariable long id) {
        shows.withdraw(id);
        return reviews.view(id);
    }

    @PostMapping("/versions/{id}/{action}")
    Map<String, Object> act(@PathVariable long id, @PathVariable String action, @RequestBody JsonNode body) {
        reviews.act(id, action, body);
        return reviews.view(id);
    }

    // ---------- 记录 ----------
    @GetMapping("/logs")
    List<AuditLog> logs() {
        return assignments.logs();
    }

    @GetMapping("/regression")
    ResponseEntity<JsonNode> regression() {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"regression.json\"").body(assignments.regression());
    }
}

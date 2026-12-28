package com.yuezheng.controller;

import com.yuezheng.service.EssayService;
import com.yuezheng.service.GuideService;
import com.yuezheng.service.QuestionService;
import com.yuezheng.service.ShowcaseService;
import com.yuezheng.service.StatsService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/student")
@RequiredArgsConstructor
public class StudentController {
    private final EssayService essays;
    private final GuideService guide;
    private final StatsService stats;
    private final QuestionService questions;
    private final ShowcaseService shows;

    /** 我历次发布过的作文。 */
    @GetMapping("/growth")
    List<Map<String, Object>> growth() {
        return stats.growth();
    }

    @GetMapping("/assignments")
    List<Map<String, Object>> list() {
        return essays.mine();
    }

    @GetMapping("/assignments/{id}")
    Map<String, Object> view(@PathVariable long id) {
        return essays.view(id);
    }

    @PutMapping("/assignments/{id}/writing")
    Map<String, Object> save(@PathVariable long id, @RequestBody JsonNode body) {
        return essays.saveWriting(id, body);
    }

    @PostMapping("/assignments/{id}/check")
    JsonNode check(@PathVariable long id, @RequestBody JsonNode body) {
        return essays.check(id, body);
    }

    @PostMapping("/assignments/{id}/submit")
    Map<String, Object> submit(@PathVariable long id, @RequestBody JsonNode body) {
        essays.submit(id, body);
        return essays.view(id);
    }

    /** 对老师发布的结果有疑问。 */
    @PostMapping("/assignments/{id}/questions")
    Map<String, Object> ask(@PathVariable long id, @RequestBody JsonNode body) {
        questions.ask(id, body);
        return essays.view(id);
    }

    /** 老师想把我的作文分享给全班，同意或不同意。 */
    @PostMapping("/assignments/{id}/share")
    Map<String, Object> share(@PathVariable long id, @RequestBody JsonNode body) {
        shows.decide(id, body);
        return essays.view(id);
    }

    @GetMapping("/showcase")
    List<Map<String, Object>> showcase() {
        return shows.list();
    }

    // ---------- 构思引导 ----------
    @GetMapping("/assignments/{id}/guide")
    Map<String, Object> guide(@PathVariable long id) {
        return guide.mine(id);
    }

    @PostMapping("/assignments/{id}/guide")
    Map<String, Object> say(@PathVariable long id, @RequestBody JsonNode body) {
        guide.say(id, body);
        return guide.mine(id);
    }

    @PostMapping("/assignments/{id}/cards")
    Map<String, Object> addCard(@PathVariable long id, @RequestBody JsonNode body) {
        guide.addCard(id, body);
        return guide.mine(id);
    }

    @DeleteMapping("/assignments/{id}/cards/{card}")
    Map<String, Object> dropCard(@PathVariable long id, @PathVariable long card) {
        guide.dropCard(id, card);
        return guide.mine(id);
    }
}

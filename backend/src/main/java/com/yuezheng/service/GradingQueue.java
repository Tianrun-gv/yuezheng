package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.ApiException;
import com.yuezheng.common.Json;
import com.yuezheng.entity.*;
import com.yuezheng.mapper.*;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 评分队列。显卡一次只够评一篇，所以只有一个工作线程；排队状态在数据库里，重启后接着评。
 * 每一步都存成 agent_run 和 agent_step，页面看进度、以后做评测都用它。
 */
@Service
@RequiredArgsConstructor
public class GradingQueue {
    private static final Logger log = LoggerFactory.getLogger(GradingQueue.class);
    private final EssayVersionMapper versions;
    private final EssayMapper essays;
    private final AssignmentMapper assignments;
    private final TopicMapper topics;
    private final UserMapper users;
    private final AgentRunMapper runs;
    private final AgentStepMapper steps;
    private final TopicService topicService;
    private final DraftStore draftStore;
    private final RecheckService rechecks;
    private final AiClient ai;
    private final Audit audit;
    private final TransactionTemplate tx;
    private final Semaphore work = new Semaphore(0);
    private volatile boolean closing;
    private Thread worker;

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        versions.requeue();
        runs.update(null, Wrappers.<AgentRun>lambdaUpdate().set(AgentRun::getStatus, "failed").eq(AgentRun::getStatus, "running"));
        worker = new Thread(this::loop, "grading");
        worker.setDaemon(true);
        worker.start();
    }

    @PreDestroy
    void stop() throws InterruptedException {
        closing = true;
        if (worker != null) {
            worker.interrupt();
            worker.join(3000);
        }
    }

    public void wake() {
        work.release();
    }

    private void loop() {
        while (!closing) {
            try {
                Long id = versions.nextQueued();
                if (id != null) {
                    if (versions.claim(id) == 1) grade(id);
                    continue;
                }
                if (work.tryAcquire(5, TimeUnit.SECONDS)) work.drainPermits();
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                if (closing) return;
                log.error("评分队列出错", e);
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException x) {
                    return;
                }
            }
        }
    }

    private void grade(long id) {
        EssayVersion v = versions.selectById(id);
        Essay e = essays.selectById(v.getEssayId());
        Assignment a = assignments.selectById(e.getAssignmentId());
        Topic t = topics.selectById(a.getTopicId());
        Audit.About about = new Audit.About(a.getClazzId(), id, t.getId(), users.selectById(e.getStudentId()).getName() + "，《" + t.getName() + "》第 " + v.getN() + " 版");
        Run main = new Run(id, "grade"), second = new Run(id, "review");
        JsonNode[] got = new JsonNode[2];
        rechecks.run(v);
        try {
            TopicService.Card card = topicService.cardFor(t);
            Map<String, Object> body = new HashMap<>();
            body.put("topic", topicService.pack(t));
            body.put("essay", Map.of("title", v.getTitle(), "text", v.getContent()));
            body.put("card", card == null ? null : card.content());
            body.put("note", v.getFeedback() == null ? "" : v.getFeedback());
            body.put("seed", v.getTries());
            body.put("past", past(t.getId(), a.getTeacherId(), id));
            main.open();
            ai.grade(body, x -> {
                switch (x.path("type").asString()) {
                    case "step" -> main.step(x.path("name").asString(), x.path("detail").asString(), x.path("seconds"));
                    case "draft" -> {
                        got[0] = x;
                        main.close("done", null, x.path("draft"));
                    }
                    case "review_start" -> second.open();
                    case "review_step" -> second.step(x.path("action").isString() ? x.path("action").asString() : x.path("kind").asString(), Json.write(x), x.path("at"));
                    case "review" -> {
                        got[1] = x.path("review");
                        second.close(got[1].path("ok").asBoolean() ? "done" : "failed", got[1].path("verdict").asString(), got[1]);
                    }
                    default -> {
                    }
                }
            });
            finish(id, got[0], got[1], card != null && card.stale(), about);
        } catch (RuntimeException x) {
            if (closing) return;  // 正在关闭，下次启动会重新排队
            main.fail();
            second.fail();
            if (got[0] != null) {  // 评分已经有了，只是复核没成功，草稿照用
                finish(id, got[0], null, false, about);
                return;
            }
            boolean refused = x instanceof ApiException p && p.status == 409;
            if (!(x instanceof ApiException)) log.error("评第 {} 篇时出错", id, x);
            tx.executeWithoutResult(s -> {
                EssayVersion now = versions.lock(id);
                now.setStatus(refused ? "waiting" : "error");
                now.setMessage(x instanceof ApiException ? Audit.cut(x.getMessage(), 500) : "评分时出错了，可以重试");
                versions.updateById(now);
            });
        }
    }

    /** 老师以前在这道题上怎么定切题，交给复核 agent 参考。内容 5 分以下算老师认为偏题。 */
    private List<Map<String, String>> past(long topic, long teacher, long except) {
        List<Map<String, String>> out = new ArrayList<>();
        for (EssayVersionMapper.PastCall p : versions.pastCalls(topic, teacher, except)) {
            String subject = Json.read(p.content()).path("fit").path("subject").asString();
            if (!subject.isEmpty()) out.add(0, Map.of("subject", subject, "verdict", p.score() <= 5 ? "偏题" : "不偏题"));
        }
        return out;
    }

    private void finish(long id, JsonNode event, JsonNode look, boolean staleCard, Audit.About about) {
        ObjectNode draft = (ObjectNode) event.path("draft");
        if (staleCard) ((ArrayNode) draft.withArray("flags")).addObject().put("code", "card_stale")
                .put("text", "题目改过，但审题卡还是改题前写的，切题判断可能不准。请到题目里更新审题卡");
        tx.executeWithoutResult(s -> {
            EssayVersion v = versions.lock(id);
            draftStore.put(v, draft, look, event.path("recorded_at").isString() ? event.path("recorded_at").asString() : null);
            List<String> scores = new ArrayList<>(), words = new ArrayList<>();
            draft.path("items").properties().forEach(x -> scores.add(x.getKey() + " " + x.getValue().path("score").asInt()));
            draft.path("flags").forEach(f -> words.add(f.path("text").asString()));
            audit.ai("AI 评分草稿", about, String.join("，", scores) + (words.isEmpty() ? "" : "。" + String.join("；", words)));
        });
    }

    /** 一次运行。每一步马上存库，页面能看到进度。 */
    private class Run {
        private final AgentRun row = new AgentRun();
        private int n;

        Run(long version, String kind) {
            row.setVersionId(version);
            row.setKind(kind);
        }

        void open() {
            row.setStatus("running");
            row.setCalls(0);
            row.setSeconds(BigDecimal.ZERO);
            row.setStartedAt(LocalDateTime.now());
            runs.insert(row);
        }

        void step(String name, String detail, JsonNode seconds) {
            AgentStep s = new AgentStep();
            s.setRunId(row.getId());
            s.setN(++n);
            s.setName(Audit.cut(name, 60));
            s.setDetail(detail);
            s.setSeconds(BigDecimal.valueOf(seconds.asDouble(0)).setScale(1, RoundingMode.HALF_UP));
            steps.insert(s);
        }

        void close(String status, String verdict, JsonNode from) {
            row.setStatus(status);
            row.setVerdict(verdict);
            row.setResult(verdict == null ? null : from.path("reason").asString());
            row.setCalls(from.path("calls").asInt(0));
            row.setSeconds(BigDecimal.valueOf(from.path("seconds").asDouble(0)).setScale(1, RoundingMode.HALF_UP));
            row.setModel(from.path("model").isString() ? from.path("model").asString() : null);
            row.setFinishedAt(LocalDateTime.now());
            runs.updateById(row);
        }

        void fail() {
            if (!"running".equals(row.getStatus())) return;
            row.setStatus("failed");
            row.setFinishedAt(LocalDateTime.now());
            runs.updateById(row);
        }
    }
}

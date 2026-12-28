package com.yuezheng.controller;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.Input;
import com.yuezheng.entity.AuditLog;
import com.yuezheng.mapper.AuditLogMapper;
import com.yuezheng.service.AccountService;
import com.yuezheng.service.SignupService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/** 管理员只管账号和班级，看不到作文和分数。 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {
    private final AccountService accounts;
    private final SignupService signups;
    private final AuditLogMapper logs;

    @GetMapping("/overview")
    Map<String, Object> overview() {
        return accounts.overview();
    }

    @GetMapping("/signups")
    List<Map<String, Object>> signups() {
        return signups.pending();
    }

    @PostMapping("/signups/{id}/approve")
    void approve(@PathVariable long id, @RequestBody JsonNode body) {
        signups.approve(id, Input.id(body, "clazz_id", "班级"));
    }

    @PostMapping("/signups/{id}/reject")
    void reject(@PathVariable long id, @RequestBody JsonNode body) {
        signups.reject(id, body);
    }

    @PostMapping("/clazzes")
    Map<String, Object> addClazz(@RequestBody JsonNode body) {
        return Map.of("id", accounts.saveClazz(null, body));
    }

    @PutMapping("/clazzes/{id}")
    void editClazz(@PathVariable long id, @RequestBody JsonNode body) {
        accounts.saveClazz(id, body);
    }

    @DeleteMapping("/clazzes/{id}")
    void removeClazz(@PathVariable long id) {
        accounts.removeClazz(id);
    }

    @DeleteMapping("/clazzes/{id}/members/{user}")
    void leave(@PathVariable long id, @PathVariable long user) {
        accounts.leave(id, user);
    }

    @PostMapping("/users")
    List<Map<String, Object>> addUsers(@RequestBody JsonNode body) {
        return accounts.add(body);
    }

    @PutMapping("/users/{id}")
    void rename(@PathVariable long id, @RequestBody JsonNode body) {
        accounts.rename(id, body);
    }

    @PostMapping("/users/{id}/password")
    Map<String, Object> reset(@PathVariable long id) {
        return accounts.resetPassword(id);
    }

    @PostMapping("/users/{id}/enabled")
    void enable(@PathVariable long id, @RequestBody JsonNode body) {
        accounts.enable(id, Input.flag(body, "on"));
    }

    @GetMapping("/logs")
    List<AuditLog> logs() {
        return logs.selectList(Wrappers.<AuditLog>lambdaQuery().isNull(AuditLog::getClazzId).isNull(AuditLog::getTopicId).orderByDesc(AuditLog::getId).last("LIMIT 200"));
    }
}

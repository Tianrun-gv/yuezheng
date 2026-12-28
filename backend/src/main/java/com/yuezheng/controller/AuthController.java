package com.yuezheng.controller;

import com.yuezheng.common.ApiException;
import com.yuezheng.common.Input;
import com.yuezheng.config.Me;
import com.yuezheng.entity.User;
import com.yuezheng.mapper.UserMapper;
import com.yuezheng.service.AccountService;
import com.yuezheng.service.SignupService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {
    private static final Map<String, String> ROLES = Map.of("STUDENT", "学生", "TEACHER", "老师", "ADMIN", "管理员");
    private final AccountService accounts;
    private final SignupService signups;
    private final UserMapper users;
    private final SecurityContextRepository contexts;
    @Value("${yz.demo}")
    private boolean demo;

    /** 没登录也能调，页面靠它知道自己是谁、是不是演示。 */
    @GetMapping("/me")
    Map<String, Object> me() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("me", a != null && a.getPrincipal() instanceof Me me ? show(me) : null);
        m.put("demo", demo);
        return m;
    }

    private static Map<String, Object> show(Me me) {
        return Map.of("id", me.id(), "username", me.username(), "name", me.name(), "role", me.role());
    }

    @PostMapping("/login")
    Map<String, Object> login(@RequestBody JsonNode body, HttpServletRequest q, HttpServletResponse r) {
        Me me = accounts.login(Input.text(body, "username", 32, "账号", true), body.path("password").asString(""));
        String role = body.path("role").asString("");  // 登录页选的身份，密码对了才告诉他选错了
        if (!role.isEmpty() && !role.equals(me.role())) throw ApiException.bad("这是" + ROLES.get(me.role()) + "账号，请选“" + ROLES.get(me.role()) + "”再登录");
        return enter(me, q, r);
    }

    /** 自己注册，等管理员审核。 */
    @PostMapping("/signup")
    void signup(@RequestBody JsonNode body) {
        signups.apply(body);
    }

    /** 演示模式里可以选的身份。 */
    @GetMapping("/demo")
    List<Map<String, Object>> demoUsers() {
        if (!demo) return List.of();
        return users.selectList(Wrappers.<User>lambdaQuery().likeRight(User::getUsername, "demo-").eq(User::getEnabled, true).orderByAsc(User::getId))
                .stream().map(u -> show(AccountService.me(u))).toList();
    }

    @PostMapping("/demo-login")
    Map<String, Object> demoLogin(@RequestBody JsonNode body, HttpServletRequest q, HttpServletResponse r) {
        String name = Input.text(body, "username", 32, "身份", true);
        User u = demo && name.startsWith("demo-") ? accounts.byName(name) : null;
        if (u == null || !u.getEnabled()) throw ApiException.missing("这个演示身份");
        return enter(AccountService.me(u), q, r);
    }

    @PostMapping("/logout")
    void logout(HttpServletRequest q) {
        if (q.getSession(false) != null) q.getSession(false).invalidate();
        SecurityContextHolder.clearContext();
    }

    @PostMapping("/password")
    Map<String, Object> password(@RequestBody JsonNode body, HttpServletRequest q, HttpServletResponse r) {
        if (demo && Me.now().username().startsWith("demo-")) throw ApiException.bad("演示账号不能改密码");
        return enter(accounts.changePassword(body.path("old").asString(""), body.path("now").asString("")), q, r);
    }

    private Map<String, Object> enter(Me me, HttpServletRequest q, HttpServletResponse r) {
        if (q.getSession(false) != null) q.changeSessionId();  // 登录前后换一个会话编号，防止被人预先设好
        SecurityContext c = SecurityContextHolder.createEmptyContext();
        c.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(me, null, List.of(new SimpleGrantedAuthority("ROLE_" + me.role()))));
        SecurityContextHolder.setContext(c);
        contexts.saveContext(c, q, r);
        return show(me);
    }
}

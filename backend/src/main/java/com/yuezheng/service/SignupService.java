package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.ApiException;
import com.yuezheng.common.Input;
import com.yuezheng.entity.Signup;
import com.yuezheng.entity.User;
import com.yuezheng.mapper.SignupMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 自己注册，管理员审核。通过之前不是正式账号，什么都看不到。 */
@Service
@RequiredArgsConstructor
public class SignupService {
    private static final int MAX = 500;  // 不用登录就能提交，等着审核的太多时先不收
    private final SignupMapper signups;
    private final AccountService accounts;
    private final PasswordEncoder encoder;
    private final Audit audit;

    @Transactional
    public void apply(JsonNode body) {
        String role = Input.pick(AccountService.ROLES, body, "role", "身份");
        String username = Input.text(body, "username", 32, "账号", true), name = Input.text(body, "name", 20, "代号", true);
        String clazz = Input.text(body, "clazz", 40, "班级", true), password = body.path("password").asString("");
        if (!username.matches("[A-Za-z0-9_-]{3,32}")) throw ApiException.bad("账号要用 3 到 32 位字母、数字、- 或 _");
        if (username.toLowerCase(Locale.ROOT).startsWith("demo-")) throw ApiException.bad("demo- 开头的账号留给演示用，请换一个");  // 演示身份登录不用密码
        AccountService.check(password);
        if (accounts.byName(username) != null) throw taken();
        Signup s = signups.selectOne(Wrappers.<Signup>lambdaQuery().eq(Signup::getUsername, username));
        if (s != null && s.getStatus().equals("PENDING")) throw ApiException.conflict("这个账号已经有人申请了，正在等管理员审核");
        if (signups.selectCount(Wrappers.<Signup>lambdaQuery().eq(Signup::getStatus, "PENDING")) >= MAX) throw new ApiException(429, "等着审核的申请太多了，请先联系管理员");
        // 没通过的可以改了再交，但要用原来的密码，免得别人顶掉他的申请
        if (s != null && !encoder.matches(password, s.getPasswordHash())) throw ApiException.conflict("这个账号申请过，没有通过。要再申请，请用原来的密码，或者换一个账号");
        boolean again = s != null;
        if (!again) s = new Signup();
        s.setUsername(username);
        s.setPasswordHash(encoder.encode(password));
        s.setRole(role);
        s.setName(name);
        s.setClazzText(clazz);
        s.setStatus("PENDING");
        s.setReason("");
        s.setCreatedAt(LocalDateTime.now());
        try {
            if (again) signups.updateById(s);
            else signups.insert(s);
        } catch (DuplicateKeyException e) {
            throw taken();
        }
    }

    private static ApiException taken() {
        return ApiException.conflict("这个账号已经有人用了，请换一个");
    }

    public List<Map<String, Object>> pending() {
        return signups.selectList(Wrappers.<Signup>lambdaQuery().eq(Signup::getStatus, "PENDING").orderByAsc(Signup::getId)).stream().map(s -> Map.<String, Object>of(
                "id", s.getId(), "username", s.getUsername(), "name", s.getName(), "role", s.getRole(), "clazz", s.getClazzText(), "created_at", s.getCreatedAt())).toList();
    }

    @Transactional
    public void approve(long id, long clazz) {
        Signup s = waiting(id);
        String to = accounts.clazz(clazz).getName();
        if (signups.deleteById(id) == 0) throw ApiException.missing("这条申请");  // 两个人同时点，只有一个能成
        if (accounts.byName(s.getUsername()) != null) throw ApiException.conflict("“" + s.getUsername() + "”这个账号已经有了，请让申请人换一个");
        User u = accounts.insert(s.getUsername(), s.getName(), s.getRole(), s.getPasswordHash());
        accounts.join(clazz, u.getId());
        audit.me("通过注册", Audit.About.of(s.getName()), say(s) + "，加入" + to);
    }

    @Transactional
    public void reject(long id, JsonNode body) {
        Signup s = waiting(id);
        s.setReason(Input.text(body, "reason", 100, "原因", true));
        s.setStatus("REJECTED");
        signups.updateById(s);
        audit.me("没通过注册", Audit.About.of(s.getName()), say(s) + "，原因：" + s.getReason());
    }

    private static String say(Signup s) {
        return (s.getRole().equals("TEACHER") ? "老师 " : "学生 ") + s.getUsername();
    }

    private Signup waiting(long id) {
        Signup s = signups.selectOne(Wrappers.<Signup>lambdaQuery().eq(Signup::getId, id).last("FOR UPDATE"));
        if (s == null || !s.getStatus().equals("PENDING")) throw ApiException.missing("这条申请");
        return s;
    }
}

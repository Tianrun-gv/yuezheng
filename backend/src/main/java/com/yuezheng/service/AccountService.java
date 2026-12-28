package com.yuezheng.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yuezheng.common.ApiException;
import com.yuezheng.common.Input;
import com.yuezheng.config.Me;
import com.yuezheng.entity.Assignment;
import com.yuezheng.entity.Clazz;
import com.yuezheng.entity.ClazzMember;
import com.yuezheng.entity.Signup;
import com.yuezheng.entity.User;
import com.yuezheng.mapper.AssignmentMapper;
import com.yuezheng.mapper.ClazzMapper;
import com.yuezheng.mapper.ClazzMemberMapper;
import com.yuezheng.mapper.ClazzProgressMapper;
import com.yuezheng.mapper.SignupMapper;
import com.yuezheng.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 账号、班级和名单。密码只存哈希，初始密码只在建好时显示一次。 */
@Service
@RequiredArgsConstructor
public class AccountService {
    private static final int TRIES = 5;
    private static final Duration WAIT = Duration.ofMinutes(5);
    static final List<String> ROLES = List.of("TEACHER", "STUDENT");
    private static final String LETTERS = "abcdefghjkmnpqrstuvwxyz23456789";  // 去掉容易看错的 i l o 0 1
    private final UserMapper users;
    private final ClazzMapper clazzes;
    private final ClazzMemberMapper members;
    private final SignupMapper signups;
    private final AssignmentMapper assignments;
    private final ClazzProgressMapper progress;
    private final PasswordEncoder encoder;
    private final Audit audit;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Fail> fails = new ConcurrentHashMap<>();
    private volatile String decoy;

    private record Fail(int count, Instant last) {
    }

    public static Me me(User u) {
        return new Me(u.getId(), u.getUsername(), u.getName(), u.getRole(), u.getLoginVersion());
    }

    public Me login(String username, String password) {
        String key = username.toLowerCase(Locale.ROOT);
        Fail f = fails.get(key);
        if (f != null && f.last.plus(WAIT).isBefore(Instant.now())) {
            fails.remove(key);
            f = null;
        }
        if (f != null && f.count >= TRIES) throw new ApiException(429, "输错太多次了，请 5 分钟后再试");
        User u = byName(username);
        if (decoy == null) decoy = encoder.encode("decoy");
        // 账号不存在也比一次，免得从快慢看出有没有这个账号
        Signup s = u != null ? null : signups.selectOne(Wrappers.<Signup>lambdaQuery().eq(Signup::getUsername, username));
        boolean match = encoder.matches(password, u != null ? u.getPasswordHash() : s != null ? s.getPasswordHash() : decoy);
        if (match && s != null) {  // 密码对了才告诉他审核到哪一步
            fails.remove(key);
            throw new ApiException(403, s.getStatus().equals("PENDING") ? "申请已经收到，管理员通过后就能登录" : "申请没有通过：" + s.getReason() + "。可以改好再申请一次");
        }
        if (!match || u == null || !u.getEnabled()) {
            if (fails.size() > 10000) fails.clear();
            fails.merge(key, new Fail(1, Instant.now()), (a, b) -> new Fail(a.count + 1, b.last));
            throw new ApiException(401, "账号或密码不对");
        }
        fails.remove(key);
        return me(u);
    }

    public User byName(String username) {
        return users.selectOne(Wrappers.<User>lambdaQuery().eq(User::getUsername, username));
    }

    @Transactional
    public Me changePassword(String old, String now) {
        User u = users.selectById(Me.now().id());
        if (!encoder.matches(old, u.getPasswordHash())) throw ApiException.bad("原来的密码不对");
        check(now);
        setPassword(u, now);
        audit.me("修改密码", Audit.About.of(u.getName()), "");
        return me(u);
    }

    static void check(String p) {
        if (p.length() < 8 || p.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) throw ApiException.bad("密码要 8 到 72 位");
    }

    private void setPassword(User u, String password) {
        u.setPasswordHash(encoder.encode(password));
        u.setLoginVersion(u.getLoginVersion() + 1);
        users.updateById(u);
    }

    /** 班级、名单和全部账号，给管理员页面用。 */
    public Map<String, Object> overview() {
        Map<Long, List<Long>> in = new HashMap<>();
        members.selectList(null).forEach(m -> in.computeIfAbsent(m.getUserId(), k -> new ArrayList<>()).add(m.getClazzId()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clazzes", clazzes.selectList(Wrappers.<Clazz>lambdaQuery().orderByAsc(Clazz::getId)).stream().map(c -> Map.of("id", c.getId(), "name", c.getName())).toList());
        out.put("users", users.selectList(Wrappers.<User>lambdaQuery().orderByAsc(User::getId)).stream().map(u -> Map.of("id", u.getId(), "username", u.getUsername(),
                "name", u.getName(), "role", u.getRole(), "enabled", u.getEnabled(), "clazzes", in.getOrDefault(u.getId(), List.of()))).toList());
        return out;
    }

    @Transactional
    public long saveClazz(Long id, JsonNode body) {
        Clazz c = id == null ? new Clazz() : clazz(id);
        c.setName(Input.text(body, "name", 40, "班级名称", true));
        if (id == null) {
            c.setCreatedAt(LocalDateTime.now());
            clazzes.insert(c);
        } else {
            clazzes.updateById(c);
        }
        audit.me(id == null ? "新建班级" : "修改班级", Audit.About.of(c.getName()), "");
        return c.getId();
    }

    /** 只删空班级：还有人、布置过作业的都不删，免得带走作文和成绩。 */
    @Transactional
    public void removeClazz(long id) {
        Clazz c = clazz(id);
        if (assignments.exists(Wrappers.<Assignment>lambdaQuery().eq(Assignment::getClazzId, id))) throw ApiException.conflict("这个班布置过作业，不能删除");
        if (members.exists(Wrappers.<ClazzMember>lambdaQuery().eq(ClazzMember::getClazzId, id))) throw ApiException.conflict("班里还有人，先把他们移出去再删");
        progress.deleteById(id);
        clazzes.deleteById(id);
        audit.me("删除班级", Audit.About.of(c.getName()), "");
    }

    @Transactional
    public void rename(long id, JsonNode body) {
        User u = other(id);
        String name = Input.text(body, "name", 20, "代号", true).replace("\n", " "), old = u.getName();
        if (name.equals(old)) return;
        u.setName(name);
        users.updateById(u);
        audit.me("修改代号", Audit.About.of(name), "原来叫 " + old);
    }

    /** 批量加人。每行“账号，代号”，有一行不对就整批不加。已有的账号只加进班级。 */
    @Transactional
    public List<Map<String, Object>> add(JsonNode body) {
        String role = Input.pick(ROLES, body, "role", "角色");
        Clazz c = clazz(Input.id(body, "clazz_id", "班级"));
        List<String> rows = Input.text(body, "rows", 10000, "名单", true).lines().map(String::strip).filter(s -> !s.isEmpty()).toList();
        if (rows.size() > 100) throw ApiException.bad("一次最多 100 人");
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int n = 0;
        for (String row : rows) {
            n++;
            String[] p = row.split("[,，\\t]", -1);
            if (p.length != 2) throw ApiException.bad("第 " + n + " 行要写成“账号，代号”");
            String username = p[0].strip(), name = p[1].strip();
            if (!username.matches("[A-Za-z0-9_-]{3,32}")) throw ApiException.bad("第 " + n + " 行的账号要用 3 到 32 位字母、数字、- 或 _");
            if (name.isEmpty() || name.length() > 20) throw ApiException.bad("第 " + n + " 行的代号要在 1 到 20 字之间");
            if (!seen.add(username.toLowerCase(Locale.ROOT))) throw ApiException.bad("第 " + n + " 行的账号重复了");
            User u = byName(username);
            String password = null;
            if (u == null) {
                password = newPassword();
                u = create(username, name, role, password);
            } else if (!u.getRole().equals(role)) {
                throw ApiException.conflict("第 " + n + " 行的账号已经有了，但角色不一样");
            }
            join(c.getId(), u.getId());
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("username", u.getUsername());
            x.put("name", u.getName());
            x.put("password", password);
            out.add(x);
        }
        audit.me("添加名单", Audit.About.of(c.getName()), (role.equals("TEACHER") ? "老师 " : "学生 ") + out.size() + " 人");
        return out;
    }

    User create(String username, String name, String role, String password) {
        return insert(username, name, role, encoder.encode(password));
    }

    User insert(String username, String name, String role, String hash) {
        User u = new User();
        u.setUsername(username);
        u.setName(name);
        u.setRole(role);
        u.setPasswordHash(hash);
        u.setEnabled(true);
        u.setLoginVersion(0);
        u.setCreatedAt(LocalDateTime.now());
        users.insert(u);
        return u;
    }

    void join(long clazz, long user) {
        if (members.belongs(clazz, user) > 0) return;
        ClazzMember m = new ClazzMember();
        m.setClazzId(clazz);
        m.setUserId(user);
        members.insert(m);
    }

    @Transactional
    public void leave(long clazz, long user) {
        Clazz c = clazz(clazz);
        if (members.delete(Wrappers.<ClazzMember>lambdaQuery().eq(ClazzMember::getClazzId, clazz).eq(ClazzMember::getUserId, user)) == 0) throw ApiException.missing("这个人");
        audit.me("移出班级", Audit.About.of(users.selectById(user).getName()), c.getName());
    }

    @Transactional
    public Map<String, Object> resetPassword(long id) {
        User u = other(id);
        String p = newPassword();
        setPassword(u, p);
        audit.me("重置密码", Audit.About.of(u.getName()), "");
        return Map.of("username", u.getUsername(), "name", u.getName(), "password", p);
    }

    @Transactional
    public void enable(long id, boolean on) {
        User u = other(id);
        u.setEnabled(on);
        u.setLoginVersion(u.getLoginVersion() + 1);
        users.updateById(u);
        audit.me(on ? "启用账号" : "停用账号", Audit.About.of(u.getName()), "");
    }

    private User other(long id) {
        User u = users.selectById(id);
        if (u == null) throw ApiException.missing("这个账号");
        if (u.getId() == Me.now().id()) throw ApiException.bad("不能对自己的账号这样做");
        return u;
    }

    Clazz clazz(long id) {
        Clazz c = clazzes.selectById(id);
        if (c == null) throw ApiException.missing("这个班");
        return c;
    }

    String newPassword() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 10; i++) s.append(LETTERS.charAt(random.nextInt(LETTERS.length())));
        return s.toString();
    }
}

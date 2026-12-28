package com.yuezheng.config;

import com.yuezheng.entity.User;
import com.yuezheng.mapper.UserMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** 哪种角色能进哪一类接口。具体能看哪个班、哪篇作文，在 Access 里判断。 */
@Configuration
public class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityContextRepository contextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain chain(HttpSecurity http, SecurityContextRepository contexts, UserMapper users) throws Exception {
        return http
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/api/login", "/api/signup", "/api/demo", "/api/demo-login", "/api/me").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/teacher/**").hasRole("TEACHER")
                        .requestMatchers("/api/student/**").hasRole("STUDENT")
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())  // 页面和静态文件
                .csrf(c -> c.spa())
                .securityContext(c -> c.securityContextRepository(contexts))
                .headers(h -> h.contentSecurityPolicy(p -> p.policyDirectives(
                        "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'")))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((q, r, x) -> say(r, 401, "请先登录"))
                        .accessDeniedHandler((q, r, x) -> say(r, 403, "没有权限，或者页面打开太久了，请刷新后再试")))
                .addFilterBefore(new StillValid(users), AuthorizationFilter.class)
                .formLogin(f -> f.disable()).httpBasic(b -> b.disable()).logout(l -> l.disable())
                .build();
    }

    private static void say(HttpServletResponse r, int status, String message) throws IOException {
        r.setStatus(status);
        r.setContentType("application/json;charset=UTF-8");
        r.getWriter().write("{\"error\":\"" + message + "\"}");
    }

    /** 账号停用或改过密码以后，旧的登录立刻失效。 */
    static class StillValid extends OncePerRequestFilter {
        private final UserMapper users;

        StillValid(UserMapper users) {
            this.users = users;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest q, HttpServletResponse r, FilterChain chain) throws ServletException, IOException {
            Authentication a = SecurityContextHolder.getContext().getAuthentication();
            if (q.getRequestURI().startsWith("/api/") && a != null && a.getPrincipal() instanceof Me me) {
                User u = users.selectById(me.id());
                if (u == null || !u.getEnabled() || u.getLoginVersion() != me.loginVersion()) {
                    if (q.getSession(false) != null) q.getSession(false).invalidate();
                    SecurityContextHolder.clearContext();
                }
            }
            chain.doFilter(q, r);
        }
    }
}

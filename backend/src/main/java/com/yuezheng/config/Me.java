package com.yuezheng.config;

import com.yuezheng.common.ApiException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.Serializable;

/** 当前登录的人。 */
public record Me(long id, String username, String name, String role, int loginVersion) implements Serializable {
    public static Me now() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a != null && a.getPrincipal() instanceof Me me) return me;
        throw new ApiException(401, "请先登录");
    }
}

package com.yuezheng.common;

import java.util.Map;

/** 请求不合法。message 直接给用户看，data 会一起放进返回的 JSON。 */
public class ApiException extends RuntimeException {
    public final int status;
    public final Map<String, ?> data;

    public ApiException(int status, String message, Map<String, ?> data) {
        super(message);
        this.status = status;
        this.data = data;
    }

    public ApiException(int status, String message) {
        this(status, message, Map.of());
    }

    public static ApiException bad(String message) {
        return new ApiException(400, message);
    }

    /** 没有权限看的东西也说“没有”，不告诉对方它存在。 */
    public static ApiException missing(String what) {
        return new ApiException(404, "没有" + what);
    }

    public static ApiException conflict(String message) {
        return new ApiException(409, message);
    }
}

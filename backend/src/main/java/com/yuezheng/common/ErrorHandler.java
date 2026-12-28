package com.yuezheng.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class ErrorHandler {
    private static final Logger log = LoggerFactory.getLogger(ErrorHandler.class);

    private static ResponseEntity<Map<String, Object>> reply(int status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, Object>> api(ApiException e) {
        Map<String, Object> body = new LinkedHashMap<>(e.data);
        body.put("error", e.getMessage());
        return ResponseEntity.status(e.status).body(body);
    }

    @ExceptionHandler
    ResponseEntity<Map<String, Object>> duplicate(DuplicateKeyException e) {
        return reply(409, "已经有了，不能重复添加");
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Map<String, Object>> unreadable(Exception e) {
        return reply(400, "提交的内容格式不对");
    }

    @ExceptionHandler({NoResourceFoundException.class, HttpRequestMethodNotSupportedException.class, HttpMediaTypeNotSupportedException.class})
    ResponseEntity<Map<String, Object>> nothing(Exception e) {
        return reply(404, "没有这个接口");
    }

    @ExceptionHandler
    void denied(AccessDeniedException e) {
        throw e;  // 交给 Spring Security 处理
    }

    @ExceptionHandler
    ResponseEntity<Map<String, Object>> other(Exception e) {
        log.error("没有处理的错误", e);
        return reply(500, "服务出错了，这次操作没有生效");
    }
}

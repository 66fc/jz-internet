package com.jzteam.ledger.server.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一错误体：{"error": "unauthorized", "message": "..."}
 * 客户端只需要判断 HTTP 状态码 + 读 message，不用猜服务端抛了什么异常。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> handleApi(ApiException e) {
        return build(e.getStatus(), e.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleBadJson(HttpMessageNotReadableException e) {
        return build(HttpStatus.BAD_REQUEST.value(), "请求体不是合法 JSON");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleOther(Exception e) {
        return build(HttpStatus.INTERNAL_SERVER_ERROR.value(),
                "服务端内部错误：" + e.getClass().getSimpleName());
    }

    private ResponseEntity<Map<String, Object>> build(int status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", errorCode(status));
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }

    /** 状态码 → 机器可读的 error 标识，客户端按这个分支，不用解析中文 message */
    private static String errorCode(int status) {
        switch (status) {
            case 400: return "bad_request";
            case 401: return "unauthorized";
            case 404: return "not_found";
            case 409: return "conflict";
            case 429: return "rate_limited";
            default: return "server_error";
        }
    }
}

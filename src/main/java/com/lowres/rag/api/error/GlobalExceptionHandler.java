package com.lowres.rag.api.error;

import com.lowres.rag.api.dto.ApiResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;

import java.util.stream.Collectors;

/**
 * 全局异常处理：统一转为 {code, msg, data}。
 * <p>
 * 关键约定：HTTP 状态码恒为 200，业务失败体现在 code ≠ 0。
 * 这样前端只需判断 code，不会因 4xx/5xx 触发浏览器或代理层错误页（需求 4.8：任一题不出现 5xx）。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBiz(BizException e) {
        log.warn("业务异常 code={} msg={}", e.code(), e.getMessage());
        return ResponseEntity.ok(ApiResponse.fail(e.code(), e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleInvalid(MethodArgumentNotValidException e) {
        String detail = e.getBindingResult().getFieldErrors().stream()
                .map(this::describe)
                .collect(Collectors.joining("；"));
        String msg = detail.isBlank() ? ErrorCode.PARAM_INVALID.defaultMsg() : detail;
        return ResponseEntity.ok(ApiResponse.fail(ErrorCode.PARAM_INVALID.code(), msg));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParam(MissingServletRequestParameterException e) {
        String msg = "缺少参数：" + e.getParameterName();
        return ResponseEntity.ok(ApiResponse.fail(ErrorCode.PARAM_MISSING.code(), msg));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        String msg = "参数类型不正确：" + e.getName();
        return ResponseEntity.ok(ApiResponse.fail(ErrorCode.PARAM_TYPE_MISMATCH.code(), msg));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.ok(ApiResponse.fail(ErrorCode.BODY_UNREADABLE.code(),
                ErrorCode.BODY_UNREADABLE.defaultMsg()));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethod(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.ok(ApiResponse.fail(ErrorCode.METHOD_NOT_ALLOWED.code(),
                "该接口不支持 " + e.getMethod() + " 方法"));
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(NoHandlerFoundException e) {
        return ResponseEntity.ok(ApiResponse.fail(ErrorCode.PATH_NOT_FOUND.code(),
                "接口不存在：" + e.getRequestURL()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleOther(Exception e) {
        log.error("未预期异常", e);
        return ResponseEntity.ok(ApiResponse.fail(ErrorCode.INTERNAL.code(),
                ErrorCode.INTERNAL.defaultMsg()));
    }

    private String describe(FieldError error) {
        String message = error.getDefaultMessage();
        return error.getField() + "：" + (message == null ? "取值不合法" : message);
    }
}
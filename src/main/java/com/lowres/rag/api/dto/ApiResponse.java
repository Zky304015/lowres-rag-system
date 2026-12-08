package com.lowres.rag.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 统一响应体 {code, msg, data}，code=0 成功。
 * 全组所有接口都必须返回本结构；异常由 GlobalExceptionHandler 统一包装，HTTP 恒为 200。
 *
 * @param code 0 成功；1xxx 参数、2xxx 检索、3xxx 生成、4xxx 校验、5xxx 评测、9xxx 系统
 * @param msg  人话描述，前端可直接展示
 * @param data 业务数据，失败时为 null
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ApiResponse<T>(int code, String msg, T data) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", data);
    }

    public static ApiResponse<Void> ok() {
        return new ApiResponse<>(0, "ok", null);
    }

    public static <T> ApiResponse<T> fail(int code, String msg) {
        return new ApiResponse<>(code, msg, null);
    }

    public static <T> ApiResponse<T> fail(int code, String msg, T data) {
        return new ApiResponse<>(code, msg, data);
    }
}
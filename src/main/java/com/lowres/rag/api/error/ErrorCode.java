package com.lowres.rag.api.error;

/**
 * 错误码分段：1xxx 参数、2xxx 检索、3xxx 生成、4xxx 校验、5xxx 评测、9xxx 系统。
 * 新增错误码只追加，不复用旧编号。
 */
public enum ErrorCode {

    // ===== 1xxx 参数 =====
    PARAM_INVALID(1001, "参数不合法"),
    PARAM_MISSING(1002, "缺少必填参数"),
    PARAM_TYPE_MISMATCH(1003, "参数类型不正确"),
    BODY_UNREADABLE(1004, "请求体不是合法 JSON"),
    METHOD_NOT_ALLOWED(1005, "请求方法不支持"),
    PATH_NOT_FOUND(1006, "接口不存在"),

    // ===== 2xxx 检索 =====
    RETRIEVE_FAILED(2001, "检索失败"),
    INDEX_NOT_READY(2002, "索引尚未构建"),
    KB_IMPORT_FAILED(2003, "语料导入失败"),

    // ===== 3xxx 生成 =====
    GENERATE_TIMEOUT(3001, "生成超时"),
    GENERATE_FAILED(3002, "生成失败"),
    GENERATE_PARSE_ERROR(3003, "生成结果解析失败"),

    // ===== 4xxx 校验 =====
    CHECK_FAILED(4001, "断言校验失败"),
    SPAN_OUT_OF_RANGE(4002, "断言定位区间越界"),

    // ===== 5xxx 评测 =====
    EVAL_FAILED(5001, "评测执行失败"),
    EVAL_RUN_NOT_FOUND(5002, "评测任务不存在"),
    EVAL_SET_EMPTY(5003, "评测集为空"),

    // ===== 9xxx 系统 =====
    SERVICE_NOT_READY(9001, "对应模块尚未接入"),
    TIMEOUT_DEGRADED(9002, "调用超时，已返回降级结果"),
    INTERNAL(9999, "服务内部错误");

    private final int code;
    private final String defaultMsg;

    ErrorCode(int code, String defaultMsg) {
        this.code = code;
        this.defaultMsg = defaultMsg;
    }

    public int code() {
        return code;
    }

    public String defaultMsg() {
        return defaultMsg;
    }

    /** 错误码所属分段，便于日志归类 */
    public int segment() {
        return code / 1000 * 1000;
    }
}
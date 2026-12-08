package com.lowres.rag.api.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 断言标签：support / contradict / unsupported / pending
 * 色值规范见需求 5.3：support #2E7D32、contradict #C62828、unsupported #F9A825、pending #757575
 */
public enum ClaimLabel {

    /** 有据：证据能支撑该断言 */
    SUPPORT("support"),
    /** 矛盾：与证据冲突（多为数值、实体错位） */
    CONTRADICT("contradict"),
    /** 无据：证据未覆盖 */
    UNSUPPORTED("unsupported"),
    /** 待校验：校验开关关闭 */
    PENDING("pending");

    private final String value;

    ClaimLabel(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    @JsonCreator
    public static ClaimLabel from(String raw) {
        if (raw == null) {
            return PENDING;
        }
        for (ClaimLabel label : values()) {
            if (label.value.equalsIgnoreCase(raw.trim())) {
                return label;
            }
        }
        return PENDING;
    }
}
package com.lowres.rag.api.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

/**
 * 问答请求：q、lang、system、config
 *
 * @param q      问题文本，必填
 * @param lang   提问语言，默认 zh
 * @param system 系统标识：b0 / b1 / b2 / ours，默认 ours
 * @param config 本次请求的临时配置覆盖（阈值、开关），为空则用服务端配置
 */
public record AskRequest(
        @NotBlank(message = "q 不能为空") String q,
        String lang,
        String system,
        Map<String, Object> config
) {
    public AskRequest {
        if (lang == null || lang.isBlank()) {
            lang = "zh";
        }
        if (system == null || system.isBlank()) {
            system = "ours";
        }
        if (config == null) {
            config = Map.of();
        }
    }
}
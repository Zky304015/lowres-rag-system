package com.lowres.rag.api.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 校验请求：answer、evidence
 *
 * @param answer   待校验答案
 * @param evidence 答案引用的证据段
 */
public record CheckRequest(
        @NotBlank(message = "answer 不能为空") String answer,
        List<EvidenceItem> evidence
) {
    public CheckRequest {
        if (evidence == null) {
            evidence = List.of();
        }
    }
}
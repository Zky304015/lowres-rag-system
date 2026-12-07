package com.lowres.rag.api.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 重排请求：q、candidates
 *
 * @param q          问题文本，必填
 * @param candidates 待重排候选，通常为召回 top-20
 */
public record RerankRequest(
        @NotBlank(message = "q 不能为空") String q,
        List<CandidateItem> candidates
) {
    public RerankRequest {
        if (candidates == null) {
            candidates = List.of();
        }
    }
}
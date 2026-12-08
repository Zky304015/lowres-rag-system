package com.lowres.rag.api.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 召回请求：q、k
 *
 * @param q 问题文本，必填
 * @param k 返回候选条数，默认 20，上限 100
 */
public record RetrieveRequest(
        @NotBlank(message = "q 不能为空") String q,
        Integer k
) {
    public RetrieveRequest {
        if (k == null || k <= 0) {
            k = 20;
        }
        if (k > 100) {
            k = 100;
        }
    }
}
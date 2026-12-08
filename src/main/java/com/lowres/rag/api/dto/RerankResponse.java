package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 重排响应：kept、scores、threshold
 *
 * @param kept      保留的证据段，1—5 条，按重排概率降序
 * @param scores    与 kept 一一对应的重排概率
 * @param threshold 本次使用的保留阈值
 * @param degraded  是否降级（超时返回原序并置 true）
 */
public record RerankResponse(
        List<CandidateItem> kept,
        List<Double> scores,
        double threshold,
        boolean degraded
) {
}
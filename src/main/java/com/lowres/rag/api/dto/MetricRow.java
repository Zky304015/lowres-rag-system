package com.lowres.rag.api.dto;

/**
 * 指标行：system、metric、value
 * 前端评测看板与柱状图直接消费本结构，一次导出含四系统 × 七指标。
 *
 * @param system 系统标识 b0 / b1 / b2 / ours
 * @param metric 指标名 em / f1 / hallucinationRate / recallAt5 / ndcgAt5 / falseRejectRate / p95LatencyMs
 * @param value  指标值
 */
public record MetricRow(String system, String metric, double value) {
}
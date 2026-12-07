package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 评测状态响应：runId、status、progress、metrics
 *
 * @param runId    任务号
 * @param status   running / done / failed
 * @param progress 当前进度
 * @param metrics  四系统 × 七指标，status=done 时有值
 * @param error    失败原因，status=failed 时有值
 */
public record EvalStatusResponse(
        String runId,
        String status,
        EvalProgress progress,
        List<MetricRow> metrics,
        String error
) {
}
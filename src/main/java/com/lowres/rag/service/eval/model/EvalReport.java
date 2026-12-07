package com.lowres.rag.service.eval.model;

import com.lowres.rag.api.dto.MetricRow;
import com.lowres.rag.service.eval.MetricsCalculator;

import java.util.List;
import java.util.Map;

/**
 * 一次评测的完整结果，导出与看板都从这里取数。
 *
 * @param runId     任务号
 * @param setId     评测集标识
 * @param rows      四系统 × 七指标的扁平行，前端表格与柱状图直接消费
 * @param metrics   按系统聚合的指标，供报告引用
 * @param records   逐题明细，供错例复盘
 * @param startedAt 开始时间戳（毫秒）
 * @param finishedAt 结束时间戳（毫秒）
 */
public record EvalReport(
        String runId,
        String setId,
        List<MetricRow> rows,
        Map<String, MetricsCalculator.Metrics> metrics,
        List<RunRecord> records,
        long startedAt,
        long finishedAt
) {
    public long elapsedMs() {
        return finishedAt - startedAt;
    }
}
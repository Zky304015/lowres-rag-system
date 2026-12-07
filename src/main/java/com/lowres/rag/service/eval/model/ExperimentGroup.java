package com.lowres.rag.service.eval.model;

import com.lowres.rag.api.dto.MetricRow;
import com.lowres.rag.service.eval.MetricsCalculator;

import java.util.List;
import java.util.Map;

/**
 * 一组实验的结果（E1 主对比 / E2 消融 / E3 噪声 / E4 跨语言）。
 *
 * @param id      组号 E1—E4
 * @param name    组名
 * @param note    这一组在验证什么，导出时写进表头
 * @param rows    变体 × 七指标的扁平行
 * @param metrics 按变体聚合的指标
 * @param records 逐题明细
 */
public record ExperimentGroup(
        String id,
        String name,
        String note,
        List<MetricRow> rows,
        Map<String, MetricsCalculator.Metrics> metrics,
        List<RunRecord> records
) {
}
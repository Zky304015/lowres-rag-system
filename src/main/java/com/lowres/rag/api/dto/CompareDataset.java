package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 四系统对比数据集：前端对比页一次取全，左侧表格右侧逐题。
 * 与前端 CompareDataset 逐字一致。
 *
 * @param setId         评测集标识
 * @param questionCount 题数
 * @param metrics       四系统 × 七指标的扁平行，metric 为展示名（EM / F1 / 幻觉率 …）
 * @param questions     逐题明细，覆盖所有系统
 */
public record CompareDataset(
        String setId,
        int questionCount,
        List<MetricRow> metrics,
        List<QuestionDetail> questions
) {
    public CompareDataset {
        if (metrics == null) {
            metrics = List.of();
        }
        if (questions == null) {
            questions = List.of();
        }
    }
}
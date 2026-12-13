package com.lowres.rag.service.eval.model;

import java.util.List;

/**
 * 一次四组实验的完整结果，对应任务清单里"一次导出含四系统 × 七指标 × 四组实验"。
 *
 * @param runId    任务号
 * @param setId    评测集标识
 * @param groups   E1—E4
 * @param startedAt 开始时间戳
 * @param finishedAt 结束时间戳
 */
public record ExperimentReport(
        String runId,
        String setId,
        List<ExperimentGroup> groups,
        long startedAt,
        long finishedAt
) {
    public long elapsedMs() {
        return finishedAt - startedAt;
    }

    public int totalRecords() {
        return groups.stream().mapToInt(g -> g.records().size()).sum();
    }
}
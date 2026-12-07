package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 评测进度视图：与前端 EvalProgress{runId,setId,progress,metrics} 一致。
 * <p>
 * 冗余保留 status / stage / done / total / error 供排查，前端不用也不影响。
 * 前端用法：进度条宽度取 progress（0—100），轮询结束条件是 status 不为 running。
 *
 * @param runId    任务号
 * @param setId    评测集标识
 * @param progress 完成百分比 0—100
 * @param metrics  截至当前的指标行，metric 为展示名
 * @param status   running / done / failed
 * @param stage    当前阶段
 * @param done     已完成题次
 * @param total    总题次
 * @param error    失败原因，正常为空串
 */
public record EvalProgressView(
        String runId,
        String setId,
        int progress,
        List<MetricRow> metrics,
        String status,
        String stage,
        int done,
        int total,
        String error
) {
    public EvalProgressView {
        if (metrics == null) {
            metrics = List.of();
        }
        if (error == null) {
            error = "";
        }
    }
}
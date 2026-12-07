package com.lowres.rag.api.dto;

/**
 * 评测启动响应：runId、progress
 *
 * @param runId    任务号，用于轮询 GET /api/eval/{runId}
 * @param progress 初始进度
 */
public record EvalStartResponse(String runId, EvalProgress progress) {
}
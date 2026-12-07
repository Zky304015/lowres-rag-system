package com.lowres.rag.api.dto;

/**
 * 重建索引响应：status、segmentCount、durationMs
 * <p>
 * 字段名与前端 ReindexResult{status,segmentCount,durationMs} 逐字一致。
 *
 * @param status       ok / running / failed
 * @param segmentCount 重建后段数
 * @param durationMs   耗时毫秒
 */
public record KbReindexResponse(String status, int segmentCount, long durationMs) {
}
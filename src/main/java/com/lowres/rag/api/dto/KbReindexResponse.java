package com.lowres.rag.api.dto;

/**
 * 重建索引响应：status、segments、elapsedMs
 *
 * @param status    ok / running / failed
 * @param segments  重建后段数
 * @param elapsedMs 耗时毫秒
 */
public record KbReindexResponse(String status, int segments, long elapsedMs) {
}
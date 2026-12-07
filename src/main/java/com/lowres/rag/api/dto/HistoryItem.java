package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 单次问答的历史记录，前端 HistoryView 逐条回看用。
 * 字段与前端 HistoryItem 逐字一致。
 *
 * @param id        记录号
 * @param q         问句
 * @param lang      提问语言
 * @param system    系统标识 B0 / B1 / B2 / ours
 * @param answer    答案正文
 * @param confidence 置信度
 * @param abstained 是否弃权
 * @param ts        时间戳，ISO-8601 带时区
 * @param latencyMs 端到端耗时
 * @param evidence  证据列表
 * @param claims    断言列表
 */
public record HistoryItem(
        String id,
        String q,
        String lang,
        String system,
        String answer,
        double confidence,
        boolean abstained,
        String ts,
        long latencyMs,
        List<EvidenceItem> evidence,
        List<ClaimItem> claims
) {
    public HistoryItem {
        if (evidence == null) {
            evidence = List.of();
        }
        if (claims == null) {
            claims = List.of();
        }
    }
}
package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 对比页的逐题明细：某一道题在某个系统下的完整输出。
 * 与前端 QuestionDetail 逐字一致，前端按 (qid, system) 取两侧做对照。
 *
 * @param qid       题号
 * @param question  问句
 * @param system    系统标识 B0 / B1 / B2 / ours
 * @param answer    该系统的答案
 * @param evidence  证据列表
 * @param claims    断言列表
 * @param metrics   该题该系统的单题指标（EM、F1）
 * @param abstained 是否弃权
 * @param latencyMs 单题耗时
 */
public record QuestionDetail(
        String qid,
        String question,
        String system,
        String answer,
        List<EvidenceItem> evidence,
        List<ClaimItem> claims,
        List<MetricRow> metrics,
        boolean abstained,
        long latencyMs
) {
    public QuestionDetail {
        if (evidence == null) {
            evidence = List.of();
        }
        if (claims == null) {
            claims = List.of();
        }
        if (metrics == null) {
            metrics = List.of();
        }
    }
}
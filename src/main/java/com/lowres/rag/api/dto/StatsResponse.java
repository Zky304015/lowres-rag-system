package com.lowres.rag.api.dto;

/**
 * 运行态统计：看板口径。
 * <p>
 * 前四个字段名与前端 StatsItem{segmentCount,questionCount,avgLatencyMs,abstainRate} 逐字一致，
 * 其余为补充信息，前端不用也不影响。
 *
 * @param segmentCount        知识库段落数
 * @param documents           文档数
 * @param questionCount       评测集题数
 * @param avgLatencyMs        平均端到端延迟
 * @param abstainRate         弃权率 0—1
 * @param recent24hQuestions  近 24 小时问答次数
 * @param lastIndexTime       最近一次建索引时间（ISO-8601），未建为空串
 * @param mockMode            当前是否运行在 mock 模式
 */
public record StatsResponse(
        int segmentCount,
        int documents,
        int questionCount,
        long avgLatencyMs,
        double abstainRate,
        int recent24hQuestions,
        String lastIndexTime,
        boolean mockMode
) {
}
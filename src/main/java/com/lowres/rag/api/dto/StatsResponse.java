package com.lowres.rag.api.dto;

/**
 * 运行状态：段落数、题数、延迟、弃权率
 *
 * @param segments             知识库段数
 * @param documents            文档数
 * @param questions            评测集题数
 * @param avgLatencyMs         平均单题延迟
 * @param abstainRate          弃权率 0—1
 * @param recent24hQuestions   近 24 小时答题数
 * @param lastIndexTime        最近一次索引重建时间（ISO-8601），未建索引为空串
 * @param mockMode             是否处于 mock 模式
 */
public record StatsResponse(
        int segments,
        int documents,
        int questions,
        long avgLatencyMs,
        double abstainRate,
        int recent24hQuestions,
        String lastIndexTime,
        boolean mockMode
) {
}
package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 问答响应：answer、evidence、claims、confidence、abstained
 *
 * @param answer     答案正文；弃权时为固定句式
 * @param evidence   证据列表，index 从 1 开始，与答案角标 ①②③ 对应
 * @param claims     断言列表（校验关闭时为空，前端显示"待校验"）
 * @param confidence 置信度 0—1，= 0.5 * 最高重排分 + 0.5 * 支持断言占比
 * @param abstained  是否弃权
 * @param degraded   是否降级（超时或模块异常）
 * @param latencyMs  端到端耗时
 */
public record AskResponse(
        String answer,
        List<EvidenceItem> evidence,
        List<ClaimItem> claims,
        double confidence,
        boolean abstained,
        boolean degraded,
        long latencyMs
) {
}
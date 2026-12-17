package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 问答响应：answer、citations、evidence、claims、confidence、abstained、degraded、latencyMs
 * <p>
 * 字段与前端 AskResponse 逐字一致。前端用法：citations[index-1] 作为第 index 条证据的角标文案，
 * evidence[].rank 决定展示顺序，claims[].span.segId 决定点击标签时高亮哪条证据。
 *
 * @param answer     答案正文；弃权时为固定句式
 * @param citations  角标文案列表，第 i 个对应 rank=i+1 的证据，如 ①②③；为空时前端回退显示序号
 * @param evidence   证据列表，rank 从 1 开始，与答案角标 ①②③ 对应
 * @param claims     断言列表（校验关闭时为空，前端显示"待校验"）
 * @param confidence 置信度 0—1，= 0.5 * 最高重排分 + 0.5 * 支持断言占比
 * @param abstained     是否弃权
 * @param degraded      是否降级（超时或模块异常）
 * @param latencyMs     端到端耗时
 * @param abstainReason 弃权原因分级标签；非弃权时为 null。取值见 {@code classifyAbstainReason}：
 *                      无检索证据 / 模型侧不可答 / 生成内容为空 / 支持率不足 / 综合置信度偏低
 */
public record AskResponse(
        String answer,
        List<String> citations,
        List<EvidenceItem> evidence,
        List<ClaimItem> claims,
        double confidence,
        boolean abstained,
        boolean degraded,
        long latencyMs,
        String abstainReason
) {
}
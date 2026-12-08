package com.lowres.rag.api.port;

import com.lowres.rag.api.dto.CandidateItem;

import java.util.List;

/**
 * 重排端口：由 M2（成员2）实现。
 * <p>
 * 约定：
 * <ul>
 *   <li>kept 与 scores 一一对应且等长，按概率降序；</li>
 *   <li>kept 条数 1—5，空表示全部低于阈值（调用方据此走弃权）；</li>
 *   <li>同一输入两次打分差异需小于 0.01；</li>
 *   <li>超时不得抛异常，返回原序并置 degraded=true。</li>
 * </ul>
 */
public interface RerankerPort {

    RerankOutcome rerank(String q, List<CandidateItem> candidates);

    /**
     * @param kept      保留的证据段
     * @param scores    与 kept 对应的重排概率 0—1
     * @param threshold 本次使用的阈值
     * @param degraded  是否降级
     */
    record RerankOutcome(
            List<CandidateItem> kept,
            List<Double> scores,
            double threshold,
            boolean degraded
    ) {
    }
}
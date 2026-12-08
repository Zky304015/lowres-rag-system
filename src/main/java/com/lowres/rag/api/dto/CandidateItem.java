package com.lowres.rag.api.dto;

/**
 * 候选条目：segId、docId、text、translation、score、lang
 * 由召回返回，交给重排消费。
 *
 * @param segId       段落号
 * @param docId       文档号
 * @param text        目标语原文
 * @param translation 中文译文
 * @param score       归一化召回分 0—1
 * @param lang        语种代码
 */
public record CandidateItem(
        String segId,
        String docId,
        String text,
        String translation,
        double score,
        String lang
) {
}
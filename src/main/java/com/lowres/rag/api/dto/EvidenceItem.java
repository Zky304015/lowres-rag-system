package com.lowres.rag.api.dto;

/**
 * 证据条目：index、segId、docId、text、translation、score、lang
 *
 * @param index       证据编号，从 1 开始，对应答案角标 ①②③
 * @param segId       段落号，回指 kb_seg
 * @param docId       文档号
 * @param text        目标语原文
 * @param translation 中文译文
 * @param score       重排后的保留概率 0—1
 * @param lang        语种代码
 */
public record EvidenceItem(
        int index,
        String segId,
        String docId,
        String text,
        String translation,
        double score,
        String lang
) {
}
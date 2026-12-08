package com.lowres.rag.api.dto;

/**
 * 证据条目：segId、docId、lang、text、translation、score、rank
 * <p>
 * 字段名与 M5 前端 src/api/types.ts 的 EvidenceItem 逐字一致，前端不需要做任何转换。
 *
 * @param segId       段落号，回指 kb_seg
 * @param docId       文档号
 * @param lang        语种代码
 * @param text        目标语原文
 * @param translation 中文译文
 * @param score       重排后的保留概率 0—1
 * @param rank        证据编号，从 1 开始，对应答案角标 ①②③；前端按本字段升序排列
 */
public record EvidenceItem(
        String segId,
        String docId,
        String lang,
        String text,
        String translation,
        double score,
        int rank
) {
}
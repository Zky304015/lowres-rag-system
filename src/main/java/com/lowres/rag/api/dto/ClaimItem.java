package com.lowres.rag.api.dto;

/**
 * 断言条目：id、text、label、span、score、reason
 * <p>
 * 与前端 ClaimItem{text,label,span,score,reason?} 一致，额外保留 id 供列表渲染做 key。
 *
 * @param id     断言编号，从 1 开始
 * @param text   断言文本，单条不超过 40 字
 * @param label  support / contradict / unsupported / pending
 * @param span   在证据上的定位区间，segId 指向依据段落
 * @param score  校验置信度 0—1
 * @param reason 判定说明，可直接展示给用户；未判定时为 null
 */
public record ClaimItem(
        String id,
        String text,
        ClaimLabel label,
        ClaimSpan span,
        double score,
        String reason
) {

    /** 兼容旧调用：不带判定说明 */
    public ClaimItem(String id, String text, ClaimLabel label, ClaimSpan span, double score) {
        this(id, text, label, span, score, null);
    }
}
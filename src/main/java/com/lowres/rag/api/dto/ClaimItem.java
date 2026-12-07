package com.lowres.rag.api.dto;

/**
 * 断言条目：id、text、label、span、score
 *
 * @param id    断言编号，从 1 开始
 * @param text  断言文本，单条不超过 40 字
 * @param label support / contradict / unsupported / pending
 * @param span  在证据上的定位区间
 * @param score 校验置信度 0—1
 */
public record ClaimItem(
        String id,
        String text,
        ClaimLabel label,
        ClaimSpan span,
        double score
) {
}
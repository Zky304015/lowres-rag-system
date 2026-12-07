package com.lowres.rag.api.dto;

/**
 * 断言在证据上的定位区间，前端"点击标签定位原文"依赖本结构。
 *
 * @param evidenceIndex 证据编号，从 1 开始；0 表示未定位到任何证据
 * @param start         在该证据 text 中的起始字符下标
 * @param end           结束字符下标（不含）
 */
public record ClaimSpan(int evidenceIndex, int start, int end) {

    public static ClaimSpan none() {
        return new ClaimSpan(0, -1, -1);
    }
}
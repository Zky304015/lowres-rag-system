package com.lowres.rag.api.dto;

/**
 * 断言在证据上的定位区间，前端"点击标签定位原文"依赖本结构。
 * <p>
 * 字段与 M5 前端 ClaimSpan{segId,start,end}、M3 文档中的 claim「bestSegId + 原答案下标」一致，
 * 三方同一口径，联调时不需要转换。
 *
 * @param segId 该断言依据的段落号，与 EvidenceItem.segId 对应；空串表示未定位到任何证据
 * @param start 在该证据 translation 中的起始字符下标
 * @param end   结束字符下标（不含）
 */
public record ClaimSpan(String segId, int start, int end) {

    public static ClaimSpan none() {
        return new ClaimSpan("", -1, -1);
    }

    /** 是否定位成功 */
    public boolean located() {
        return segId != null && !segId.isBlank() && start >= 0 && end > start;
    }
}
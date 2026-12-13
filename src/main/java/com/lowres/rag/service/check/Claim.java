package com.lowres.rag.service.check;

/**
 * 断言（Claim）：从答案中切分出的、可独立核验的一条事实陈述。
 *
 * <p>同时保留两份文本：
 * <ul>
 *   <li>{@code text} 去掉角标的干净断言，用于比对与展示；</li>
 *   <li>{@code raw} 原文片段（含①②角标），修正回路用它重建答案，保证修完仍带引用。</li>
 * </ul>
 * {@code start}/{@code end} 是它在原答案中的下标，用于按顺序回填。</p>
 *
 * @param text      干净断言
 * @param raw       原始片段，含角标
 * @param start     在原答案中的起始下标（含）
 * @param end       在原答案中的结束下标（不含）
 * @param label     校验结论，未校验时为 null
 * @param score     融合分数 0~1
 * @param bestSegId 命中的证据段落号
 */
public record Claim(String text, String raw, int start, int end,
                    VerifyLabel label, double score, String bestSegId) {

    /** 切分阶段产出的未校验断言。 */
    public static Claim raw(String text, String raw, int start, int end) {
        return new Claim(text, raw, start, end, null, 0, null);
    }

    /** 回填校验结论。 */
    public Claim withResult(VerifyResult result) {
        return new Claim(text, raw, start, end, result.label(), result.score(), result.bestSegId());
    }

    public boolean verified() {
        return label != null;
    }

    public boolean supported() {
        return label == VerifyLabel.SUPPORT;
    }

    /** 是否必须从答案中移除（矛盾或无支持）。 */
    public boolean blocking() {
        return label == VerifyLabel.CONTRADICT || label == VerifyLabel.UNSUPPORTED;
    }

    /** 用于日志与报告的一行摘要。 */
    public String brief() {
        String l = label == null ? "-" : label.code();
        return String.format("%s(%.2f)%s", l, score, bestSegId == null ? "" : "←" + bestSegId);
    }
}
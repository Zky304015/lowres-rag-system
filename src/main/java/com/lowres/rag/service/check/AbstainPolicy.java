package com.lowres.rag.service.check;

import java.util.List;

import org.springframework.stereotype.Component;

/**
 * 弃权策略：宁可少答，不可乱答。
 *
 * <p>判定顺序刻意从“硬条件”到“软指标”，一旦命中立即弃权：
 * <ol>
 *   <li>没有证据——生成阶段就应该拦住，这里是兜底；</li>
 *   <li>答案里切不出可校验断言——通常意味着答非所问；</li>
 *   <li>支持率低于 {@code app.check.support-ratio-min}——答案大部分内容无出处；</li>
 *   <li>支持断言的平均置信度低于 {@code app.check.confidence-min}——即使有支持也站不住。</li>
 * </ol>
 * 弃权时返回原因，供前端展示与日志排查，不返回空字符串假装成功。</p>
 */
@Component
public class AbstainPolicy {

    private final CheckSettings settings;

    public AbstainPolicy(CheckSettings settings) {
        this.settings = settings;
    }

    /** 仅按支持率与置信度判断（调用方已保证证据非空）。 */
    public Decision decide(List<Claim> claims) {
        if (claims == null || claims.isEmpty()) {
            return new Decision(true, "答案中无可校验的事实断言", 0, 0);
        }
        int total = 0;
        int supported = 0;
        double scoreSum = 0;
        for (Claim c : claims) {
            if (!c.verified()) {
                continue;
            }
            total++;
            if (c.supported()) {
                supported++;
                scoreSum += c.score();
            }
        }
        if (total == 0) {
            return new Decision(true, "断言尚未校验", 0, 0);
        }
        double ratio = (double) supported / total;
        double confidence = supported == 0 ? 0 : scoreSum / supported;

        if (ratio < settings.getSupportRatioMin()) {
            return new Decision(true,
                    String.format("证据支持率 %.0f%% 低于下限 %.0f%%", ratio * 100, settings.getSupportRatioMin() * 100),
                    ratio, confidence);
        }
        if (confidence < settings.getConfidenceMin()) {
            return new Decision(true,
                    String.format("支持断言平均置信度 %.2f 低于下限 %.2f", confidence, settings.getConfidenceMin()),
                    ratio, confidence);
        }
        return new Decision(false, "", ratio, confidence);
    }

    /** 证据为空时的直接弃权。 */
    public Decision noEvidence() {
        return new Decision(true, "检索结果为空，无法作答", 0, 0);
    }

    /**
     * 弃权判定结果。
     *
     * @param abstained 是否弃权
     * @param reason    弃权原因，未弃权为空串
     * @param ratio     支持率
     * @param confidence 支持断言的平均分
     */
    public record Decision(boolean abstained, String reason, double ratio, double confidence) {
    }
}
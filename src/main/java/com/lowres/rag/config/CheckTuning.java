package com.lowres.rag.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * M3 三层校验的可调参数出口。
 * <p>
 * 存在的理由：这 8 个参数属于校验层，但配置入口只有一个 {@link RuntimeConfig}（/api/config）。
 * 如果 M3 自己再开一份 {@code @ConfigurationProperties}，设置页改完只对网关生效、对校验层无效，
 * 现场演示时最难解释的就是这种"改了没反应"。
 * <p>
 * 所以约定：校验层实现注入本类读参数，不要自己读 yml。用法
 * <pre>{@code
 * CheckTuning.Tuning t = tuning.current();
 * if (fused >= t.supportThreshold()) { ... }
 * }</pre>
 * 权重三项使用 {@link #normalized()} 拿归一化后的值：有人把 weightSemantic 调到 0.9 而其余不动时，
 * 直接按原值加权会让融合分整体上移，阈值就不再是对应语义，归一化能避免这种"调一个参数全盘漂移"。
 */
@Component
public class CheckTuning {

    private static final Logger log = LoggerFactory.getLogger(CheckTuning.class);

    private final RuntimeConfig config;

    public CheckTuning(RuntimeConfig config) {
        this.config = config;
        double sum = config.getDouble("check.weightChar", 0.30)
                + config.getDouble("check.weightSemantic", 0.50)
                + config.getDouble("check.weightAnchor", 0.20);
        if (Math.abs(sum - 1.0) > 0.01) {
            log.warn("三层校验权重之和为 {}，与 1 相差较大；将按归一化后使用，"
                    + "若确实想调整相对重要性请改 weight* 三项的比例", sum);
        }
    }

    /**
     * @param supportThreshold      融合后判 support 的门槛
     * @param contradictSimilarity 语义相似但极性相反时判 contradict 的门槛
     * @param weightChar           字符 bigram 权重（原值）
     * @param weightSemantic       语义 3-gram 权重（原值）
     * @param weightAnchor         数值/实体锚点权重（原值）
     * @param maxClaimLength       单条断言最大字数
     * @param evidenceTopK         校验时取前几条证据
     * @param targetSupportRatio   目标支持率，低于触发修正回路
     */
    public record Tuning(double supportThreshold,
                         double contradictSimilarity,
                         double weightChar,
                         double weightSemantic,
                         double weightAnchor,
                         int maxClaimLength,
                         int evidenceTopK,
                         double targetSupportRatio) {

        /** 三权重归一化后的一版，和为 1；全为 0 时退回均分，避免除零 */
        public Tuning normalizedWeights() {
            double sum = weightChar + weightSemantic + weightAnchor;
            if (sum <= 0) {
                return new Tuning(supportThreshold, contradictSimilarity,
                        1.0 / 3, 1.0 / 3, 1.0 / 3, maxClaimLength, evidenceTopK, targetSupportRatio);
            }
            return new Tuning(supportThreshold, contradictSimilarity,
                    weightChar / sum, weightSemantic / sum, weightAnchor / sum,
                    maxClaimLength, evidenceTopK, targetSupportRatio);
        }
    }

    /** 当前实时值（每次读取都取最新，配置改完立即生效，不需要重启） */
    public Tuning current() {
        return new Tuning(
                config.getDouble("check.supportThreshold", 0.60),
                config.getDouble("check.contradictSimilarity", 0.45),
                config.getDouble("check.weightChar", 0.30),
                config.getDouble("check.weightSemantic", 0.50),
                config.getDouble("check.weightAnchor", 0.20),
                config.getInt("check.maxClaimLength", 40),
                config.getInt("check.evidenceTopK", 5),
                config.getDouble("check.targetSupportRatio", 0.60)
        );
    }

    /** 权重归一化后的实时值，推荐校验层直接用这个 */
    public Tuning normalized() {
        return current().normalizedWeights();
    }
}
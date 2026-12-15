package com.lowres.rag.service.check;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 校验层可调参数，绑定 {@code app.check.*}。
 *
 * <p>{@code support-ratio-min}、{@code confidence-min}、{@code max-repair-rounds} 三项已在
 * {@code application.yml} 中声明；其余为成员3 新增的算法参数，yml 未配置时使用下列默认值，
 * 不影响启动，待与成员4 对齐后可选补入配置文件。</p>
 */
@Component
@ConfigurationProperties(prefix = "app.check")
public class CheckSettings {

    /** 支持率下限：支持断言占比低于该值直接弃权。 */
    private double supportRatioMin = 0.5;

    /** 置信度下限：支持断言平均分低于该值弃权。 */
    private double confidenceMin = 0.45;

    /** 语义相关性辅助门槛：证据最高分低于该值时直接弃权。 */
    private double answerabilityThreshold = 0.30;

    /** 查询要点覆盖率下限：同脚本证据未覆盖足够的问题要点时直接弃权。 */
    private double queryCoverageMin = 0.45;

    /** 最大修正轮数，防止死循环。 */
    private int maxRepairRounds = 2;

    /** 单条断言判为 support 的融合分阈值。 */
    private double supportThreshold = 0.55;

    /** 三层权重：字面、语义、实体。 */
    private double lexicalWeight = 0.4;
    private double semanticWeight = 0.4;
    private double entityWeight = 0.2;

    /** 灰区下界：低于此值直接判 unsupported，不再浪费模型调用。 */
    private double grayLow = 0.35;

    /** 灰区上界：高于此值直接判 support。 */
    private double grayHigh = 0.55;

    /** 数字冲突时是否直接判 contradict（关闭后仅降分）。 */
    private boolean numberConflictStrict = true;

    public double getSupportRatioMin() {
        return supportRatioMin;
    }

    public void setSupportRatioMin(double supportRatioMin) {
        this.supportRatioMin = supportRatioMin;
    }

    public double getConfidenceMin() {
        return confidenceMin;
    }

    public void setConfidenceMin(double confidenceMin) {
        this.confidenceMin = confidenceMin;
    }

    public double getAnswerabilityThreshold() {
        return answerabilityThreshold;
    }

    public void setAnswerabilityThreshold(double answerabilityThreshold) {
        this.answerabilityThreshold = answerabilityThreshold;
    }

    public double getQueryCoverageMin() {
        return queryCoverageMin;
    }

    public void setQueryCoverageMin(double queryCoverageMin) {
        this.queryCoverageMin = queryCoverageMin;
    }

    public int getMaxRepairRounds() {
        return maxRepairRounds;
    }

    public void setMaxRepairRounds(int maxRepairRounds) {
        this.maxRepairRounds = maxRepairRounds;
    }

    public double getSupportThreshold() {
        return supportThreshold;
    }

    public void setSupportThreshold(double supportThreshold) {
        this.supportThreshold = supportThreshold;
    }

    public double getLexicalWeight() {
        return lexicalWeight;
    }

    public void setLexicalWeight(double lexicalWeight) {
        this.lexicalWeight = lexicalWeight;
    }

    public double getSemanticWeight() {
        return semanticWeight;
    }

    public void setSemanticWeight(double semanticWeight) {
        this.semanticWeight = semanticWeight;
    }

    public double getEntityWeight() {
        return entityWeight;
    }

    public void setEntityWeight(double entityWeight) {
        this.entityWeight = entityWeight;
    }

    public double getGrayLow() {
        return grayLow;
    }

    public void setGrayLow(double grayLow) {
        this.grayLow = grayLow;
    }

    public double getGrayHigh() {
        return grayHigh;
    }

    public void setGrayHigh(double grayHigh) {
        this.grayHigh = grayHigh;
    }

    public boolean isNumberConflictStrict() {
        return numberConflictStrict;
    }

    public void setNumberConflictStrict(boolean numberConflictStrict) {
        this.numberConflictStrict = numberConflictStrict;
    }
}
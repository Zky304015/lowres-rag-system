package com.lowres.rag.service.generate;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 生成参数：绑定 application.yml 的 app.generate.* 与全局 app.timeout-seconds。
 *
 * <p>新增字段只取默认值，不要求成员4 立刻改 yml；yml 中已存在的 model / max-tokens / temperature 自动绑定。</p>
 */
@Component
@ConfigurationProperties(prefix = "app.generate")
public class GenerateSettings {

    /** 模型名，为空表示未配置模型，走本地抽取式兜底。 */
    private String model = "";

    /** 单次生成的最大 token 数。 */
    private int maxTokens = 512;

    /** 采样温度，抽取式兜底时不用。 */
    private double temperature = 0.3;

    /** 单次调用超时（秒），与网关 10 秒对齐。 */
    private int timeoutSeconds = 10;

    /** 送入提示的最大证据条数。 */
    private int maxEvidence = 5;

    /** 失败重试次数（不含首次）。 */
    private int maxRetries = 2;

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    public void setMaxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
    }

    public double getTemperature() {
        return temperature;
    }

    public void setTemperature(double temperature) {
        this.temperature = temperature;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public int getMaxEvidence() {
        return maxEvidence;
    }

    public void setMaxEvidence(int maxEvidence) {
        this.maxEvidence = maxEvidence;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }
}
package com.lowres.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 配置绑定：对应 application.yml 中的 app.*。
 * 本文件由成员4 维护，其他人只读（见 docs/分工与分支.md）。
 */
@Component
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    /** 网关统一超时（秒），超时返回降级结果 */
    private int timeoutSeconds = 10;

    private Retrieve retrieve = new Retrieve();
    private Rerank rerank = new Rerank();
    private Generate generate = new Generate();
    private Check check = new Check();
    private Paths paths = new Paths();
    private Mock mock = new Mock();
    private Cors cors = new Cors();

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public Retrieve getRetrieve() {
        return retrieve;
    }

    public void setRetrieve(Retrieve retrieve) {
        this.retrieve = retrieve;
    }

    public Rerank getRerank() {
        return rerank;
    }

    public void setRerank(Rerank rerank) {
        this.rerank = rerank;
    }

    public Generate getGenerate() {
        return generate;
    }

    public void setGenerate(Generate generate) {
        this.generate = generate;
    }

    public Check getCheck() {
        return check;
    }

    public void setCheck(Check check) {
        this.check = check;
    }

    public Paths getPaths() {
        return paths;
    }

    public void setPaths(Paths paths) {
        this.paths = paths;
    }

    public Mock getMock() {
        return mock;
    }

    public void setMock(Mock mock) {
        this.mock = mock;
    }

    public Cors getCors() {
        return cors;
    }

    public void setCors(Cors cors) {
        this.cors = cors;
    }

    // ===== 嵌套配置 =====

    public static class Retrieve {
        /** 召回 top-k，需求定 20 */
        private int topK = 20;
        /** 双路融合权重：BM25 一路 */
        private double bm25Weight = 0.4;
        /** 双路融合权重：向量一路 */
        private double vectorWeight = 0.6;

        public int getTopK() {
            return topK;
        }

        public void setTopK(int topK) {
            this.topK = topK;
        }

        public double getBm25Weight() {
            return bm25Weight;
        }

        public void setBm25Weight(double bm25Weight) {
            this.bm25Weight = bm25Weight;
        }

        public double getVectorWeight() {
            return vectorWeight;
        }

        public void setVectorWeight(double vectorWeight) {
            this.vectorWeight = vectorWeight;
        }
    }

    public static class Rerank {
        /** 保留阈值 τ_rank */
        private double threshold = 0.45;
        /** 单题最多保留证据条数，需求 1—5 */
        private int keepN = 5;

        public double getThreshold() {
            return threshold;
        }

        public void setThreshold(double threshold) {
            this.threshold = threshold;
        }

        public int getKeepN() {
            return keepN;
        }

        public void setKeepN(int keepN) {
            this.keepN = keepN;
        }
    }

    public static class Generate {
        /** 生成模型名，D5 前留空表示走 mock */
        private String model = "";
        private int maxTokens = 512;
        private double temperature = 0.3;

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
    }

    public static class Check {
        /** 支持断言占比下限，低于则弃权 */
        private double supportRatioMin = 0.5;
        /** 置信度下限 τ_abs */
        private double confidenceMin = 0.45;
        /** 可答性辅助门槛：证据最高分低于该值时直接弃权 */
        private double answerabilityThreshold = 0.30;
        /** 查询要点覆盖率下限 */
        private double queryCoverageMin = 0.45;
        /** 修正回路最大轮数 */
        private int maxRepairRounds = 2;

        // ===== 以下 8 项来自 M3《模块说明》的三层校验口径，默认值取其文档给出的数字 =====
        // 放在这里而不是让 M3 另开一份 yml，是为了/D12 后设置页能统一调，不必两处配置。

        /** 三层融合后的判 support 门槛 */
        private double supportThreshold = 0.60;
        /** 语义层判 contradict 的门槛：语义相似但否定极性相反 */
        private double contradictSimilarity = 0.45;
        /** 融合权重：字符 bigram Jaccard */
        private double weightChar = 0.30;
        /** 融合权重：语义 3-gram TF 余弦 */
        private double weightSemantic = 0.50;
        /** 融合权重：数值/实体锚点 */
        private double weightAnchor = 0.20;
        /** 单条断言最大长度（字），超长按谓词拆开 */
        private int maxClaimLength = 40;
        /** 校验时取前几条证据作依据 */
        private int evidenceTopK = 5;
        /** 目标支持率，低于此值触发修正回路 */
        private double targetSupportRatio = 0.60;

        public double getSupportThreshold() {
            return supportThreshold;
        }

        public void setSupportThreshold(double supportThreshold) {
            this.supportThreshold = supportThreshold;
        }

        public double getContradictSimilarity() {
            return contradictSimilarity;
        }

        public void setContradictSimilarity(double contradictSimilarity) {
            this.contradictSimilarity = contradictSimilarity;
        }

        public double getWeightChar() {
            return weightChar;
        }

        public void setWeightChar(double weightChar) {
            this.weightChar = weightChar;
        }

        public double getWeightSemantic() {
            return weightSemantic;
        }

        public void setWeightSemantic(double weightSemantic) {
            this.weightSemantic = weightSemantic;
        }

        public double getWeightAnchor() {
            return weightAnchor;
        }

        public void setWeightAnchor(double weightAnchor) {
            this.weightAnchor = weightAnchor;
        }

        public int getMaxClaimLength() {
            return maxClaimLength;
        }

        public void setMaxClaimLength(int maxClaimLength) {
            this.maxClaimLength = maxClaimLength;
        }

        public int getEvidenceTopK() {
            return evidenceTopK;
        }

        public void setEvidenceTopK(int evidenceTopK) {
            this.evidenceTopK = evidenceTopK;
        }

        public double getTargetSupportRatio() {
            return targetSupportRatio;
        }

        public void setTargetSupportRatio(double targetSupportRatio) {
            this.targetSupportRatio = targetSupportRatio;
        }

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
    }

    public static class Paths {
        private String raw = "data/raw";
        private String processed = "data/processed";
        private String snapshot = "data/snapshot";
        private String reports = "reports";
        /** 评测集文件（JSONL），由成员1 提供 */
        private String evalSet = "data/eval/eval_set.jsonl";
        /** 运行期配置落盘位置 */
        private String runtimeConfig = "data/processed/runtime-config.json";

        public String getRaw() {
            return raw;
        }

        public void setRaw(String raw) {
            this.raw = raw;
        }

        public String getProcessed() {
            return processed;
        }

        public void setProcessed(String processed) {
            this.processed = processed;
        }

        public String getSnapshot() {
            return snapshot;
        }

        public void setSnapshot(String snapshot) {
            this.snapshot = snapshot;
        }

        public String getReports() {
            return reports;
        }

        public void setReports(String reports) {
            this.reports = reports;
        }

        public String getEvalSet() {
            return evalSet;
        }

        public void setEvalSet(String evalSet) {
            this.evalSet = evalSet;
        }

        public String getRuntimeConfig() {
            return runtimeConfig;
        }

        public void setRuntimeConfig(String runtimeConfig) {
            this.runtimeConfig = runtimeConfig;
        }
    }

    public static class Mock {
        /** true：接口返回结构正确的假数据，供前端与各模块并行开发 */
        private boolean enabled = true;

        /**
         * 模拟生成耗时（毫秒），仅供验证网关超时降级：
         * 置为大于 app.timeout-seconds*1000 的值即可复现"生成超时→degraded=true"的路径。
         * 正常演示保持 0。
         */
        private long slowMs = 0;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getSlowMs() {
            return slowMs;
        }

        public void setSlowMs(long slowMs) {
            this.slowMs = slowMs;
        }
    }

    public static class Cors {
        private List<String> allowedOrigins = new ArrayList<>(List.of(
                "http://localhost:5173",
                "http://127.0.0.1:5173"
        ));

        public List<String> getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(List<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }
    }
}
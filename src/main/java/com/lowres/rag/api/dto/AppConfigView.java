package com.lowres.rag.api.dto;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配置视图：扁平一层，与前端 AppConfig 逐字一致。
 * <p>
 * 前端设置页直接 {@code Object.assign(form, await api.getConfig())}，
 * 因此 GET /api/config 的 data 就必须是这个扁平对象，不能再包 {config, editableKeys} 两层。
 * 内部仍然按 retrieve/rerank/generate/check 分组存放，转换在 {@link com.lowres.rag.config.ConfigKeys} 与 toMap() 完成。
 * <p>
 * 前 14 项是 M5 设置页已经在用的；后 8 项是 M3 三层校验的参数，
 * 前端暂时没有控件（多出来的字段 Object.assign 会忽略，不影响现有页面），
 * 但放进同一个视图后，设置页只要加一行控件就能调，不必再改接口。
 *
 * @param topK             retrieve.topK 召回条数
 * @param bm25Weight       retrieve.bm25Weight 稀疏权重
 * @param vectorWeight     retrieve.vectorWeight 稠密权重
 * @param rerankThreshold  rerank.threshold 重排保留阈值
 * @param keepN            rerank.keepN 重排保留条数
 * @param model            generate.model 模型标识
 * @param maxTokens        generate.maxTokens 生成长度上限
 * @param temperature      generate.temperature 采样温度
 * @param supportRatioMin  check.supportRatioMin 支持率下限，低于则弃权
 * @param confidenceMin    check.confidenceMin 置信度下限，低于则弃权
 * @param maxRepairRounds  check.maxRepairRounds 最大修正轮次
 * @param checkEnabled     features.check 校验总开关
 * @param rerankEnabled    features.rerank 重排总开关
 * @param timeoutSeconds   整链路超时预算（秒）
 * @param supportThreshold check.supportThreshold 三层融合后判 support 的门槛
 * @param contradictSimilarity check.contradictSimilarity 语义相似但极性相反时判 contradict 的门槛
 * @param weightChar       check.weightChar 融合权重：字符 bigram
 * @param weightSemantic   check.weightSemantic 融合权重：语义 3-gram
 * @param weightAnchor     check.weightAnchor 融合权重：数值/实体锚点
 * @param maxClaimLength   check.maxClaimLength 单条断言最大字数
 * @param evidenceTopK     check.evidenceTopK 校验时取前几条证据
 * @param targetSupportRatio check.targetSupportRatio 目标支持率，低于则触发修正回路
 */
public record AppConfigView(
        int topK,
        double bm25Weight,
        double vectorWeight,
        double rerankThreshold,
        int keepN,
        String model,
        int maxTokens,
        double temperature,
        double supportRatioMin,
        double confidenceMin,
        int maxRepairRounds,
        boolean checkEnabled,
        boolean rerankEnabled,
        int timeoutSeconds,
        double supportThreshold,
        double contradictSimilarity,
        double weightChar,
        double weightSemantic,
        double weightAnchor,
        int maxClaimLength,
        int evidenceTopK,
        double targetSupportRatio
) {

    /** 从内部点号快照（snapshot() 的返回值）构造 */
    public static AppConfigView from(Map<String, Object> dotted) {
        return new AppConfigView(
                intOf(dotted, "retrieve.topK", 20),
                doubleOf(dotted, "retrieve.bm25Weight", 0.4),
                doubleOf(dotted, "retrieve.vectorWeight", 0.6),
                doubleOf(dotted, "rerank.threshold", 0.45),
                intOf(dotted, "rerank.keepN", 5),
                String.valueOf(dotted.getOrDefault("generate.model", "low-res-demo")),
                intOf(dotted, "generate.maxTokens", 512),
                doubleOf(dotted, "generate.temperature", 0.3),
                doubleOf(dotted, "check.supportRatioMin", 0.5),
                doubleOf(dotted, "check.confidenceMin", 0.45),
                intOf(dotted, "check.maxRepairRounds", 2),
                boolOf(dotted, "features.check", true),
                boolOf(dotted, "features.rerank", true),
                intOf(dotted, "timeoutSeconds", 10),
                doubleOf(dotted, "check.supportThreshold", 0.60),
                doubleOf(dotted, "check.contradictSimilarity", 0.45),
                doubleOf(dotted, "check.weightChar", 0.30),
                doubleOf(dotted, "check.weightSemantic", 0.50),
                doubleOf(dotted, "check.weightAnchor", 0.20),
                intOf(dotted, "check.maxClaimLength", 40),
                intOf(dotted, "check.evidenceTopK", 5),
                doubleOf(dotted, "check.targetSupportRatio", 0.60)
        );
    }

    /** 转回内部点号键值对，只带本视图覆盖的键 */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("retrieve.topK", topK);
        map.put("retrieve.bm25Weight", bm25Weight);
        map.put("retrieve.vectorWeight", vectorWeight);
        map.put("rerank.threshold", rerankThreshold);
        map.put("rerank.keepN", keepN);
        map.put("generate.model", model);
        map.put("generate.maxTokens", maxTokens);
        map.put("generate.temperature", temperature);
        map.put("check.supportRatioMin", supportRatioMin);
        map.put("check.confidenceMin", confidenceMin);
        map.put("check.maxRepairRounds", maxRepairRounds);
        map.put("features.check", checkEnabled);
        map.put("features.rerank", rerankEnabled);
        map.put("timeoutSeconds", timeoutSeconds);
        map.put("check.supportThreshold", supportThreshold);
        map.put("check.contradictSimilarity", contradictSimilarity);
        map.put("check.weightChar", weightChar);
        map.put("check.weightSemantic", weightSemantic);
        map.put("check.weightAnchor", weightAnchor);
        map.put("check.maxClaimLength", maxClaimLength);
        map.put("check.evidenceTopK", evidenceTopK);
        map.put("check.targetSupportRatio", targetSupportRatio);
        return map;
    }

    private static int intOf(Map<String, Object> map, String key, int fallback) {
        Object raw = map.get(key);
        return raw instanceof Number n ? n.intValue() : fallback;
    }

    private static double doubleOf(Map<String, Object> map, String key, double fallback) {
        Object raw = map.get(key);
        return raw instanceof Number n ? n.doubleValue() : fallback;
    }

    private static boolean boolOf(Map<String, Object> map, String key, boolean fallback) {
        Object raw = map.get(key);
        return raw instanceof Boolean b ? b : fallback;
    }
}
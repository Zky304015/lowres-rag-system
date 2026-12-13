package com.lowres.rag.config;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 配置键的写法互转：前端扁平名 ↔ 服务端点号名。
 * <p>
 * 前端 GET /api/config 拿到的是扁平对象（topK、rerankThreshold…），
 * 内部白名单存的是分组点号名（retrieve.topK、rerank.threshold…）。
 * 所有对外入口（GET/PUT /api/config、POST /api/ask 的 config 覆盖）都先经这里翻译，
 * 两种写法都接受，前端不需要知道内部结构。
 * <p>
 * 另外容忍 kebab（support-threshold）与大小写差异：成员3 的文档用的是 yml 风格键名，
 * 让他们直接把 {@code support-threshold} 传给 PUT /api/config 也能落地，不必先翻文档确认写法。
 */
public final class ConfigKeys {

    /** 扁平名 → 点号名 */
    private static final Map<String, String> FLAT_TO_DOTTED = new LinkedHashMap<>();

    static {
        FLAT_TO_DOTTED.put("topK", "retrieve.topK");
        FLAT_TO_DOTTED.put("bm25Weight", "retrieve.bm25Weight");
        FLAT_TO_DOTTED.put("vectorWeight", "retrieve.vectorWeight");
        FLAT_TO_DOTTED.put("rerankThreshold", "rerank.threshold");
        FLAT_TO_DOTTED.put("keepN", "rerank.keepN");
        FLAT_TO_DOTTED.put("model", "generate.model");
        FLAT_TO_DOTTED.put("maxTokens", "generate.maxTokens");
        FLAT_TO_DOTTED.put("temperature", "generate.temperature");
        FLAT_TO_DOTTED.put("supportRatioMin", "check.supportRatioMin");
        FLAT_TO_DOTTED.put("confidenceMin", "check.confidenceMin");
        FLAT_TO_DOTTED.put("maxRepairRounds", "check.maxRepairRounds");
        FLAT_TO_DOTTED.put("checkEnabled", "features.check");
        FLAT_TO_DOTTED.put("rerankEnabled", "features.rerank");
        // timeoutSeconds 两种写法同名，无需映射

        // M3 三层校验的 8 个参数（口径见 docs/M3-模块说明.md）
        FLAT_TO_DOTTED.put("supportThreshold", "check.supportThreshold");
        FLAT_TO_DOTTED.put("contradictSimilarity", "check.contradictSimilarity");
        FLAT_TO_DOTTED.put("weightChar", "check.weightChar");
        FLAT_TO_DOTTED.put("weightSemantic", "check.weightSemantic");
        FLAT_TO_DOTTED.put("weightAnchor", "check.weightAnchor");
        FLAT_TO_DOTTED.put("maxClaimLength", "check.maxClaimLength");
        FLAT_TO_DOTTED.put("evidenceTopK", "check.evidenceTopK");
        FLAT_TO_DOTTED.put("targetSupportRatio", "check.targetSupportRatio");
    }

    /** 点号名 → 扁平名 */
    private static final Map<String, String> DOTTED_TO_FLAT = new LinkedHashMap<>();

    /**
     * 宽松索引：把键名压成「只留小写字母数字」再查。
     * 这样 support-threshold / supportThreshold / check.support-threshold / check.supportThreshold
     * 四种写法都落到同一个点号键，谁都不用先问"该传哪种"。
     */
    private static final Map<String, String> LOOSE = new LinkedHashMap<>();

    static {
        FLAT_TO_DOTTED.forEach((flat, dotted) -> {
            if (!DOTTED_TO_FLAT.containsKey(dotted)) {
                DOTTED_TO_FLAT.put(dotted, flat);
            }
            LOOSE.putIfAbsent(loose(flat), dotted);
            LOOSE.putIfAbsent(loose(dotted), dotted);
        });
        LOOSE.putIfAbsent(loose("timeoutSeconds"), "timeoutSeconds");
    }

    private ConfigKeys() {
    }

    /** 扁平名转点号名；已是点号名或未知键原样返回（交给白名单去拒） */
    public static String toDotted(String key) {
        if (key == null) {
            return null;
        }
        String direct = FLAT_TO_DOTTED.get(key);
        if (direct != null) {
            return direct;
        }
        String loose = LOOSE.get(loose(key));
        return loose != null ? loose : key;
    }

    /** 点号名转扁平名；无映射时取最后一段（如 check.confidenceMin → confidenceMin） */
    public static String toFlat(String key) {
        if (key == null) {
            return null;
        }
        String flat = DOTTED_TO_FLAT.get(key);
        if (flat != null) {
            return flat;
        }
        int dot = key.lastIndexOf('.');
        return dot < 0 ? key : key.substring(dot + 1);
    }

    /** 整批翻译成点号名，保持顺序 */
    public static Map<String, Object> normalize(Map<String, Object> incoming) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (incoming == null) {
            return result;
        }
        incoming.forEach((key, value) -> {
            if (key != null) {
                result.put(toDotted(key), value);
            }
        });
        return result;
    }

    /** 整批翻译成扁平名，保持顺序 */
    public static Map<String, Object> flatten(Map<String, Object> dotted) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (dotted == null) {
            return result;
        }
        dotted.forEach((key, value) -> result.put(toFlat(key), value));
        return result;
    }

    /** 全部可识别的点号键，供文档与测试核对，避免文档里写的键和代码里的白名单悄悄走偏 */
    public static Set<String> dottedKeys() {
        Set<String> keys = new LinkedHashSet<>(DOTTED_TO_FLAT.keySet());
        keys.add("timeoutSeconds");
        return keys;
    }

    private static String loose(String key) {
        StringBuilder sb = new StringBuilder(key.length());
        for (char c : key.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }
}
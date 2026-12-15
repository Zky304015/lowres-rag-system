package com.lowres.rag.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowres.rag.api.error.BizException;
import com.lowres.rag.api.error.ErrorCode;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 运行期可变配置：/api/config 读写的就是这一层。
 * <p>
 * 为什么不直接改 application.yml：yml 是打包进 jar 的静态资源，改它需要重启；
 * 本类把可调项摊平成 key-value，改完即时生效，并落盘到 app.paths.runtime-config 供下次启动恢复。
 * 阈值、保留条数、三个功能开关都在这里，对应需求 FR-8"改配置不改代码"。
 */
@Component
public class RuntimeConfig {

    private static final Logger log = LoggerFactory.getLogger(RuntimeConfig.class);

    /** 可调项白名单：key -> 校验规则 */
    private static final Map<String, Validator> VALIDATORS = new LinkedHashMap<>();

    static {
        VALIDATORS.put("timeoutSeconds", Validator.intRange(1, 60));
        VALIDATORS.put("retrieve.topK", Validator.intRange(5, 50));
        VALIDATORS.put("retrieve.bm25Weight", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("retrieve.vectorWeight", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("rerank.threshold", Validator.doubleRange(0.30, 0.90));
        VALIDATORS.put("rerank.keepN", Validator.intRange(1, 5));
        VALIDATORS.put("generate.model", Validator.anyString());
        VALIDATORS.put("generate.maxTokens", Validator.intRange(64, 4096));
        VALIDATORS.put("generate.temperature", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("check.supportRatioMin", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("check.confidenceMin", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("check.answerabilityThreshold", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("check.queryCoverageMin", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("check.maxRepairRounds", Validator.intRange(0, 3));
        // 以下 8 项供 M3 的三层校验调参：网关只负责受理与落盘，怎么用由 CheckTuning 决定。
        // 放进白名单的意义是"D12 后设置页加个控件就能调"，不必等 M3 再开一套配置入口。
        VALIDATORS.put("check.supportThreshold", Validator.doubleRange(0.30, 0.95));
        VALIDATORS.put("check.contradictSimilarity", Validator.doubleRange(0.30, 0.90));
        VALIDATORS.put("check.weightChar", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("check.weightSemantic", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("check.weightAnchor", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("check.maxClaimLength", Validator.intRange(10, 120));
        VALIDATORS.put("check.evidenceTopK", Validator.intRange(1, 10));
        VALIDATORS.put("check.targetSupportRatio", Validator.doubleRange(0.0, 1.0));
        VALIDATORS.put("features.rerank", Validator.bool());
        VALIDATORS.put("features.check", Validator.bool());
        // 注：双语召回开关不在这里 —— 它属于 M1/M2 的检索内部策略，网关置 true/false 没有实际效果，
        // 与其留一个改了不生效的键，不如不放出来。E2 的「去双语」变体由 EvalRunner 的变体参数表达。
    }

    private final AppProperties props;
    private final ObjectMapper mapper;
    private final Map<String, Object> values = new ConcurrentHashMap<>();

    private Path persistPath;

    public RuntimeConfig(AppProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
    }

    @PostConstruct
    void init() {
        seedFromProperties();
        loadFromDisk();
        log.info("运行期配置就绪，共 {} 项，落盘位置 {}", values.size(),
                props.getPaths().getRuntimeConfig());
    }

    // ===== 对外读取 =====

    /** 当前全部可调项快照，GET /api/config 直接返回 */
    public Map<String, Object> snapshot() {
        return new LinkedHashMap<>(values);
    }

    public int getInt(String key, int fallback) {
        Object raw = values.get(key);
        return raw instanceof Number n ? n.intValue() : fallback;
    }

    public double getDouble(String key, double fallback) {
        Object raw = values.get(key);
        return raw instanceof Number n ? n.doubleValue() : fallback;
    }

    public boolean getBool(String key, boolean fallback) {
        Object raw = values.get(key);
        return raw instanceof Boolean b ? b : fallback;
    }

    public String getString(String key, String fallback) {
        Object raw = values.get(key);
        return raw instanceof String s ? s : fallback;
    }

    // ===== 对外写入 =====

    /**
     * 批量更新：
     * 1. 先整批校验，任一项非法则整批拒绝（避免半套配置生效）；
     * 2. 全部合法后一次性写入并落盘。
     */
    public Map<String, Object> patch(Map<String, Object> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "config 不能为空");
        }
        Map<String, Object> accepted = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : incoming.entrySet()) {
            String key = entry.getKey();
            Validator validator = VALIDATORS.get(key);
            if (validator == null) {
                throw new BizException(ErrorCode.PARAM_INVALID,
                        "不支持的配置项：" + key + "，可选项见 GET /api/config");
            }
            accepted.put(key, validator.coerce(key, entry.getValue()));
        }
        values.putAll(accepted);
        persist();
        log.info("配置已更新：{}", accepted.keySet());
        return snapshot();
    }

    /** 恢复默认值（以 application.yml 为准） */
    public Map<String, Object> reset() {
        values.clear();
        seedFromProperties();
        persist();
        log.info("配置已恢复默认值");
        return snapshot();
    }

    // ===== 内部 =====

    private void seedFromProperties() {
        values.put("timeoutSeconds", props.getTimeoutSeconds());
        values.put("retrieve.topK", props.getRetrieve().getTopK());
        values.put("retrieve.bm25Weight", props.getRetrieve().getBm25Weight());
        values.put("retrieve.vectorWeight", props.getRetrieve().getVectorWeight());
        values.put("rerank.threshold", props.getRerank().getThreshold());
        values.put("rerank.keepN", props.getRerank().getKeepN());
        values.put("generate.model", props.getGenerate().getModel());
        values.put("generate.maxTokens", props.getGenerate().getMaxTokens());
        values.put("generate.temperature", props.getGenerate().getTemperature());
        values.put("check.supportRatioMin", props.getCheck().getSupportRatioMin());
        values.put("check.confidenceMin", props.getCheck().getConfidenceMin());
        values.put("check.answerabilityThreshold", props.getCheck().getAnswerabilityThreshold());
        values.put("check.queryCoverageMin", props.getCheck().getQueryCoverageMin());
        values.put("check.maxRepairRounds", props.getCheck().getMaxRepairRounds());
        values.put("check.supportThreshold", props.getCheck().getSupportThreshold());
        values.put("check.contradictSimilarity", props.getCheck().getContradictSimilarity());
        values.put("check.weightChar", props.getCheck().getWeightChar());
        values.put("check.weightSemantic", props.getCheck().getWeightSemantic());
        values.put("check.weightAnchor", props.getCheck().getWeightAnchor());
        values.put("check.maxClaimLength", props.getCheck().getMaxClaimLength());
        values.put("check.evidenceTopK", props.getCheck().getEvidenceTopK());
        values.put("check.targetSupportRatio", props.getCheck().getTargetSupportRatio());
        values.put("features.rerank", true);
        values.put("features.check", true);
    }

    @SuppressWarnings("unchecked")
    private void loadFromDisk() {
        Path path = Path.of(props.getPaths().getRuntimeConfig());
        this.persistPath = path;
        if (!Files.exists(path)) {
            return;
        }
        try {
            Map<String, Object> stored = mapper.readValue(path.toFile(), Map.class);
            stored.forEach((key, value) -> {
                Validator validator = VALIDATORS.get(key);
                if (validator == null) {
                    log.warn("忽略未知配置项 {}（可能来自旧版本）", key);
                    return;
                }
                try {
                    values.put(key, validator.coerce(key, value));
                } catch (BizException e) {
                    log.warn("忽略非法配置项 {}={}：{}", key, value, e.getMessage());
                }
            });
        } catch (IOException e) {
            log.warn("读取运行期配置失败，改用 application.yml 默认值：{}", e.getMessage());
        }
    }

    private void persist() {
        if (persistPath == null) {
            return;
        }
        try {
            Path parent = persistPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            mapper.writerWithDefaultPrettyPrinter().writeValue(persistPath.toFile(), values);
        } catch (IOException e) {
            // 落盘失败不影响运行期生效，只告警
            log.warn("运行期配置落盘失败：{}", e.getMessage());
        }
    }

    /** 单项校验规则 */
    private interface Validator {
        Object coerce(String key, Object raw);

        static Validator intRange(int min, int max) {
            return (key, raw) -> {
                int value = toInt(key, raw);
                if (value < min || value > max) {
                    throw new BizException(ErrorCode.PARAM_INVALID,
                            key + " 需在 " + min + "—" + max + " 之间，当前 " + value);
                }
                return value;
            };
        }

        static Validator doubleRange(double min, double max) {
            return (key, raw) -> {
                double value = toDouble(key, raw);
                if (value < min || value > max) {
                    throw new BizException(ErrorCode.PARAM_INVALID,
                            key + " 需在 " + min + "—" + max + " 之间，当前 " + value);
                }
                return value;
            };
        }

        static Validator bool() {
            return (key, raw) -> {
                if (raw instanceof Boolean b) {
                    return b;
                }
                if (raw instanceof String s) {
                    if ("true".equalsIgnoreCase(s)) {
                        return true;
                    }
                    if ("false".equalsIgnoreCase(s)) {
                        return false;
                    }
                }
                throw new BizException(ErrorCode.PARAM_INVALID, key + " 只能是 true 或 false");
            };
        }

        static Validator anyString() {
            return (key, raw) -> raw == null ? "" : String.valueOf(raw);
        }

        static int toInt(String key, Object raw) {
            if (raw instanceof Number n) {
                return n.intValue();
            }
            try {
                return Integer.parseInt(String.valueOf(raw).trim());
            } catch (NumberFormatException e) {
                throw new BizException(ErrorCode.PARAM_INVALID, key + " 需要整数，当前 " + raw);
            }
        }

        static double toDouble(String key, Object raw) {
            if (raw instanceof Number n) {
                return n.doubleValue();
            }
            try {
                return Double.parseDouble(String.valueOf(raw).trim());
            } catch (NumberFormatException e) {
                throw new BizException(ErrorCode.PARAM_INVALID, key + " 需要数值，当前 " + raw);
            }
        }
    }

    /** 供 /api/config 返回可选项说明，前端设置页据此渲染表单 */
    public static List<String> editableKeys() {
        return List.copyOf(VALIDATORS.keySet());
    }
}
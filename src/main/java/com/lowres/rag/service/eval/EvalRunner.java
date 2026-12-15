package com.lowres.rag.service.eval;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimLabel;
import com.lowres.rag.api.dto.EvalProgress;
import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.dto.MetricRow;
import com.lowres.rag.api.error.BizException;
import com.lowres.rag.api.error.ErrorCode;
import com.lowres.rag.api.port.CheckerPort;
import com.lowres.rag.api.port.GeneratorPort;
import com.lowres.rag.api.port.RerankerPort;
import com.lowres.rag.api.port.RetrieverPort;
import com.lowres.rag.config.RuntimeConfig;
import com.lowres.rag.service.check.Answerability;
import com.lowres.rag.service.eval.model.EvalQuestion;
import com.lowres.rag.service.eval.model.EvalReport;
import com.lowres.rag.service.eval.model.EvalSet;
import com.lowres.rag.service.eval.model.ExperimentGroup;
import com.lowres.rag.service.eval.model.ExperimentReport;
import com.lowres.rag.service.eval.model.RunRecord;
import com.lowres.rag.service.gateway.EvidenceAssembler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 四系统编排与四组实验。
 * <p>
 * 两套入口：
 * <ul>
 *   <li>{@link #run} —— E1 主对比：同一评测集上跑 b0 / b1 / b2 / ours，出 4 × 7 = 28 行，供看板与 HTTP 接口用；</li>
 *   <li>{@link #runSuite} —— E1 + E2 消融 + E3 噪声敏感 + E4 跨语言迁移，一次产出四组结果，供课程报告用。</li>
 * </ul>
 * 两者共用同一套 {@link Variant} 执行器，保证「主对比」和「消融」的数字出自同一份代码，
 * 不会出现两套脚本算出两个数的情况。
 */
@Component
public class EvalRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);

    public static final String B0 = "b0";
    public static final String B1 = "b1";
    public static final String B2 = "b2";
    public static final String OURS = "ours";
    public static final List<String> ALL_SYSTEMS = List.of(B0, B1, B2, OURS);

    public static final String ABSTAIN_TEXT = "现有资料不足以回答问题。";

    /** 噪声注入用的固定无关查询，只取它的召回结果当"无关段落" */
    private static final String NOISE_QUERY = "无关噪声段落";

    private final RetrieverPort retriever;
    private final RerankerPort reranker;
    private final GeneratorPort generator;
    private final CheckerPort checker;
    private final EvalSetLoader setLoader;
    private final MetricsCalculator metricsCalculator;
    private final RuntimeConfig config;

    public EvalRunner(RetrieverPort retriever,
                      RerankerPort reranker,
                      GeneratorPort generator,
                      CheckerPort checker,
                      EvalSetLoader setLoader,
                      MetricsCalculator metricsCalculator,
                      RuntimeConfig config) {
        this.retriever = retriever;
        this.reranker = reranker;
        this.generator = generator;
        this.checker = checker;
        this.setLoader = setLoader;
        this.metricsCalculator = metricsCalculator;
        this.config = config;
    }

    /**
     * 一个实验变体：决定链路里保留哪几段。
     *
     * @param label     结果表里的行名，可重复系统名也可带消融后缀
     * @param system    走哪套链路 b0/b1/b2/ours
     * @param rerank    是否做对比式重排
     * @param check     是否做断言校验（关掉则 claims 为空、支持率不可算）
     * @param judge     是否启用弃权判定（置信度与支持率门槛）
     * @param noiseRatio 注入无关段落的比例 0—1，0 表示不注入
     * @param langFilter 只跑该语种的题，null 表示全部（E4 按语种分组就靠这个字段）
     */
    public record Variant(String label, String system, boolean rerank, boolean check,
                          boolean judge, double noiseRatio, String langFilter) {

        /** 不分组语种的常规变体 */
        public Variant(String label, String system, boolean rerank, boolean check,
                       boolean judge, double noiseRatio) {
            this(label, system, rerank, check, judge, noiseRatio, null);
        }

        public static Variant ofSystem(String system) {
            return switch (normalizeSystem(system)) {
                case B0 -> new Variant(B0, B0, false, true, false, 0);
                case B1 -> new Variant(B1, B1, false, true, false, 0);
                case B2 -> new Variant(B2, B2, true, true, false, 0);
                case OURS -> new Variant(OURS, OURS, true, true, true, 0);
                default -> throw new BizException(ErrorCode.PARAM_INVALID,
                        "未知系统 " + system + "，可选 " + String.join("/", ALL_SYSTEMS));
            };
        }
    }

    /**
     * 系统标识归一化：前端 SystemKey 是 B0/B1/B2/ours（大写 B），内部一律小写。
     * 双方都能传，网关负责翻译，避免"前端按文档传 B0 就被判成未知系统"。
     */
    public static String normalizeSystem(String raw) {
        if (raw == null) {
            return OURS;
        }
        String lower = raw.trim().toLowerCase();
        return ALL_SYSTEMS.contains(lower) ? lower : lower;
    }

    /** 进度回调：评测在后台线程跑，进度经内存任务表回给 GET /api/eval/{runId} */
    public interface ProgressListener {
        void onProgress(EvalProgress progress);
    }

    // ===== E1：主对比（HTTP 接口与看板用） =====

    public EvalReport run(String setId, List<String> systems) {
        return run(setId, systems, progress -> {
        });
    }

    public EvalReport run(String setId, List<String> systems, ProgressListener listener) {
        return run("run-" + System.currentTimeMillis(), setId, systems, listener);
    }

    /** 指定 runId 的入口，供后台任务表提前登记任务号 */
    public EvalReport run(String runId, String setId, List<String> systems, ProgressListener listener) {
        List<String> targets = (systems == null || systems.isEmpty())
                ? ALL_SYSTEMS
                : systems.stream().map(EvalRunner::normalizeSystem).toList();
        List<Variant> variants = targets.stream().map(Variant::ofSystem).toList();

        EvalSet set = setLoader.load(setId);
        if (set.size() == 0) {
            throw new BizException(ErrorCode.EVAL_SET_EMPTY);
        }

        long startedAt = System.currentTimeMillis();
        int total = set.size() * variants.size();
        int done = 0;
        listener.onProgress(new EvalProgress("running", 0, 0, total));

        List<RunRecord> records = new ArrayList<>(total);
        for (Variant variant : variants) {
            for (EvalQuestion question : set.questions()) {
                records.add(runOne(variant, question));
                done++;
                int percent = total == 0 ? 0 : (int) Math.floor(done * 100.0 / total);
                listener.onProgress(new EvalProgress("running", percent, done, total));
            }
        }

        listener.onProgress(new EvalProgress("metrics", 95, done, total));
        Map<String, MetricsCalculator.Metrics> metrics = new LinkedHashMap<>();
        for (Variant variant : variants) {
            List<RunRecord> subset = records.stream().filter(r -> r.system().equals(variant.label())).toList();
            metrics.put(variant.label(), metricsCalculator.compute(subset));
            logMetrics(runId, variant.label(), metrics.get(variant.label()));
        }

        List<MetricRow> rows = metricsCalculator.toRows(metrics);
        long finishedAt = System.currentTimeMillis();
        listener.onProgress(new EvalProgress("done", 100, done, total));
        return new EvalReport(runId, set.setId(), rows, metrics, records, startedAt, finishedAt);
    }

    // ===== E1—E4：四组实验（课程报告用） =====

    /**
     * 一次跑完四组实验。
     * <ul>
     *   <li>E1 主对比：b0 / b1 / b2 / ours；</li>
     *   <li>E2 消融：在 ours 上分别去掉重排、校验、弃权判定；</li>
     *   <li>E3 噪声敏感：ours 在 0 / 0.3 / 0.6 噪声比例下的表现；</li>
     *   <li>E4 跨语言迁移：按提问语种分组分别跑 ours。</li>
     * </ul>
     */
    public ExperimentReport runSuite(String setId, ProgressListener listener) {
        String runId = "suite-" + System.currentTimeMillis();
        EvalSet set = setLoader.load(setId);
        if (set.size() == 0) {
            throw new BizException(ErrorCode.EVAL_SET_EMPTY);
        }

        List<Plan> plan = List.of(
                new Plan("E1", "主对比", "四套系统同一评测集", variantsE1()),
                new Plan("E2", "消融实验",
                        "在 Ours 上逐个去掉组件。注意两点：①「去校验」后无法判定断言真伪，"
                                + "幻觉率按 0 记，解读时必须注明「不可度量」而不是「更好了」；"
                                + "② mock 下重排与召回排序同源，「去重排」看不出差异属正常，需真实重排模型才能体现。",
                        variantsE2()),
                new Plan("E3", "噪声敏感",
                        "向召回结果注入无关段落（插到最前，模拟真实噪声挤占证据位），看 Recall 与幻觉率如何变化。",
                        variantsE3()),
                new Plan("E4", "跨语言迁移",
                        "按提问语种分组分别跑 Ours（zh / am 两组）。两组共用同一条链路与同一套配置，"
                                + "差别只在提问语言，因此组间差异可归因到「跨语言提问」本身。"
                                + "若要扩到第三、第四语种，只需往评测集里加题，本组会自动多出一行。",
                        variantsE4(set))
        );

        int total = plan.stream()
                .mapToInt(p -> p.variants().stream()
                        .mapToInt(v -> questionsFor(v, set.questions()).size())
                        .sum())
                .sum();
        int done = 0;
        long startedAt = System.currentTimeMillis();
        listener.onProgress(new EvalProgress("running", 0, 0, total));

        List<ExperimentGroup> results = new ArrayList<>(plan.size());
        for (Plan group : plan) {
            List<RunRecord> records = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            for (Variant variant : group.variants()) {
                labels.add(variant.label());
                for (EvalQuestion question : questionsFor(variant, set.questions())) {
                    records.add(runOne(variant, question));
                    done++;
                    int percent = total == 0 ? 0 : (int) Math.floor(done * 100.0 / total);
                    listener.onProgress(new EvalProgress("running", percent, done, total));
                }
            }
            Map<String, MetricsCalculator.Metrics> metrics = new LinkedHashMap<>();
            for (String label : new LinkedHashSet<>(labels)) {
                List<RunRecord> subset = records.stream().filter(r -> r.system().equals(label)).toList();
                metrics.put(label, metricsCalculator.compute(subset));
                logMetrics(runId, label, metrics.get(label));
            }
            results.add(new ExperimentGroup(group.id(), group.name(), group.note(),
                    metricsCalculator.toRows(metrics), metrics, records));
        }

        long finishedAt = System.currentTimeMillis();
        listener.onProgress(new EvalProgress("done", 100, done, total));
        return new ExperimentReport(runId, set.setId(), results, startedAt, finishedAt);
    }

    /** 实验组计划：组号、名称、说明、要跑的变体 */
    private record Plan(String id, String name, String note, List<Variant> variants) {
    }

    private List<Variant> variantsE1() {
        return ALL_SYSTEMS.stream().map(Variant::ofSystem).toList();
    }

    private List<Variant> variantsE2() {
        return List.of(
                new Variant("ours", OURS, true, true, true, 0),
                new Variant("ours-去重排", OURS, false, true, true, 0),
                new Variant("ours-去校验", OURS, true, false, true, 0),
                new Variant("ours-去弃权", OURS, true, true, false, 0)
        );
    }

    private List<Variant> variantsE3() {
        return List.of(
                new Variant("ours-噪声0", OURS, true, true, true, 0.0),
                new Variant("ours-噪声0.3", OURS, true, true, true, 0.3),
                new Variant("ours-噪声0.6", OURS, true, true, true, 0.6)
        );
    }

    private List<Variant> variantsE4(EvalSet set) {
        Set<String> langs = new LinkedHashSet<>();
        set.questions().forEach(q -> langs.add(q.lang() == null ? "zh" : q.lang()));
        List<Variant> variants = new ArrayList<>();
        for (String lang : langs) {
            // langFilter 是关键：每个语种组只跑该语种的题。
            // 之前不带这个字段，两组都把全部题跑了一遍，两行数字完全相同，E4 等于没比。
            variants.add(new Variant("ours-" + lang, OURS, true, true, true, 0, lang));
        }
        return variants;
    }

    /** 变体实际要跑的题：带语种过滤就只取该语种，否则全取 */
    private List<EvalQuestion> questionsFor(Variant variant, List<EvalQuestion> questions) {
        if (variant.langFilter() == null || variant.langFilter().isBlank()) {
            return questions;
        }
        String lang = variant.langFilter();
        return questions.stream()
                .filter(q -> lang.equals(q.lang() == null ? "zh" : q.lang()))
                .toList();
    }

    // ===== 单题执行 =====

    private RunRecord runOne(Variant variant, EvalQuestion q) {
        String system = variant.system();
        String label = variant.label();
        long start = System.currentTimeMillis();
        try {
            List<EvidenceItem> evidence = buildEvidence(q, variant);

            if (evidence.isEmpty() && !B0.equals(system)) {
                return new RunRecord(q.qid(), label, q.question(), ABSTAIN_TEXT, q.goldAnswer(),
                        q.answerable(), true, List.of(), q.goldSegIds(), List.of(),
                        List.of(), 0.0, System.currentTimeMillis() - start, "");
            }

            GeneratorPort.GeneratedAnswer generated = generator.generate(
                    q.question(), q.lang(), evidence, system);

            // 幻觉率要四系统可比：核对依据统一取"该题召回的前 5 条"，
            // B0 虽未检索，也用同一份语料依据核对，衡量的是参数知识相对语料的偏离程度。
            List<EvidenceItem> basis = evidence.isEmpty() ? basisEvidence(q) : evidence;

            List<ClaimItem> claims = List.of();
            if (variant.check() && config.getBool("features.check", true)
                    && !generated.abstained() && !generated.answer().isBlank()) {
                try {
                    claims = checker.check(generated.answer(), basis);
                } catch (Exception e) {
                    log.warn("评测校验失败 qid={} label={}: {}", q.qid(), label, e.getMessage());
                }
            }

            boolean abstained = generated.abstained();
            if (variant.judge()) {
                double bestScore = evidence.isEmpty() ? 0 : evidence.get(0).score();
                // 支持率只在"确实做了校验"时才能作为弃权依据：
                // 校验关掉时 claims 为空，supportRatio 恒为 0，若不区分会把整组题全判成弃权，
                // 让"去校验"这个消融变体退化成"全弃权"，失去实验意义。
                boolean lowSupport = variant.check()
                        && !claims.isEmpty()
                        && supportRatio(claims) < config.getDouble("check.supportRatioMin", 0.5);
                // 阈值卡的是合成置信度，不是重排余弦本身：
                // bestScore 会被段落长度稀释（实测同一份语料 0.07~0.49），直接比 0.45
                // 会把"证据正确、断言 support"的题全判成弃权，误拒率虚高到 1.0。
                double compositeConfidence = 0.5 * bestScore + 0.5 * supportRatio(claims);
                boolean lowConfidence = compositeConfidence < config.getDouble("check.confidenceMin", 0.45);
                // 可答性采用语义分 + 查询要点覆盖率双门槛；跨语言时覆盖率为 null，不参与判定。
                double answerabilityMin = config.getDouble("check.answerabilityThreshold", 0.30);
                List<String> evidenceTexts = evidence.stream()
                        .flatMap(item -> java.util.stream.Stream.of(item.text(), item.translation()))
                        .toList();
                Double queryCoverage = Answerability.coverage(q.question(), evidenceTexts);
                double queryCoverageMin = config.getDouble("check.queryCoverageMin", 0.45);
                boolean offTopic = !evidence.isEmpty() && (bestScore < answerabilityMin
                        || queryCoverage != null && queryCoverage < queryCoverageMin);
                if (offTopic || lowConfidence || lowSupport) {
                    abstained = true;
                }
            }

            String answer = abstained ? ABSTAIN_TEXT : generated.answer();
            List<String> segIds = evidence.stream().map(EvidenceItem::segId).toList();
            double bestScore = evidence.isEmpty() ? 0 : evidence.get(0).score();
            double confidence = round3(0.5 * bestScore + 0.5 * supportRatio(claims));
            return new RunRecord(q.qid(), label, q.question(), answer, q.goldAnswer(),
                    q.answerable(), abstained, segIds, q.goldSegIds(), claims,
                    evidence, confidence, System.currentTimeMillis() - start, "");
        } catch (Exception e) {
            log.warn("评测单题失败 qid={} label={}: {}", q.qid(), label, e.getMessage());
            return new RunRecord(q.qid(), label, q.question(), ABSTAIN_TEXT, q.goldAnswer(),
                    q.answerable(), true, List.of(), q.goldSegIds(), List.of(),
                    List.of(), 0.0, System.currentTimeMillis() - start, e.getMessage());
        }
    }

    /** 召回（可选重排，可选噪声注入）→ 转成带编号的证据列表 */
    private List<EvidenceItem> buildEvidence(EvalQuestion q, Variant variant) {
        if (B0.equals(variant.system())) {
            return List.of();
        }
        int topK = config.getInt("retrieve.topK", 20);
        int keepN = config.getInt("rerank.keepN", 5);
        List<CandidateItem> candidates = retriever.retrieve(q.question(), topK);
        List<CandidateItem> kept;
        if (variant.rerank() && config.getBool("features.rerank", true)) {
            kept = reranker.rerank(q.question(), candidates).kept();
        } else {
            kept = candidates;
        }
        // 与 /api/ask 同一份归一与截断逻辑：重排开启时也要按 keepN 收口，
        // 否则同一套配置在页面上是 5 条、在评测里可能是 8 条，指标与演示对不上。
        kept = EvidenceAssembler.keepTopN(EvidenceAssembler.normalize(kept), keepN);
        if (variant.noiseRatio() > 0) {
            // 噪声插到最前，故意不重排：E3 要的就是"无关段落挤占前 5 条"的效果
            kept = mixNoise(kept, variant.noiseRatio());
        }
        return EvidenceAssembler.toEvidence(kept);
    }

    /** 无噪声的单语召回，供 B0 的幻觉率核对用 */
    private List<EvidenceItem> basisEvidence(EvalQuestion q) {
        int topK = config.getInt("retrieve.topK", 20);
        int keepN = config.getInt("rerank.keepN", 5);
        List<CandidateItem> candidates = retriever.retrieve(q.question(), topK);
        return EvidenceAssembler.toEvidence(
                EvidenceAssembler.keepTopN(EvidenceAssembler.normalize(candidates), keepN));
    }

    /**
     * 噪声注入：把与该题无关的段落插到证据列表最前面。
     * 这样"金标准段被挤出前 5 条"的机制与真实噪声一致，而不是简单地把分数调低。
     */
    private List<CandidateItem> mixNoise(List<CandidateItem> kept, double ratio) {
        if (kept.isEmpty()) {
            return kept;
        }
        int slots = (int) Math.ceil(ratio * kept.size());
        if (slots <= 0) {
            return kept;
        }
        Set<String> used = kept.stream().map(CandidateItem::segId).collect(java.util.stream.Collectors.toSet());
        List<CandidateItem> pool = retriever.retrieve(NOISE_QUERY, config.getInt("retrieve.topK", 20));
        List<CandidateItem> noise = pool.stream()
                .filter(c -> !used.contains(c.segId()))
                .limit(slots)
                .toList();
        List<CandidateItem> mixed = new ArrayList<>(noise);
        mixed.addAll(kept);
        return mixed;
    }

    private void logMetrics(String runId, String label, MetricsCalculator.Metrics m) {
        log.info("[{}] 题次={} label={} EM={} F1={} 要点覆盖={} 幻觉率={} Recall@5={} nDCG@5={} 误拒率={} P95={}ms",
                runId, m.samples(), label, m.em(), m.f1(), m.answerCoverage(), m.hallucinationRate(),
                m.recallAt5(), m.ndcgAt5(), m.falseRejectRate(), m.p95LatencyMs());
    }

    /** 置信度保留三位，避免导出里出现 0.5000000000000001 这类噪声 */
    static double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    static double supportRatio(List<ClaimItem> claims) {
        if (claims == null || claims.isEmpty()) {
            return 0.0;
        }
        long support = claims.stream().filter(c -> c.label() == ClaimLabel.SUPPORT).count();
        return (double) support / claims.size();
    }

    /** 供导出时按题号稳定排序 */
    public static List<RunRecord> sorted(List<RunRecord> records) {
        return records.stream()
                .sorted((a, b) -> {
                    int byQid = String.valueOf(a.qid()).compareTo(String.valueOf(b.qid()));
                    return byQid != 0 ? byQid : String.valueOf(a.system()).compareTo(String.valueOf(b.system()));
                })
                .filter(Objects::nonNull)
                .toList();
    }
}
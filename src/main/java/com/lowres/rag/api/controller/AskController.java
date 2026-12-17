package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.AskRequest;
import com.lowres.rag.api.dto.AskResponse;
import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimSpan;
import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.port.CheckerPort;
import com.lowres.rag.api.port.GeneratorPort;
import com.lowres.rag.api.port.RerankerPort;
import com.lowres.rag.api.port.RetrieverPort;
import com.lowres.rag.config.ConfigKeys;
import com.lowres.rag.config.RuntimeConfig;
import com.lowres.rag.service.eval.AnswerMetricsRecorder;
import com.lowres.rag.service.eval.EvalRunner;
import com.lowres.rag.service.eval.EvalViewBuilder;
import com.lowres.rag.service.gateway.EvidenceAssembler;
import com.lowres.rag.service.history.AskHistoryStore;
import jakarta.annotation.PreDestroy;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * POST /api/ask：问答主链路（检索→重排→生成→校验→弃权判定）。
 * <p>
 * 这是全系统唯一对外的问答入口，前端三栏（答案/证据/断言）的数据都来自本接口。
 * 降级原则：任一环节异常都不抛 500，而是标记 degraded 并尽量返回已有结果；
 * 连答案都产不出来时，返回弃权文案 —— 宁可说"依据不足"，不给看起来很像的错答案。
 */
@RestController
@RequestMapping("/api")
public class AskController {

    private static final Logger log = LoggerFactory.getLogger(AskController.class);

    private static final String ABSTAIN_ANSWER = "现有资料不足以回答该问题。";
    private static final String SYSTEM_B0 = "b0";

    private final RetrieverPort retriever;
    private final RerankerPort reranker;
    private final GeneratorPort generator;
    private final CheckerPort checker;
    private final RuntimeConfig config;
    private final AnswerMetricsRecorder metrics;
    private final AskHistoryStore history;

    /**
     * 超时预算执行器：把每个环节丢进线程池按剩余预算等待，
     * 超时即取消并降级。这样"10 秒"是真实截止时间，而不是事后统计。
     */
    private final ExecutorService budgetExecutor = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "ask-budget-" + THREAD_SEQ.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    });

    private static final AtomicInteger THREAD_SEQ = new AtomicInteger();

    public AskController(RetrieverPort retriever,
                         RerankerPort reranker,
                         GeneratorPort generator,
                         CheckerPort checker,
                         RuntimeConfig config,
                         AnswerMetricsRecorder metrics,
                         AskHistoryStore history) {
        this.retriever = retriever;
        this.reranker = reranker;
        this.generator = generator;
        this.checker = checker;
        this.config = config;
        this.metrics = metrics;
        this.history = history;
    }

    @PreDestroy
    void shutdown() {
        budgetExecutor.shutdownNow();
    }

    @PostMapping("/ask")
    public ApiResponse<AskResponse> ask(@Valid @RequestBody AskRequest request) {
        long start = System.currentTimeMillis();
        int timeoutSeconds = config.getInt("timeoutSeconds", 10);
        long deadline = start + timeoutSeconds * 1000L;
        boolean degraded = false;
        // 前端传 B0/B1/B2/ours（大写 B），内部一律小写
        String system = EvalRunner.normalizeSystem(request.system());
        boolean noRetrieval = SYSTEM_B0.equals(system);
        // 前端的 config 覆盖是扁平名（topK），内部按点号名（retrieve.topK）取，这里统一翻译
        Map<String, Object> overrides = ConfigKeys.normalize(request.config());

        // ① 检索 + ② 重排
        List<EvidenceItem> evidence = new ArrayList<>();
        if (!noRetrieval) {
            try {
                evidence = callWithBudget("检索与重排", deadline,
                        () -> buildEvidence(request.q(), overrides));
            } catch (Exception e) {
                log.warn("检索/重排失败或超时，已降级：{}", e.getMessage());
                degraded = true;
            }
        }
        double bestScore = evidence.isEmpty() ? 0.0 : evidence.get(0).score();

        // ③ 生成（lambda 只能捕获 effectively final 的局部变量，故先转存）
        final List<EvidenceItem> evidenceForGenerate = List.copyOf(evidence);
        GeneratorPort.GeneratedAnswer generated;
        try {
            generated = callWithBudget("生成", deadline,
                    () -> generator.generate(request.q(), request.lang(), evidenceForGenerate, system));
        } catch (Exception e) {
            log.warn("生成失败或超时，已降级：{}", e.getMessage());
            degraded = true;
            generated = new GeneratorPort.GeneratedAnswer("", List.of(), 0.0, true, true);
        }

        // ④ 校验（可开关）
        boolean checkEnabled = config.getBool("features.check", true);
        List<ClaimItem> claims = new ArrayList<>();
        if (checkEnabled && !generated.abstained() && !generated.answer().isBlank()) {
            final String answerToVerify = generated.answer();
            try {
                claims = callWithBudget("断言校验", deadline,
                        () -> checker.check(answerToVerify, evidenceForGenerate));
            } catch (Exception e) {
                log.warn("断言校验失败或超时，已降级：{}", e.getMessage());
                degraded = true;
            }
        }

        // ⑤ 置信度与弃权判定
        double supportRatio = supportRatio(claims);
        double confidence = round4(0.5 * bestScore + 0.5 * supportRatio);
        double confidenceMin = override(overrides, "check.confidenceMin",
                config.getDouble("check.confidenceMin", 0.45));
        double supportRatioMin = override(overrides, "check.supportRatioMin",
                config.getDouble("check.supportRatioMin", 0.5));

        boolean abstained;
        if (noRetrieval) {
            // B0 无检索，只认生成侧自己的弃权信号
            abstained = generated.abstained();
        } else {
            // 用合成置信度（相关度 + 支持比例）卡阈值，而不是直接拿 bestScore 卡：
            // bestScore 是重排余弦，会被段落长度稀释，与 confidenceMin 不是一个量纲，
            // 旧写法会把"证据相关但段落较长"的正确回答误判成弃权
            abstained = generated.abstained()
                    || evidence.isEmpty()
                    || confidence < confidenceMin
                    || (!claims.isEmpty() && supportRatio < supportRatioMin);
        }
        // 空答案一律按弃权处理：M3 可能只返回空串而不置 abstained 标志，
        // 若直接透传，前端会显示一个空白答案卡片，指标里也统计不到这次弃权
        abstained = abstained || generated.answer() == null || generated.answer().isBlank();

        String answer = abstained ? ABSTAIN_ANSWER : generated.answer();
        long latency = System.currentTimeMillis() - start;
        metrics.record(latency, abstained);

        // 弃权原因分级：按"先证据、再模型、再生成、再支持率、再置信度"的优先级给出唯一标签，
        // 便于前端在弃权卡片上分类展示，也便于评测统计各类弃权占比。
        String abstainReason = abstained ? classifyAbstainReason(evidence.isEmpty(),
                generated.abstained(),
                generated.answer() == null || generated.answer().isBlank(),
                supportRatio, supportRatioMin, confidence, confidenceMin) : null;

        // 角标文案：第 i 个对应 rank=i+1 的证据，前端 citations[rank-1] 直接用。
        // 只有被断言真正引用到的证据才给角标，其余位置留空串：
        // 数组长度保持不变，前端按 rank 取不会错位，同时避免"只引用①却列出①②③④"的假引用。
        List<String> citations = circledList(evidence.size());
        if (!claims.isEmpty()) {
            List<String> cited = claims.stream()
                    .map(ClaimItem::span)
                    .filter(span -> span != null && span.segId() != null && !span.segId().isBlank())
                    .map(ClaimSpan::segId)
                    .toList();
            if (!cited.isEmpty()) {
                for (int i = 0; i < evidence.size(); i++) {
                    if (!cited.contains(evidence.get(i).segId())) {
                        citations.set(i, "");
                    }
                }
            }
        }
        List<EvidenceItem> evidenceForHistory = List.copyOf(evidence);
        List<ClaimItem> claimsForHistory = List.copyOf(claims);
        history.append(request.q(), request.lang(), EvalViewBuilder.system(system), answer,
                confidence, abstained, latency, evidenceForHistory, claimsForHistory);

        return ApiResponse.ok(new AskResponse(
                answer, citations, evidence, claims, confidence, abstained, degraded, latency, abstainReason));
    }

    /** ①②③… 与证据条数同长，超过 20 条回退成数字序号 */
    static List<String> circledList(int count) {
        List<String> result = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            result.add(i <= CIRCLED.length ? String.valueOf(CIRCLED[i - 1]) : String.valueOf(i));
        }
        return result;
    }

    private static final char[] CIRCLED = "①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳".toCharArray();

    /**
     * 按剩余预算执行单个环节。
     * 预算耗尽或超时抛出 TimeoutException，由调用方标记 degraded；
     * 环节自身抛出的异常原样透出，便于区分"超时"和"模块故障"。
     */
    private <T> T callWithBudget(String stage, long deadline, Supplier<T> action) throws Exception {
        long remaining = deadline - System.currentTimeMillis();
        if (remaining <= 0) {
            throw new TimeoutException(stage + " 超出剩余预算");
        }
        Future<T> future = budgetExecutor.submit(action::get);
        try {
            return future.get(remaining, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new TimeoutException(stage + " 超时（剩余预算 " + remaining + "ms）");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            throw e;
        }
    }

    /** 召回 → 重排 → 归一 → 截断 → 转成带编号的证据列表 */
    private List<EvidenceItem> buildEvidence(String question, Map<String, Object> overrides) {
        int topK = (int) override(overrides, "retrieve.topK", config.getInt("retrieve.topK", 20));
        int keepN = (int) override(overrides, "rerank.keepN", config.getInt("rerank.keepN", 5));

        List<CandidateItem> candidates = retriever.retrieve(question, topK);
        List<CandidateItem> kept;
        if (config.getBool("features.rerank", true)) {
            kept = reranker.rerank(question, candidates).kept();
        } else {
            kept = candidates;
        }
        // 归一与截断都走 EvidenceAssembler：与评测链路同一份逻辑，
        // 保证页面上的证据条数和报告里的 Recall@5 依据是同一批段落。
        kept = EvidenceAssembler.keepTopN(EvidenceAssembler.normalize(kept), keepN);
        return EvidenceAssembler.toEvidence(kept);
    }

    private double supportRatio(List<ClaimItem> claims) {
        if (claims.isEmpty()) {
            return 0.0;
        }
        long support = claims.stream()
                .filter(c -> c.label() == com.lowres.rag.api.dto.ClaimLabel.SUPPORT)
                .count();
        return (double) support / claims.size();
    }

    /**
     * 弃权原因分级标签，按"证据 → 模型 → 生成 → 支持率 → 置信度"的优先级取首个命中项。
     * 同一轮弃权只返回一个主标签，避免前端与评测重复归因。
     */
    private String classifyAbstainReason(boolean evidenceEmpty, boolean modelAbstained,
                                         boolean answerBlank, double supportRatio,
                                         double supportRatioMin, double confidence,
                                         double confidenceMin) {
        if (evidenceEmpty) {
            return "未检索到相关证据";
        }
        if (modelAbstained) {
            return "模型侧判定问题不可答";
        }
        if (answerBlank) {
            return "生成内容为空";
        }
        if (supportRatio < supportRatioMin) {
            return "证据对答案的支持率不足";
        }
        if (confidence < confidenceMin) {
            return "综合置信度低于阈值";
        }
        return "模型侧弃权";
    }

    /** 请求级临时覆盖：只影响本次问答，不落盘、不影响全局配置 */
    private double override(Map<String, Object> overrides, String key, double fallback) {
        Object value = overrides.get(key);
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        if (value instanceof String s) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
package com.lowres.rag.service.rerank;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 对比式打分与重排：
 *  - 单阈值：score >= thr 全留；不足则按分数顺序补至 keepN（只补 >0 的候选，0 分噪声不补）
 *  - 双阈值：>=tHigh 全留；tLow~tHigh 之间最多 2 条；<tLow 丢弃；最终 1~keepN 条
 *  - 空输入返回空；异常 / 超时降级为原始顺序并标记 degraded
 */
@SuppressWarnings("unused")
public class ContrastiveScorer {

    public static final double DEFAULT_THRESHOLD = 0.45;
    public static final int DEFAULT_KEEP_N = 5;

    private final BilingualEncoder encoder;
    private final double threshold;
    private final int keepN;
    private final double[] dualThreshold;   // [low, high] 或 null
    private final int timeoutMs;

    public ContrastiveScorer() {
        this(new BilingualEncoder(), DEFAULT_THRESHOLD, DEFAULT_KEEP_N, null, 3000);
    }

    public ContrastiveScorer(BilingualEncoder encoder, double threshold, int keepN, double[] dualThreshold, int timeoutMs) {
        this.encoder = Objects.requireNonNullElse(encoder, new BilingualEncoder());
        this.threshold = threshold;
        this.keepN = keepN;
        this.dualThreshold = dualThreshold;
        this.timeoutMs = timeoutMs;
    }

    /** 打分，返回与 candidates 等长的 score 数组 */
    public float[] score(String query, List<String> candidates) {
        if (candidates == null || candidates.isEmpty()) return new float[0];
        if (query == null) query = "";
        float[][] sim = encoder.similarity(Collections.singletonList(query), candidates, timeoutMs);
        return Arrays.copyOf(sim[0], candidates.size());
    }

    /** 重排结果 */
    public static class RerankResult {
        public List<Integer> keptIdx;       // 保留的候选下标，按分数降序
        public List<Float> scores;
        public double threshold;
        public boolean degraded;
    }

    public RerankResult rerank(String query, List<String> candidates) {
        return rerank(query, candidates, this.threshold, this.dualThreshold, this.keepN);
    }

    /**
     * 按调用方给定的阈值重排。
     *
     * <p>阈值/保留条数做成入参而不是只读构造时的值，重排口才能按运行期配置（GET/PUT /api/config）
     * 实时调整；{@code dual == null} 或长度不为 2 时按单阈值 {@code single} 处理。</p>
     */
    public RerankResult rerank(String query, List<String> candidates, double single, double[] dual, int keepN) {
        int keep = Math.max(1, keepN);
        boolean dualMode = dual != null && dual.length == 2;
        RerankResult res = new RerankResult();
        // 双阈值对外只暴露"必须留下"的高阈值，避免前端把 tLow 误当保留线
        res.threshold = dualMode ? Math.max(dual[0], dual[1]) : single;
        res.degraded = false;
        res.keptIdx = new ArrayList<>();
        res.scores = new ArrayList<>();

        if (candidates == null || candidates.isEmpty()) return res;

        float[] scores;
        try {
            scores = score(query, candidates);
        } catch (Exception e) {
            res.degraded = true;
            int take = Math.min(keep, candidates.size());
            for (int i = 0; i < take; i++) {
                res.keptIdx.add(i);
                res.scores.add(0f);
            }
            return res;
        }

        Integer[] order = new Integer[candidates.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Float.compare(scores[b], scores[a]));

        List<Integer> kept;
        if (dualMode) {
            // 顺序写反只会让"中间档"永不命中，这里统一纠正
            double tLow = Math.min(dual[0], dual[1]);
            double tHigh = Math.max(dual[0], dual[1]);
            List<Integer> high = new ArrayList<>();
            List<Integer> mid = new ArrayList<>();
            for (int i : order) {
                float s = scores[i];
                if (s >= tHigh) high.add(i);
                else if (s >= tLow) mid.add(i);
                else break;
            }
            kept = new ArrayList<>(high);
            for (int k = 0; k < Math.min(2, mid.size()); k++) kept.add(mid.get(k));
            if (kept.isEmpty()) kept.add(order[0]);
            if (kept.size() > keep) kept = new ArrayList<>(kept.subList(0, keep));
        } else {
            kept = new ArrayList<>();
            for (int i : order) if (scores[i] >= single) kept.add(i);
            if (kept.isEmpty()) kept.add(order[0]);
            // 只补真正有正向相似度的候选：把 0 分噪声补进证据等于让"过滤低质量结果"失效
            if (kept.size() < Math.min(keep, candidates.size())) {
                for (int i : order) {
                    if (scores[i] <= 0f) continue;
                    if (!kept.contains(i)) kept.add(i);
                    if (kept.size() >= keep) break;
                }
            }
        }

        kept.sort((a, b) -> Float.compare(scores[b], scores[a]));
        res.keptIdx = kept;
        for (int i : kept) res.scores.add(scores[i]);
        res.degraded = encoder.isFallback();
        return res;
    }

    public boolean isDegraded() {
        return encoder.isFallback();
    }
}

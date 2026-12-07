package com.lowres.rag.service.eval;

import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimLabel;
import com.lowres.rag.api.dto.MetricRow;
import com.lowres.rag.service.eval.model.RunRecord;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 七项指标：EM、F1、幻觉率、Recall@5、nDCG@5、误拒率、P95 延迟。
 * <p>
 * 口径边界（与 docs/接口契约.md 的指标定义一一对应）：
 * <ul>
 *   <li>EM / F1 / Recall@5 / nDCG@5 只在<b>可答题</b>上算，弃权计为错误，不剔除；</li>
 *   <li>幻觉率只在<b>已作答</b>（未弃权且有断言）的题上算，弃权题不参与分母；</li>
 *   <li>误拒率 = 可答题中被判弃权的比例；</li>
 *   <li>P95 延迟统计全部题次，含异常题；</li>
 *   <li>空答案、空断言、空金标准段均返回 0 而不是 NaN。</li>
 * </ul>
 */
@Component
public class MetricsCalculator {

    public static final int K = 5;

    /**
     * 单系统指标快照
     *
     * @param em               完全匹配率
     * @param f1               字符级 F1
     * @param hallucinationRate 幻觉率（矛盾 + 无据占全部断言的比例）
     * @param recallAt5        金标准段落在前 5 条中的比例
     * @param ndcgAt5          前 5 条折损增益
     * @param falseRejectRate  误拒率
     * @param p95LatencyMs     95 分位单题延迟
     * @param samples          参与统计的题次
     */
    public record Metrics(
            double em,
            double f1,
            double hallucinationRate,
            double recallAt5,
            double ndcgAt5,
            double falseRejectRate,
            double p95LatencyMs,
            int samples
    ) {
    }

    public Metrics compute(List<RunRecord> records) {
        if (records == null || records.isEmpty()) {
            return new Metrics(0, 0, 0, 0, 0, 0, 0, 0);
        }
        List<RunRecord> usable = records.stream().filter(r -> !r.failed()).toList();
        List<RunRecord> answerable = usable.stream().filter(RunRecord::answerable).toList();
        List<RunRecord> answered = usable.stream().filter(r -> !r.abstained()).toList();

        double em = average(answerable, r -> r.abstained() ? 0.0
                : (normalize(r.answer()).equals(normalize(r.goldAnswer())) ? 1.0 : 0.0));

        double f1 = average(answerable, r -> r.abstained() ? 0.0
                : charF1(r.answer(), r.goldAnswer()));

        double hallucination = average(
                answered.stream().filter(r -> !r.claims().isEmpty()).toList(),
                this::claimErrorRatio);

        double recall = average(
                answerable.stream().filter(r -> !r.goldSegIds().isEmpty()).toList(),
                r -> recallAtK(r.evidenceSegIds(), r.goldSegIds(), K));

        double ndcg = average(
                answerable.stream().filter(r -> !r.goldSegIds().isEmpty()).toList(),
                r -> ndcgAtK(r.evidenceSegIds(), r.goldSegIds(), K));

        long abstainedAnswerable = answerable.stream().filter(RunRecord::abstained).count();
        double falseReject = answerable.isEmpty() ? 0.0 : (double) abstainedAnswerable / answerable.size();

        double p95 = p95(usable.stream().map(RunRecord::latencyMs).toList());

        return new Metrics(
                round4(em), round4(f1), round4(hallucination),
                round4(recall), round4(ndcg), round4(falseReject),
                round1(p95), usable.size()
        );
    }

    /** 扁平成四系统 × 七指标的表格行，前端与导出共用 */
    public List<MetricRow> toRows(Map<String, Metrics> bySystem) {
        List<MetricRow> rows = new ArrayList<>();
        bySystem.forEach((system, m) -> {
            rows.add(new MetricRow(system, "em", m.em()));
            rows.add(new MetricRow(system, "f1", m.f1()));
            rows.add(new MetricRow(system, "hallucinationRate", m.hallucinationRate()));
            rows.add(new MetricRow(system, "recallAt5", m.recallAt5()));
            rows.add(new MetricRow(system, "ndcgAt5", m.ndcgAt5()));
            rows.add(new MetricRow(system, "falseRejectRate", m.falseRejectRate()));
            rows.add(new MetricRow(system, "p95LatencyMs", m.p95LatencyMs()));
        });
        return rows;
    }

    // ===== 单项算法 =====

    /** 幻觉率：矛盾与无据断言占全部断言的比例 */
    double claimErrorRatio(RunRecord record) {
        List<ClaimItem> claims = record.claims();
        if (claims.isEmpty()) {
            return 0.0;
        }
        long bad = claims.stream()
                .filter(c -> c.label() == ClaimLabel.CONTRADICT || c.label() == ClaimLabel.UNSUPPORTED)
                .count();
        return (double) bad / claims.size();
    }

    /** Recall@k：金标准段号被前 k 条证据覆盖的比例 */
    double recallAtK(List<String> evidence, List<String> gold, int k) {
        if (gold.isEmpty()) {
            return 0.0;
        }
        TreeSet<String> top = new TreeSet<>(evidence.subList(0, Math.min(k, evidence.size())));
        long hit = gold.stream().filter(top::contains).count();
        return (double) hit / gold.size();
    }

    /** nDCG@k：二值相关性，按证据顺序折损 */
    double ndcgAtK(List<String> evidence, List<String> gold, int k) {
        if (gold.isEmpty()) {
            return 0.0;
        }
        double dcg = 0.0;
        int limit = Math.min(k, evidence.size());
        for (int i = 0; i < limit; i++) {
            if (gold.contains(evidence.get(i))) {
                dcg += 1.0 / (Math.log(i + 2) / Math.log(2));
            }
        }
        double idcg = 0.0;
        int ideal = Math.min(k, gold.size());
        for (int i = 0; i < ideal; i++) {
            idcg += 1.0 / (Math.log(i + 2) / Math.log(2));
        }
        return idcg == 0 ? 0.0 : Math.min(1.0, dcg / idcg);
    }

    /** 字符级 F1：中文按单字切分，去标点与空白 */
    double charF1(String answer, String gold) {
        String a = normalize(answer);
        String g = normalize(gold);
        if (a.isEmpty() || g.isEmpty()) {
            return 0.0;
        }
        Map<Character, Integer> goldCount = new HashMap<>();
        for (char c : g.toCharArray()) {
            goldCount.merge(c, 1, Integer::sum);
        }
        int overlap = 0;
        for (char c : a.toCharArray()) {
            Integer left = goldCount.get(c);
            if (left != null && left > 0) {
                overlap++;
                goldCount.put(c, left - 1);
            }
        }
        if (overlap == 0) {
            return 0.0;
        }
        double precision = (double) overlap / a.length();
        double recall = (double) overlap / g.length();
        return 2 * precision * recall / (precision + recall);
    }

    /** P95：升序后取 95 分位，n=1 时返回该值 */
    double p95(List<Long> latencies) {
        if (latencies.isEmpty()) {
            return 0.0;
        }
        List<Long> sorted = latencies.stream().sorted(Comparator.naturalOrder()).toList();
        int index = (int) Math.ceil(0.95 * sorted.size()) - 1;
        index = Math.max(0, Math.min(sorted.size() - 1, index));
        return sorted.get(index);
    }

    /** 只保留汉字、字母、数字 */
    String normalize(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    private double average(List<RunRecord> records, java.util.function.ToDoubleFunction<RunRecord> mapper) {
        if (records.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (RunRecord record : records) {
            sum += mapper.applyAsDouble(record);
        }
        return sum / records.size();
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
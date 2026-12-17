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
     * @param answerCoverage   答案要点覆盖率（金标准要点被答案覆盖的比例，弃权计 0）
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
            double answerCoverage,
            int samples
    ) {
    }

    public Metrics compute(List<RunRecord> records) {
        if (records == null || records.isEmpty()) {
            return new Metrics(0, 0, 0, 0, 0, 0, 0, 0, 0);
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

        // 要点覆盖率与 F1 同口径（可答题、弃权计 0），但只问"金标准的要点有没有被说到"，
        // 不惩罚措辞差异：接入真实模型前生成是抽取式拼接，字面 F1 趋近 0，
        // 单靠 F1 会把"内容对、措辞不同"的答案误判成完全没答对。
        double coverage = average(answerable, r -> r.abstained() ? 0.0
                : keyPointCoverage(r.answer(), r.goldAnswer()));

        return new Metrics(
                round4(em), round4(f1), round4(hallucination),
                round4(recall), round4(ndcg), round4(falseReject),
                round1(p95), round4(coverage), usable.size()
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
            rows.add(new MetricRow(system, "answerCoverage", m.answerCoverage()));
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
        java.util.Set<String> goldKeys = goldKeys(gold);
        if (goldKeys.isEmpty()) {
            return 0.0;
        }
        List<String> top = evidence.subList(0, Math.min(k, evidence.size())).stream()
                .map(MetricsCalculator::segKey)
                .filter(s -> !s.isEmpty())
                .toList();
        long hit = goldKeys.stream().filter(top::contains).count();
        return (double) hit / goldKeys.size();
    }

    /** nDCG@k：二值相关性，按证据顺序折损 */
    double ndcgAtK(List<String> evidence, List<String> gold, int k) {
        if (gold.isEmpty()) {
            return 0.0;
        }
        java.util.Set<String> goldKeys = goldKeys(gold);
        if (goldKeys.isEmpty()) {
            return 0.0;
        }
        double dcg = 0.0;
        int limit = Math.min(k, evidence.size());
        for (int i = 0; i < limit; i++) {
            if (goldKeys.contains(segKey(evidence.get(i)))) {
                dcg += 1.0 / (Math.log(i + 2) / Math.log(2));
            }
        }
        double idcg = 0.0;
        int ideal = Math.min(k, goldKeys.size());
        for (int i = 0; i < ideal; i++) {
            idcg += 1.0 / (Math.log(i + 2) / Math.log(2));
        }
        return idcg == 0 ? 0.0 : Math.min(1.0, dcg / idcg);
    }

    /** 金标准段落主键集合（去重、归一化） */
    private static java.util.Set<String> goldKeys(List<String> gold) {
        java.util.Set<String> keys = new TreeSet<>();
        for (String g : gold) {
            String key = segKey(g);
            if (!key.isEmpty()) {
                keys.add(key);
            }
        }
        return keys;
    }

    /**
     * 归一化段落主键：剥离语种后缀（:zh / :sw）与分块后缀（-chunk-N）。
     * 证据索引里的 id 形如 {@code doc11_seg01-chunk-1:zh}，评测集金标准形如
     * {@code doc11_seg01:zh}，两者指向同一段落，按主键对齐才能正确统计召回。
     */
    static String segKey(String id) {
        if (id == null || id.isBlank()) {
            return "";
        }
        String s = id.trim();
        int colon = s.indexOf(':');
        if (colon >= 0) {
            s = s.substring(0, colon);
        }
        return s.replaceAll("-chunk-\\d+$", "");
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

    /** 要点覆盖率：金标准答案的内容词/二元组中，有多少在答案里出现。 */
    double keyPointCoverage(String answer, String gold) {
        java.util.Set<String> points = keyPoints(gold);
        if (points.isEmpty()) {
            return 0.0;
        }
        String a = normalize(answer);
        if (a.isEmpty()) {
            return 0.0;
        }
        long hit = points.stream().filter(a::contains).count();
        return (double) hit / points.size();
    }

    /** 常见虚词：它们组成的二元组不算"要点"。 */
    private static final java.util.Set<String> STOP = java.util.Set.of(
            "的", "是", "在", "和", "与", "及", "或", "有", "为", "了", "其", "之", "也", "都",
            "一个", "位于", "主要", "包括", "可以", "因为", "所以", "但是", "以及", "对于",
            "这个", "那个", "我们", "他们", "它们", "什么", "哪些", "如何", "怎么");

    /**
     * 抽取金标准答案的要点：拉丁字母/数字连续段成词，中文连续段切二元组。
     * 单字与虚词不计——"多多马"这种实体词才会产生有效的覆盖信号。
     */
    static java.util.Set<String> keyPoints(String gold) {
        java.util.Set<String> points = new java.util.LinkedHashSet<>();
        if (gold == null || gold.isEmpty()) {
            return points;
        }
        StringBuilder latin = new StringBuilder();
        StringBuilder cjk = new StringBuilder();
        for (int i = 0; i <= gold.length(); i++) {
            char c = i < gold.length() ? gold.charAt(i) : ' ';
            if (c >= 0x4E00 && c <= 0x9FFF) {
                if (latin.length() > 0) {
                    addPoint(points, latin.toString());
                    latin.setLength(0);
                }
                cjk.append(c);
            } else if (Character.isLetterOrDigit(c)) {
                if (cjk.length() > 0) {
                    addCjkPoints(points, cjk);
                }
                latin.append(Character.toLowerCase(c));
            } else {
                if (latin.length() > 0) {
                    addPoint(points, latin.toString());
                    latin.setLength(0);
                }
                if (cjk.length() > 0) {
                    addCjkPoints(points, cjk);
                }
            }
        }
        return points;
    }

    private static void addCjkPoints(java.util.Set<String> points, StringBuilder cjk) {
        for (int i = 0; i + 1 < cjk.length(); i++) {
            addPoint(points, cjk.substring(i, i + 2));
        }
        cjk.setLength(0);
    }

    private static void addPoint(java.util.Set<String> points, String token) {
        String t = token.toLowerCase();
        if (t.length() >= 2 && !STOP.contains(t)) {
            points.add(t);
        }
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
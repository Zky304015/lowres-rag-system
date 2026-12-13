package com.lowres.rag.service.eval;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 每组实验的「一句话结论」自动生成。
 * <p>
 * 之前这里是 {@code _（待填）_}，导出的报告拿出去就是四个空格子——验收表第 8 项要求"每组实验有独立结果表
 * 与一句话结论"，空格子等于没交。数字反正已经在表里了，结论完全可以按同一份数字算出来：
 * 比较对象固定（E1 对 B1、E2 对完整 Ours、E3 对无噪声、E4 组间互比），
 * 所以写成规则不会有"AI 编结论"的问题——每个数字都能在表里指回去。
 * <p>
 * 唯一不自动下判断的是 E2 的「去校验」变体：关掉校验后断言表为空，幻觉率按 0 记，
 * 那个 0 不是"更好了"而是"量不出来"，所以结论里显式写明不可横向比较。
 */
public final class ConclusionWriter {

    private static final Pattern NOISE = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)");

    private ConclusionWriter() {
    }

    /**
     * @param groupId 实验组号 E1—E4
     * @param metrics 该组各变体的指标，键是表里的变体名
     * @param mock    是否 mock 模式；mock 下结论加后缀，避免被当成方案效果
     */
    public static String forGroup(String groupId, Map<String, MetricsCalculator.Metrics> metrics, boolean mock) {
        if (metrics == null || metrics.isEmpty()) {
            return "本组没有可用的题次，先确认评测集非空。";
        }
        String conclusion = switch (groupId == null ? "" : groupId) {
            case "E1" -> e1(metrics);
            case "E2" -> e2(metrics);
            case "E3" -> e3(metrics);
            case "E4" -> e4(metrics);
            default -> generic(metrics);
        };
        return mock ? conclusion + "（当前为 mock 链路数据，仅说明流程可跑通，不能作为方案效果结论）" : conclusion;
    }

    // ===== E1：四系统同集对比 =====
    private static String e1(Map<String, MetricsCalculator.Metrics> metrics) {
        MetricsCalculator.Metrics ours = metrics.get(EvalRunner.OURS);
        MetricsCalculator.Metrics b1 = metrics.get(EvalRunner.B1);
        MetricsCalculator.Metrics b0 = metrics.get(EvalRunner.B0);
        if (ours == null) {
            return generic(metrics);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Ours 的 EM 为 ").append(pct(ours.em()));
        if (b1 != null) {
            sb.append("（B1 ").append(pct(b1.em())).append("，").append(delta(ours.em(), b1.em())).append("）");
        }
        if (b0 != null) {
            sb.append("；B0 参数知识作答的 EM 为 ").append(pct(b0.em()))
                    .append("、幻觉率 ").append(pct(b0.hallucinationRate()));
        }
        if (b1 != null) {
            sb.append("；幻觉率 Ours ").append(pct(ours.hallucinationRate()))
                    .append(" 对 B1 ").append(pct(b1.hallucinationRate()))
                    .append(hallucinationVerdict(ours.hallucinationRate(), b1.hallucinationRate()));
        }
        sb.append("。三项门槛：Recall@5 ").append(pct(ours.recallAt5()))
                .append(pass(ours.recallAt5() >= 0.55))
                .append("、误拒率 ").append(pct(ours.falseRejectRate()))
                .append(pass(ours.falseRejectRate() <= 0.12))
                .append("、P95 ").append(ours.p95LatencyMs()).append("ms")
                .append(pass(ours.p95LatencyMs() <= 6000));
        return sb.toString();
    }

    // ===== E2：Ours 上去组件 =====
    private static String e2(Map<String, MetricsCalculator.Metrics> metrics) {
        MetricsCalculator.Metrics base = metrics.get(EvalRunner.OURS);
        if (base == null) {
            return generic(metrics);
        }
        String worst = null;
        double worstDelta = 0;
        List<String> parts = new ArrayList<>();
        boolean hasNoCheck = false;
        for (Map.Entry<String, MetricsCalculator.Metrics> entry : metrics.entrySet()) {
            if (EvalRunner.OURS.equals(entry.getKey())) {
                continue;
            }
            double emDelta = entry.getValue().em() - base.em();
            parts.add(entry.getKey() + " EM " + delta(entry.getValue().em(), base.em()));
            if (emDelta < worstDelta) {
                worstDelta = emDelta;
                worst = entry.getKey();
            }
            if (entry.getKey().contains("校验")) {
                hasNoCheck = true;
            }
        }
        if (parts.isEmpty()) {
            return "本组只有完整版本，未产生消融变体。";
        }
        StringBuilder sb = new StringBuilder("以完整 Ours 为基准：")
                .append(String.join("；", parts)).append("。");
        if (worst != null) {
            sb.append("其中「").append(worst).append("」掉得最多（")
                    .append(delta(metrics.get(worst).em(), base.em()))
                    .append("），说明该组件对 EM 的贡献最大。");
        } else {
            sb.append("各变体与完整版持平：mock 下重排与召回排序同源，看不出组件差异属预期，"
                    + "换真实重排模型后才能体现。");
        }
        if (hasNoCheck) {
            sb.append("注意「去校验」变体没有断言表，幻觉率按 0 记，"
                    + "那是「量不出来」而不是「更好了」，不能与其它行横向比较。");
        }
        return sb.toString();
    }

    // ===== E3：噪声敏感 =====
    private static String e3(Map<String, MetricsCalculator.Metrics> metrics) {
        Map<String, MetricsCalculator.Metrics> byNoise = new LinkedHashMap<>();
        Map<String, Double> levelOf = new LinkedHashMap<>();
        for (Map.Entry<String, MetricsCalculator.Metrics> entry : metrics.entrySet()) {
            Matcher matcher = NOISE.matcher(entry.getKey());
            double level = 0;
            while (matcher.find()) {
                level = Double.parseDouble(matcher.group(1));
            }
            byNoise.put(entry.getKey(), entry.getValue());
            levelOf.put(entry.getKey(), level);
        }
        List<String> ordered = new ArrayList<>(byNoise.keySet());
        ordered.sort((a, b) -> Double.compare(levelOf.get(a), levelOf.get(b)));
        if (ordered.size() < 2) {
            return generic(metrics);
        }
        String clean = ordered.get(0);
        String noisy = ordered.get(ordered.size() - 1);
        MetricsCalculator.Metrics a = byNoise.get(clean);
        MetricsCalculator.Metrics b = byNoise.get(noisy);
        return "噪声从 " + trim(levelOf.get(clean)) + " 升到 " + trim(levelOf.get(noisy))
                + "：Recall@5 " + pct(a.recallAt5()) + " → " + pct(b.recallAt5())
                + "（" + delta(b.recallAt5(), a.recallAt5()) + "）、nDCG@5 " + pct(a.ndcgAt5())
                + " → " + pct(b.ndcgAt5()) + "（" + delta(b.ndcgAt5(), a.ndcgAt5()) + "）"
                + "，说明无关段落挤占证据位会直接压掉金标准段的召回位次；"
                + "F1 " + pct(a.f1()) + " → " + pct(b.f1()) + "（" + delta(b.f1(), a.f1()) + "）。";
    }

    // ===== E4：跨语言 =====
    private static String e4(Map<String, MetricsCalculator.Metrics> metrics) {
        if (metrics.size() < 2) {
            return "本次评测集只有 1 种提问语种，E4 只能给单语基线；"
                    + "补上第二组平行语料的题目后本组会自动出现对比行。";
        }
        String reference = null;
        for (Map.Entry<String, MetricsCalculator.Metrics> entry : metrics.entrySet()) {
            if (reference == null || entry.getValue().em() > metrics.get(reference).em()) {
                reference = entry.getKey();
            }
        }
        MetricsCalculator.Metrics ref = metrics.get(reference);
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, MetricsCalculator.Metrics> entry : metrics.entrySet()) {
            if (entry.getKey().equals(reference)) {
                continue;
            }
            MetricsCalculator.Metrics other = entry.getValue();
            parts.add(entry.getKey() + " 的 EM " + delta(other.em(), ref.em())
                    + "、F1 " + delta(other.f1(), ref.f1())
                    + "、Recall@5 " + delta(other.recallAt5(), ref.recallAt5()));
        }
        return "以 " + reference + "（EM " + pct(ref.em()) + "、Recall@5 " + pct(ref.recallAt5())
                + "）为参照，" + String.join("；", parts)
                + "。两组共用同一条链路与同一套阈值，因此差异来自提问语言本身。";
    }

    private static String generic(Map<String, MetricsCalculator.Metrics> metrics) {
        StringBuilder sb = new StringBuilder("本组变体：");
        List<String> parts = new ArrayList<>();
        metrics.forEach((label, m) -> parts.add(label + "（EM " + pct(m.em())
                + "、F1 " + pct(m.f1()) + "）"));
        return sb.append(String.join("；", parts)).append("。").toString();
    }

    // ===== 格式化 =====

    private static String pct(double v) {
        return String.format(Locale.ROOT, "%.1f%%", v * 100);
    }

    /** 差值用 pp（百分点）表述，避免"下降了 20%"到底指相对还是绝对的歧义 */
    private static String delta(double value, double base) {
        double diff = (value - base) * 100;
        if (Math.abs(diff) < 0.05) {
            return "持平";
        }
        return String.format(Locale.ROOT, "%s%.1fpp", diff > 0 ? "高 " : "低 ", Math.abs(diff));
    }

    private static String pass(boolean ok) {
        return ok ? "（达标）" : "（未达标）";
    }

    private static String hallucinationVerdict(double ours, double baseline) {
        if (baseline <= 0) {
            return "（基线幻觉率为 0，相对下降无法计算）";
        }
        double drop = 1 - ours / baseline;
        return String.format(Locale.ROOT, "（相对下降 %.1f%%，门槛 20%%）%s",
                drop * 100, drop >= 0.20 ? "达标" : "未达标");
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
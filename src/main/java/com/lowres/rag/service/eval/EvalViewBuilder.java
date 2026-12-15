package com.lowres.rag.service.eval;

import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.CompareDataset;
import com.lowres.rag.api.dto.MetricRow;
import com.lowres.rag.api.dto.QuestionDetail;
import com.lowres.rag.service.eval.model.EvalReport;
import com.lowres.rag.service.eval.model.RunRecord;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 把内部评测结果转成前端能直接吃的视图。
 * <p>
 * 两个差异点在这里收敛，其余层保持内部口径不动：
 * <ol>
 *   <li>系统标识 b0/b1/b2 → B0/B1/B2（前端 SystemKey 是大写 B）；</li>
 *   <li>指标键 em/f1/hallucinationRate… → 展示名 EM/F1/幻觉率…（前端按展示名做表格行和雷达轴）。</li>
 * </ol>
 * 导出用的 CSV 仍写内部键，避免破坏 metrics.py 的交叉校验。
 */
@Component
public class EvalViewBuilder {

    private final MetricsCalculator calculator;

    public EvalViewBuilder(MetricsCalculator calculator) {
        this.calculator = calculator;
    }

    /** 系统标识转前端口径 */
    public static String system(String raw) {
        if (raw == null) {
            return "ours";
        }
        return switch (raw.trim().toLowerCase()) {
            case "b0" -> "B0";
            case "b1" -> "B1";
            case "b2" -> "B2";
            default -> "ours";
        };
    }

    /** 指标键转展示名 */
    public static String metric(String raw) {
        if (raw == null) {
            return "";
        }
        return switch (raw) {
            case "em" -> "EM";
            case "f1" -> "F1";
            case "hallucinationRate" -> "幻觉率";
            case "recallAt5" -> "Recall@5";
            case "ndcgAt5" -> "NDCG@5";
            case "falseRejectRate" -> "误拒率";
            case "p95LatencyMs" -> "P95延迟";
            case "answerCoverage" -> "要点覆盖率";
            default -> raw;
        };
    }

    /** 内部指标行转展示行 */
    public List<MetricRow> displayRows(List<MetricRow> raw) {
        List<MetricRow> rows = new ArrayList<>();
        if (raw == null) {
            return rows;
        }
        for (MetricRow row : raw) {
            rows.add(new MetricRow(system(row.system()), metric(row.metric()), row.value()));
        }
        return rows;
    }

    /** 由评测报告构造对比数据集 */
    public CompareDataset compare(EvalReport report) {
        if (report == null) {
            return new CompareDataset("", 0, List.of(), List.of());
        }
        Set<String> qids = new LinkedHashSet<>();
        List<QuestionDetail> questions = new ArrayList<>();
        for (RunRecord record : EvalRunner.sorted(report.records())) {
            qids.add(record.qid());
            questions.add(toDetail(record));
        }
        return new CompareDataset(report.setId(), qids.size(), displayRows(report.rows()), questions);
    }

    private QuestionDetail toDetail(RunRecord record) {
        List<ClaimItem> claims = record.claims();
        List<MetricRow> rows = new ArrayList<>();
        String sys = system(record.system());
        double em = record.abstained() ? 0.0
                : (calculator.normalize(record.answer()).equals(calculator.normalize(record.goldAnswer())) ? 1.0 : 0.0);
        double f1 = record.abstained() ? 0.0
                : calculator.charF1(record.answer(), record.goldAnswer());
        rows.add(new MetricRow(sys, "EM", em));
        rows.add(new MetricRow(sys, "F1", Math.round(f1 * 10000.0) / 10000.0));
        return new QuestionDetail(
                record.qid(), record.question(), sys, record.answer(),
                record.evidence(), claims, rows, record.abstained(), record.latencyMs());
    }
}
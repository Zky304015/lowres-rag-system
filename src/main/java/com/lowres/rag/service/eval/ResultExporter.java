package com.lowres.rag.service.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimLabel;
import com.lowres.rag.config.AppProperties;
import com.lowres.rag.config.RuntimeConfig;
import com.lowres.rag.service.eval.model.EvalReport;
import com.lowres.rag.service.eval.model.ExperimentGroup;
import com.lowres.rag.service.eval.model.ExperimentReport;
import com.lowres.rag.service.eval.model.RunRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 结果导出。报告里的每个数字都能指回这里的某个文件。
 * <p>
 * E1 主对比产出：
 * <ul>
 *   <li>{@code metrics_<runId>.json}：指标原始值，看板与图表数据源；</li>
 *   <li>{@code results_<runId>.csv}：逐题明细，用于错例复盘；</li>
 *   <li>{@code summary_<runId>.md}：汇总表 + 验收门槛对照，可直接贴进课程报告；</li>
 *   <li>{@code manifest_<runId>.json}：配置快照与环境信息，保证结果可复现。</li>
 * </ul>
 * 四组实验（E1—E4）另出 {@code experiments_<runId>.md} 与 {@code experiments_<runId>.json}。
 */
@Component
public class ResultExporter {

    private static final Logger log = LoggerFactory.getLogger(ResultExporter.class);

    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private final ObjectMapper mapper;
    private final AppProperties props;
    private final RuntimeConfig runtimeConfig;

    public ResultExporter(ObjectMapper mapper, AppProperties props, RuntimeConfig runtimeConfig) {
        this.mapper = mapper;
        this.props = props;
        this.runtimeConfig = runtimeConfig;
    }

    // ===== E1 主对比 =====

    /** 导出到 app.paths.reports，返回目录 */
    public Path export(EvalReport report) {
        Path dir = Path.of(props.getPaths().getReports());
        try {
            Files.createDirectories(dir);
            writeMetrics(dir, report);
            writeCsv(dir, report.runId(), report.records());
            writeSummary(dir, report);
            writeManifest(dir, report.runId(), "compare", report.setId(),
                    report.metrics().keySet().stream().toList(),
                    report.startedAt(), report.finishedAt());
            log.info("评测结果已导出：{}", dir.toAbsolutePath());
        } catch (IOException e) {
            log.error("导出评测结果失败", e);
            throw new IllegalStateException("导出评测结果失败：" + e.getMessage(), e);
        }
        return dir;
    }

    private void writeMetrics(Path dir, EvalReport report) throws IOException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", report.runId());
        payload.put("setId", report.setId());
        payload.put("elapsedMs", report.elapsedMs());
        payload.put("metrics", report.metrics());
        payload.put("rows", report.rows());
        Path file = dir.resolve("metrics_" + report.runId() + ".json");
        mapper.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), payload);
    }

    private void writeSummary(Path dir, EvalReport report) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("# 评测汇总 ").append(report.runId()).append("\n\n");
        sb.append(mockWarning());
        sb.append("- 评测集：").append(report.setId()).append('\n');
        sb.append("- 题次：").append(report.records().size()).append('\n');
        sb.append("- 耗时：").append(report.elapsedMs() / 1000.0).append(" 秒\n\n");

        metricTable(sb, report.metrics());

        sb.append("\n## 验收门槛对照\n\n");
        sb.append("| 指标 | 门槛 | 实测 | 结论 |\n|---|---|---|---|\n");
        MetricsCalculator.Metrics ours = report.metrics().get(EvalRunner.OURS);
        MetricsCalculator.Metrics b1 = report.metrics().get(EvalRunner.B1);
        if (ours != null && b1 != null) {
            if (b1.hallucinationRate() == 0) {
                sb.append("| 幻觉率相对 B1 | 下降 ≥ 20% | 不适用 | B1 幻觉率为 0，无法计算相对下降 |\n");
            } else {
                double drop = 1 - ours.hallucinationRate() / b1.hallucinationRate();
                sb.append("| 幻觉率相对 B1 | 下降 ≥ 20% | ").append(pct(drop))
                        .append(" | ").append(drop >= 0.20 ? "达标" : "未达标").append(" |\n");
            }
            sb.append("| EM 相对 B1 | 不低于 B1 | ").append(pct(ours.em()))
                    .append(" vs ").append(pct(b1.em()))
                    .append(" | ").append(ours.em() >= b1.em() ? "达标" : "未达标").append(" |\n");
        }
        if (ours != null) {
            sb.append("| Recall@5 | ≥ 55% | ").append(pct(ours.recallAt5()))
                    .append(" | ").append(ours.recallAt5() >= 0.55 ? "达标" : "未达标").append(" |\n");
            sb.append("| 误拒率 | ≤ 12% | ").append(pct(ours.falseRejectRate()))
                    .append(" | ").append(ours.falseRejectRate() <= 0.12 ? "达标" : "未达标").append(" |\n");
            sb.append("| P95 延迟 | ≤ 6000ms | ").append(ours.p95LatencyMs())
                    .append(" | ").append(ours.p95LatencyMs() <= 6000 ? "达标" : "未达标").append(" |\n");
        }
        sb.append("\n> 未达标的指标需在报告中给出原因分析与替代证据，不得只报达到的指标。\n");
        sb.append("> 复现方式：照 `manifest_").append(report.runId())
                .append(".json` 里的配置快照与评测集跑 `RunEvalTool`。\n");

        Files.writeString(dir.resolve("summary_" + report.runId() + ".md"),
                sb.toString(), StandardCharsets.UTF_8);
    }

    // ===== E1—E4 四组实验 =====

    /** 导出四组实验：表格 + 每组一句话结论（按该组数字自动生成） */
    public Path exportSuite(ExperimentReport report) {
        Path dir = Path.of(props.getPaths().getReports());
        try {
            Files.createDirectories(dir);
            writeExperimentsMarkdown(dir, report);
            writeExperimentsJson(dir, report);
            writeCsv(dir, report.runId(), allRecords(report));
            writeManifest(dir, report.runId(), "suite", report.setId(),
                    report.groups().stream()
                            .flatMap(g -> g.metrics().keySet().stream())
                            .distinct().toList(),
                    report.startedAt(), report.finishedAt());
            log.info("四组实验结果已导出：{}", dir.toAbsolutePath());
        } catch (IOException e) {
            log.error("导出四组实验失败", e);
            throw new IllegalStateException("导出四组实验失败：" + e.getMessage(), e);
        }
        return dir;
    }

    private void writeExperimentsMarkdown(Path dir, ExperimentReport report) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("# 四组实验结果 ").append(report.runId()).append("\n\n");
        sb.append(mockWarning());
        sb.append("- 评测集：").append(report.setId()).append('\n');
        sb.append("- 题次：").append(report.totalRecords()).append('\n');
        sb.append("- 耗时：").append(report.elapsedMs() / 1000.0).append(" 秒\n");
        sb.append("- 生成时间：").append(TS.format(Instant.ofEpochMilli(report.finishedAt()))).append("\n\n");
        sb.append("> 每组的「一句话结论」按该组数字自动生成，句中每个数字都能在同一张表里指回对应单元格；\n");
        sb.append("> mock 模式下句末会自动标注，提醒不能当方案效果结论。\n");

        for (ExperimentGroup group : report.groups()) {
            sb.append("\n## ").append(group.id()).append(' ').append(group.name()).append("\n\n");
            sb.append("> ").append(group.note()).append("\n\n");
            metricTable(sb, group.metrics());
            sb.append("\n**一句话结论**：")
                    .append(ConclusionWriter.forGroup(group.id(), group.metrics(),
                            props.getMock().isEnabled()))
                    .append('\n');
        }

        Files.writeString(dir.resolve("experiments_" + report.runId() + ".md"),
                sb.toString(), StandardCharsets.UTF_8);
    }

    private void writeExperimentsJson(Path dir, ExperimentReport report) throws IOException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", report.runId());
        payload.put("setId", report.setId());
        payload.put("elapsedMs", report.elapsedMs());
        payload.put("groups", report.groups());
        mapper.writerWithDefaultPrettyPrinter()
                .writeValue(dir.resolve("experiments_" + report.runId() + ".json").toFile(), payload);
    }

    private List<RunRecord> allRecords(ExperimentReport report) {
        return report.groups().stream().flatMap(g -> g.records().stream()).toList();
    }

    // ===== 复现清单 =====

    /**
     * 复现清单：只靠这份文件就能把同一次评测原样重跑。
     * 之前"结果可复现"靠的是记忆里当时阈值是多少，这份文件把它变成可核对的证据。
     */
    private void writeManifest(Path dir, String runId, String mode, String setId,
                               List<String> variants, long startedAt, long finishedAt) throws IOException {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("runId", runId);
        manifest.put("mode", mode);
        manifest.put("setId", setId);
        manifest.put("startedAt", TS.format(Instant.ofEpochMilli(startedAt)));
        manifest.put("finishedAt", TS.format(Instant.ofEpochMilli(finishedAt)));
        manifest.put("elapsedMs", finishedAt - startedAt);
        manifest.put("mockMode", props.getMock().isEnabled());
        manifest.put("variants", variants);
        manifest.put("evalSetPath", props.getPaths().getEvalSet());
        manifest.put("timeoutSeconds", props.getTimeoutSeconds());
        manifest.put("mockSlowMs", props.getMock().getSlowMs());
        // 运行期可调项的快照：阈值、保留条数、开关都在里面
        manifest.put("runtimeConfig", runtimeConfig.snapshot());
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("java", System.getProperty("java.version"));
        env.put("os", System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        env.put("userDir", System.getProperty("user.dir"));
        manifest.put("env", env);
        manifest.put("note", props.getMock().isEnabled()
                ? "mock 链路验证；数字不代表方案效果，接真实模型后需重跑"
                : "真实链路");

        mapper.writerWithDefaultPrettyPrinter()
                .writeValue(dir.resolve("manifest_" + runId + ".json").toFile(), manifest);
    }

    // ===== 公共表格 =====

    private void metricTable(StringBuilder sb, Map<String, MetricsCalculator.Metrics> metrics) {
        sb.append("| 变体 | EM | F1 | 幻觉率 | Recall@5 | nDCG@5 | 误拒率 | P95(ms) |\n");
        sb.append("|---|---|---|---|---|---|---|---|\n");
        metrics.forEach((label, m) -> sb.append("| ").append(label)
                .append(" | ").append(pct(m.em()))
                .append(" | ").append(pct(m.f1()))
                .append(" | ").append(pct(m.hallucinationRate()))
                .append(" | ").append(pct(m.recallAt5()))
                .append(" | ").append(pct(m.ndcgAt5()))
                .append(" | ").append(pct(m.falseRejectRate()))
                .append(" | ").append(m.p95LatencyMs())
                .append(" |\n"));
    }

    private String mockWarning() {
        if (!props.getMock().isEnabled()) {
            return "";
        }
        return "> **当前为 mock 模式**：数据用于验证链路可跑通，"
                + "不能作为方案有效性的结论。验收数字须在成员1/2/3 接入真实实现、"
                + "`app.mock.enabled=false` 后重跑。\n\n";
    }

    // ===== CSV =====

    private void writeCsv(Path dir, String runId, List<RunRecord> records) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("qid,system,answerable,abstained,latencyMs,evidenceSegIds,goldSegIds,")
                .append("claimsTotal,claimsContradict,claimsUnsupported,answer,goldAnswer\n");
        for (RunRecord record : EvalRunner.sorted(records)) {
            long contradict = countLabel(record.claims(), ClaimLabel.CONTRADICT);
            long unsupported = countLabel(record.claims(), ClaimLabel.UNSUPPORTED);
            sb.append(csv(record.qid())).append(',')
                    .append(csv(record.system())).append(',')
                    .append(record.answerable()).append(',')
                    .append(record.abstained()).append(',')
                    .append(record.latencyMs()).append(',')
                    .append(csv(String.join("|", record.evidenceSegIds()))).append(',')
                    .append(csv(String.join("|", record.goldSegIds()))).append(',')
                    .append(record.claims().size()).append(',')
                    .append(contradict).append(',')
                    .append(unsupported).append(',')
                    .append(csv(record.answer())).append(',')
                    .append(csv(record.goldAnswer())).append('\n');
        }
        Files.writeString(dir.resolve("results_" + runId + ".csv"),
                sb.toString(), StandardCharsets.UTF_8);
    }

    private long countLabel(List<ClaimItem> claims, ClaimLabel label) {
        return claims.stream().filter(c -> c.label() == label).count();
    }

    private String pct(double v) {
        return String.format("%.1f%%", v * 100);
    }

    private String csv(String value) {
        if (value == null) {
            return "";
        }
        String escaped = value.replace("\"", "\"\"");
        if (escaped.contains(",") || escaped.contains("\"") || escaped.contains("\n")) {
            return "\"" + escaped + "\"";
        }
        return escaped;
    }
}
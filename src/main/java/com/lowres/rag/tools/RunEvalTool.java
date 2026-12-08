package com.lowres.rag.tools;

import com.lowres.rag.LowresRagApplication;
import com.lowres.rag.service.eval.EvalRunner;
import com.lowres.rag.service.eval.MetricsCalculator;
import com.lowres.rag.service.eval.ResultExporter;
import com.lowres.rag.service.eval.model.EvalReport;
import com.lowres.rag.service.eval.model.ExperimentGroup;
import com.lowres.rag.service.eval.model.ExperimentReport;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * 入口：一键跑四系统评测（成员4）。
 * <p>
 * 用法（在仓库根目录）：
 * <pre>
 *   # E1 主对比：四系统 × 七指标
 *   mvn -q spring-boot:run -Dspring-boot.run.profiles=eval
 *   # 指定评测集与系统
 *   mvn -q spring-boot:run -Dspring-boot.run.profiles=eval -Dspring-boot.run.arguments="--set=demo --systems=b1,ours"
 *   # E1—E4 四组实验（报告用）
 *   mvn -q spring-boot:run -Dspring-boot.run.profiles=eval -Dspring-boot.run.arguments="--mode=suite"
 * </pre>
 * 跑完自动导出 metrics_*.json、results_*.csv、summary_*.md、manifest_*.json 到 reports/；
 * suite 模式另出 experiments_*.md / experiments_*.json。
 */
@Component
@Profile("eval")
public class RunEvalTool implements CommandLineRunner {

    private final EvalRunner runner;
    private final ResultExporter exporter;
    private final ConfigurableApplicationContext context;

    public RunEvalTool(EvalRunner runner, ResultExporter exporter, ConfigurableApplicationContext context) {
        this.runner = runner;
        this.exporter = exporter;
        this.context = context;
    }

    public static void main(String[] args) {
        ConfigurableApplicationContext context = new SpringApplicationBuilder(LowresRagApplication.class)
                .profiles("eval")
                .web(WebApplicationType.NONE)
                .run(args);
        int exitCode = SpringApplication.exit(context, () -> 0);
        System.exit(exitCode);
    }

    @Override
    public void run(String... args) {
        String setId = arg(args, "--set=", "default");
        String mode = arg(args, "--mode=", "compare");

        if ("suite".equalsIgnoreCase(mode)) {
            runSuite(setId);
        } else {
            runCompare(setId, parseSystems(arg(args, "--systems=", "")));
        }

        // 批处理工具跑完就退出，避免 spring-boot:run 场景下 Tomcat 常驻占着 8000 端口
        int exitCode = SpringApplication.exit(context, () -> 0);
        System.exit(exitCode);
    }

    /** E1—E4 四组实验：一次跑完，出一条报告要用的全部表 */
    private void runSuite(String setId) {
        System.out.println("========== 开始四组实验（E1—E4） ==========");
        System.out.println("评测集：" + setId);
        ExperimentReport report = runner.runSuite(setId, progress ->
                System.out.printf(Locale.ROOT, "\r[%s] %3d%% (%d/%d)", progress.stage(),
                        progress.percent(), progress.done(), progress.total()));
        System.out.println();

        for (ExperimentGroup group : report.groups()) {
            System.out.println();
            System.out.println("---- " + group.id() + " " + group.name() + " ----");
            System.out.println("   " + group.note());
            printMetrics(group.metrics());
        }

        Path dir = exporter.exportSuite(report);
        System.out.println();
        System.out.println("结果已导出：" + dir.toAbsolutePath());
        System.out.println("========== 实验结束 ==========");
    }

    /** E1 主对比：四系统 × 七指标 */
    private void runCompare(String setId, List<String> systems) {
        System.out.println("========== 开始评测 ==========");
        System.out.println("评测集：" + setId + "，系统：" + systems);

        EvalReport report = runner.run(setId, systems, progress ->
                System.out.printf(Locale.ROOT, "\r[%s] %3d%% (%d/%d)", progress.stage(),
                        progress.percent(), progress.done(), progress.total()));
        System.out.println();

        printMetrics(report.metrics());
        Path dir = exporter.export(report);
        System.out.println("结果已导出：" + dir.toAbsolutePath());
        System.out.println("========== 评测结束 ==========");
    }

    private void printMetrics(java.util.Map<String, MetricsCalculator.Metrics> metrics) {
        System.out.printf(Locale.ROOT, "%-16s %8s %8s %10s %10s %10s %10s %10s%n",
                "变体", "EM", "F1", "幻觉率", "Recall@5", "nDCG@5", "误拒率", "P95ms");
        metrics.forEach((label, m) -> System.out.printf(Locale.ROOT,
                "%-16s %8s %8s %10s %10s %10s %10s %10.0f%n",
                label, pct(m.em()), pct(m.f1()), pct(m.hallucinationRate()),
                pct(m.recallAt5()), pct(m.ndcgAt5()), pct(m.falseRejectRate()), m.p95LatencyMs()));

        MetricsCalculator.Metrics ours = metrics.get(EvalRunner.OURS);
        MetricsCalculator.Metrics b1 = metrics.get(EvalRunner.B1);
        if (ours != null && b1 != null && b1.hallucinationRate() > 0) {
            double drop = 1 - ours.hallucinationRate() / b1.hallucinationRate();
            System.out.printf(Locale.ROOT, "幻觉率相对 B1 下降 %.1f%%（门槛 20%%）%n", drop * 100);
        }
    }

    private String pct(double value) {
        return String.format(Locale.ROOT, "%.1f%%", value * 100);
    }

    private String arg(String[] args, String prefix, String fallback) {
        if (args == null) {
            return fallback;
        }
        for (String arg : args) {
            if (arg.startsWith(prefix)) {
                return arg.substring(prefix.length());
            }
        }
        return fallback;
    }

    private List<String> parseSystems(String raw) {
        if (raw == null || raw.isBlank()) {
            return EvalRunner.ALL_SYSTEMS;
        }
        return List.of(raw.split(",")).stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
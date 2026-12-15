package com.lowres.rag;

import com.lowres.rag.service.eval.EvalRunner;
import com.lowres.rag.service.eval.MetricsCalculator;
import com.lowres.rag.service.eval.ResultExporter;
import com.lowres.rag.service.eval.model.ExperimentGroup;
import com.lowres.rag.service.eval.model.ExperimentReport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 四组实验编排（E1—E4）：结构、指标齐备、噪声机制真的生效、导出文件真的落盘。
 * <p>
 * 这里断言的不是"方案有效"，而是"实验跑得通、口径对得上、导出拿得到"。
 * 数字本身在 mock 下没有意义，取值比较只用于证明机制工作正常。
 */
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = {
        "app.integration.enabled=false",
        "app.mock.enabled=true",
        "app.paths.runtime-config=target/test-runtime-config-suite.json",
        "app.paths.reports=target/test-reports-suite",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class ExperimentSuiteTest {

    @Autowired
    private EvalRunner runner;

    @Autowired
    private ResultExporter exporter;

    private ExperimentReport report;

    @BeforeAll
    void runOnce() {
        // 一次跑完，多个用例共享，避免重复计算
        report = runner.runSuite("default", progress -> {
        });
    }

    @Test
    @DisplayName("四组实验齐备：E1 主对比 / E2 消融 / E3 噪声 / E4 跨语言")
    void fourGroups() {
        assertThat(report.groups()).extracting(ExperimentGroup::id)
                .containsExactly("E1", "E2", "E3", "E4");
        assertThat(report.totalRecords()).isPositive();
    }

    @Test
    @DisplayName("E1 主对比：b0/b1/b2/ours 四套各出一行指标")
    void e1HasFourSystems() {
        ExperimentGroup e1 = group("E1");
        assertThat(e1.metrics()).containsOnlyKeys(EvalRunner.B0, EvalRunner.B1,
                EvalRunner.B2, EvalRunner.OURS);
        // 每个变体都要有八项指标（含答案要点覆盖率）
        assertThat(e1.rows()).hasSize(4 * 8);
    }

    @Test
    @DisplayName("E2 消融：ours 及三个去掉组件的变体")
    void e2HasAblations() {
        assertThat(group("E2").metrics())
                .containsKeys("ours", "ours-去重排", "ours-去校验", "ours-去弃权");
    }

    @Test
    @DisplayName("E2 去校验：不能退化成全部弃权（支持率缺失不等于不支持）")
    void ablationNoCheckDoesNotAbstainEverything() {
        MetricsCalculator.Metrics noCheck = group("E2").metrics().get("ours-去校验");
        assertThat(noCheck.falseRejectRate())
                .as("关闭校验后支持率恒为 0，若仍拿它判弃权，整组题会被全判弃权，消融失去意义")
                .isLessThan(1.0);
    }

    @Test
    @DisplayName("E3 噪声：三个噪声档位，且噪声确实把金标准段挤出前 5 条")
    void e3NoiseHurtsRecall() {
        ExperimentGroup e3 = group("E3");
        assertThat(e3.metrics()).containsKeys("ours-噪声0", "ours-噪声0.3", "ours-噪声0.6");

        double clean = e3.metrics().get("ours-噪声0").recallAt5();
        double noisy = e3.metrics().get("ours-噪声0.6").recallAt5();
        assertThat(noisy)
                .as("噪声注入后 Recall@5 应当下降（clean=%s, noisy=%s）", clean, noisy)
                .isLessThan(clean);
    }

    @Test
    @DisplayName("E4 跨语言：至少有一组语种结果，单语种时在说明里标注待补充")
    void e4RunsPerLanguage() {
        assertThat(group("E4").metrics()).isNotEmpty();
    }

    @Test
    @DisplayName("七项指标口径：EM/F1/幻觉率/Recall/nDCG/误拒率/P95 全部有值且落在合法区间")
    void metricsAreInRange() {
        for (ExperimentGroup group : report.groups()) {
            for (MetricsCalculator.Metrics m : group.metrics().values()) {
                assertThat(m.em()).isBetween(0.0, 1.0);
                assertThat(m.f1()).isBetween(0.0, 1.0);
                assertThat(m.hallucinationRate()).isBetween(0.0, 1.0);
                assertThat(m.recallAt5()).isBetween(0.0, 1.0);
                assertThat(m.ndcgAt5()).isBetween(0.0, 1.0);
                assertThat(m.falseRejectRate()).isBetween(0.0, 1.0);
                assertThat(m.p95LatencyMs()).isGreaterThanOrEqualTo(0.0);
                assertThat(m.samples()).isPositive();
            }
        }
    }

    @Test
    @DisplayName("导出：experiments / results / manifest 三个文件都落盘")
    void exportWritesFiles() {
        Path dir = exporter.exportSuite(report);
        assertThat(Files.exists(dir.resolve("experiments_" + report.runId() + ".md"))).isTrue();
        assertThat(Files.exists(dir.resolve("experiments_" + report.runId() + ".json"))).isTrue();
        assertThat(Files.exists(dir.resolve("results_" + report.runId() + ".csv"))).isTrue();
        assertThat(Files.exists(dir.resolve("manifest_" + report.runId() + ".json"))).isTrue();
    }

    private ExperimentGroup group(String id) {
        return report.groups().stream()
                .filter(g -> g.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少实验组 " + id));
    }
}

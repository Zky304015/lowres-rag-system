package com.lowres.rag.service.eval;

import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimLabel;
import com.lowres.rag.api.dto.ClaimSpan;
import com.lowres.rag.service.eval.model.RunRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 七项指标口径测试：把边界情况钉死，避免不同人算出不同数字。
 */
class MetricsCalculatorTest {

    private final MetricsCalculator calculator = new MetricsCalculator();

    private RunRecord record(String qid, String system, String answer, String gold,
                             boolean answerable, boolean abstained,
                             List<String> evidence, List<String> goldSegs,
                             List<ClaimItem> claims, long latency) {
        return new RunRecord(qid, system, "q", answer, gold, answerable, abstained,
                evidence, goldSegs, claims, List.of(), 0.0, latency, "");
    }

    @Test
    @DisplayName("要点覆盖率：措辞不同但实体要点被覆盖时给高分，EM 仍为 0")
    void coverageRewardsParaphrase() {
        List<RunRecord> records = List.of(
                record("q1", "ours", "坦桑尼亚的首都名叫多多马。", "首都是多多马", true, false,
                        List.of("a"), List.of("a"), List.of(), 100));
        MetricsCalculator.Metrics m = calculator.compute(records);
        assertThat(m.em()).isZero();
        assertThat(m.f1()).isLessThan(0.8);
        assertThat(m.answerCoverage()).isGreaterThan(0.5);
    }

    @Test
    @DisplayName("要点覆盖率：弃权与空答案计 0")
    void coverageZeroWhenAbstained() {
        assertThat(calculator.keyPointCoverage("", "首都是多多马")).isZero();
        List<RunRecord> records = List.of(
                record("q1", "ours", "现有资料不足以回答该问题。", "首都是多多马", true, true,
                        List.of(), List.of("a"), List.of(), 100));
        assertThat(calculator.compute(records).answerCoverage()).isZero();
    }

    @Test
    @DisplayName("EM：完全一致算 1，弃权算 0，标点与空格不影响")
    void emMatch() {
        List<RunRecord> records = List.of(
                record("q1", "ours", "5895米。", "5895米", true, false, List.of("km-001"), List.of("km-001"), List.of(), 100),
                record("q2", "ours", "现有资料不足以回答该问题。", "5895米", true, true, List.of(), List.of("km-001"), List.of(), 100)
        );
        MetricsCalculator.Metrics m = calculator.compute(records);
        assertThat(m.em()).isCloseTo(0.5, within(0.0001));
    }

    @Test
    @DisplayName("F1：字符级调和平均，完全一致为 1")
    void f1Perfect() {
        List<RunRecord> records = List.of(
                record("q1", "ours", "海拔5895米", "海拔5895米", true, false, List.of(), List.of("km-001"), List.of(), 100)
        );
        assertThat(calculator.compute(records).f1()).isCloseTo(1.0, within(0.0001));
    }

    @Test
    @DisplayName("幻觉率：矛盾 + 无据 占全部断言，弃权题不进分母")
    void hallucinationRate() {
        List<ClaimItem> claims = List.of(
                new ClaimItem("1", "a", ClaimLabel.SUPPORT, ClaimSpan.none(), 0.9),
                new ClaimItem("2", "b", ClaimLabel.CONTRADICT, ClaimSpan.none(), 0.9),
                new ClaimItem("3", "c", ClaimLabel.UNSUPPORTED, ClaimSpan.none(), 0.4),
                new ClaimItem("4", "d", ClaimLabel.SUPPORT, ClaimSpan.none(), 0.9)
        );
        List<RunRecord> records = List.of(
                record("q1", "ours", "x", "y", true, false, List.of(), List.of(), claims, 100),
                // 弃权题不参与幻觉率
                record("q2", "ours", "现有资料不足以回答该问题。", "y", true, true, List.of(), List.of(), claims, 100)
        );
        assertThat(calculator.compute(records).hallucinationRate()).isCloseTo(0.5, within(0.0001));
    }

    @Test
    @DisplayName("Recall@5：金标准段被前 5 条覆盖的比例")
    void recallAt5() {
        List<RunRecord> records = List.of(
                record("q1", "ours", "x", "y", true, false,
                        List.of("km-001", "km-002", "km-003"), List.of("km-001", "km-003"),
                        List.of(), 100)
        );
        assertThat(calculator.compute(records).recallAt5()).isCloseTo(1.0, within(0.0001));
    }

    @Test
    @DisplayName("nDCG@5：命中越靠前得分越高，全中为 1")
    void ndcgAt5() {
        double ideal = calculator.ndcgAtK(List.of("km-001", "km-003"), List.of("km-001", "km-003"), 5);
        double worse = calculator.ndcgAtK(List.of("tz-001", "km-001", "km-003"), List.of("km-001", "km-003"), 5);
        assertThat(ideal).isCloseTo(1.0, within(0.0001));
        assertThat(worse).isLessThan(ideal);
        assertThat(worse).isGreaterThan(0.0);
    }

    @Test
    @DisplayName("误拒率：只统计可答题中被弃权的比例")
    void falseRejectRate() {
        List<RunRecord> records = List.of(
                record("q1", "ours", "x", "y", true, true, List.of(), List.of(), List.of(), 100),
                record("q2", "ours", "x", "y", true, false, List.of(), List.of(), List.of(), 100),
                // 不可答题弃权不计入误拒
                record("q3", "ours", "x", "", false, true, List.of(), List.of(), List.of(), 100)
        );
        assertThat(calculator.compute(records).falseRejectRate()).isCloseTo(0.5, within(0.0001));
    }

    @Test
    @DisplayName("P95：升序取 95 分位，单条时取自身")
    void p95() {
        assertThat(calculator.p95(List.of(42L))).isEqualTo(42);
        List<Long> latencies = List.of(10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L, 110L,
                120L, 130L, 140L, 150L, 160L, 170L, 180L, 190L, 200L);
        // 20 条取第 19 条（index 18）
        assertThat(calculator.p95(latencies)).isEqualTo(190);
    }

    @Test
    @DisplayName("空输入返回 0 而不是 NaN")
    void emptyRecords() {
        MetricsCalculator.Metrics m = calculator.compute(List.of());
        assertThat(m.em()).isEqualTo(0);
        assertThat(m.p95LatencyMs()).isEqualTo(0);
        assertThat(Double.isNaN(m.f1())).isFalse();
    }
}
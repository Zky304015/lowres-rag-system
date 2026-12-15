package com.lowres.rag;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.dto.KbWarning;
import com.lowres.rag.config.ConfigKeys;
import com.lowres.rag.service.eval.ConclusionWriter;
import com.lowres.rag.service.eval.MetricsCalculator;
import com.lowres.rag.service.gateway.EvidenceAssembler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 网关的"别人怎么实现都不用改"这一层：分数自适应、截断幂等、告警解析、配置别名、结论生成。
 * <p>
 * 这些逻辑都是纯函数，所以直接单测，不需要起 Spring。
 * 它们各自对应一个具体的对接事故场景，测试名里写明了是防哪一种。
 */
class GatewayResilienceTest {

    // ===== 分数自适应：防"M2 返回原始分，阈值永远判不达标" =====

    private List<CandidateItem> candidates(double... scores) {
        List<CandidateItem> items = new java.util.ArrayList<>();
        for (int i = 0; i < scores.length; i++) {
            items.add(new CandidateItem("seg-" + i, "doc", "text" + i, "译文" + i, scores[i], "sw"));
        }
        return items;
    }

    @Test
    @DisplayName("分数在 0—1 内：原样保留，只按分数降序")
    void probabilityScoresKeptAsIs() {
        List<CandidateItem> result = EvidenceAssembler.normalize(candidates(0.4, 0.9, 0.6));

        assertThat(result).extracting(CandidateItem::segId)
                .containsExactly("seg-1", "seg-2", "seg-0");
        assertThat(result.get(0).score()).isEqualTo(0.9);
    }

    @Test
    @DisplayName("分数是原始分（超出 0—1）：按批内 min-max 拉到 0—1，排序不变")
    void rawScoresNormalized() {
        List<CandidateItem> result = EvidenceAssembler.normalize(candidates(12.0, 3.0, 7.5));

        assertThat(result).extracting(CandidateItem::segId)
                .containsExactly("seg-0", "seg-2", "seg-1");
        assertThat(result.get(0).score()).isEqualTo(1.0);
        assertThat(result.get(1).score()).isBetween(0.4, 0.6);
        assertThat(result.get(2).score()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("分数全相同且超出范围：用 logistic 压进 0—1，不会全变 0")
    void identicalRawScoresStayUsable() {
        List<CandidateItem> result = EvidenceAssembler.normalize(candidates(3.0, 3.0));

        assertThat(result).hasSize(2);
        assertThat(result.get(0).score()).isBetween(0.9, 1.0);
        assertThat(result.get(0).score()).isEqualTo(result.get(1).score());
    }

    // ===== 截断幂等：防"M2 也截断导致双截断" =====

    @Test
    @DisplayName("keepN 截两次等于截一次")
    void keepTopNIsIdempotent() {
        List<CandidateItem> once = EvidenceAssembler.keepTopN(candidates(0.9, 0.8, 0.7, 0.6), 2);
        List<CandidateItem> twice = EvidenceAssembler.keepTopN(once, 2);

        assertThat(once).hasSize(2);
        assertThat(twice).isEqualTo(once);
    }

    @Test
    @DisplayName("keepN 大于候选数时不报错，rank 从 1 连续")
    void keepTopNToleratesShortList() {
        List<CandidateItem> kept = EvidenceAssembler.keepTopN(candidates(0.9, 0.8), 5);
        List<EvidenceItem> evidence = EvidenceAssembler.toEvidence(kept);

        assertThat(evidence).hasSize(2);
        assertThat(evidence).extracting(EvidenceItem::rank).containsExactly(1, 2);
    }

    // ===== 告警解析：防"M1 换措辞就解析不出行号" =====

    @Test
    @DisplayName("告警文本：中文、英文、条数三种措辞都能拆出行号")
    void warningParsingVariants() {
        assertThat(KbWarning.parse("第 12 行：text 字段缺失")).isEqualTo(new KbWarning(12, "text 字段缺失"));
        assertThat(KbWarning.parse("第37行：段落过短")).isEqualTo(new KbWarning(37, "段落过短"));
        assertThat(KbWarning.parse("Line 58: duplicate segment")).isEqualTo(new KbWarning(58, "duplicate segment"));
        assertThat(KbWarning.parse("第 9 条记录重复")).isEqualTo(new KbWarning(9, "记录重复"));
    }

    @Test
    @DisplayName("告警文本：没有行号时行号记 0，原文保留")
    void warningWithoutLineNumber() {
        KbWarning warning = KbWarning.parse("编码不是 UTF-8，已跳过整个文件");

        assertThat(warning.line()).isZero();
        assertThat(warning.message()).contains("UTF-8");
    }

    // ===== 配置别名：防"M3 按 yml 写法传 support-threshold 被拒" =====

    @Test
    @DisplayName("配置键：camelCase、kebab、带分组前缀三种写法都落到同一个点号键")
    void configKeyAliases() {
        assertThat(ConfigKeys.toDotted("topK")).isEqualTo("retrieve.topK");
        assertThat(ConfigKeys.toDotted("supportThreshold")).isEqualTo("check.supportThreshold");
        assertThat(ConfigKeys.toDotted("support-threshold")).isEqualTo("check.supportThreshold");
        assertThat(ConfigKeys.toDotted("check.support-threshold")).isEqualTo("check.supportThreshold");
        assertThat(ConfigKeys.toDotted("check.confidence-min")).isEqualTo("check.confidenceMin");
        assertThat(ConfigKeys.toDotted("timeoutSeconds")).isEqualTo("timeoutSeconds");
    }

    @Test
    @DisplayName("配置键：未知键不被悄悄改写，交给白名单去拒")
    void unknownKeyPassesThrough() {
        assertThat(ConfigKeys.toDotted("nonsense")).isEqualTo("nonsense");
    }

    // ===== 结论生成：防"报告交上去四个空格子" =====

    private MetricsCalculator.Metrics metrics(double em, double f1, double hallu, double recall, double ndcg) {
        return new MetricsCalculator.Metrics(em, f1, hallu, recall, ndcg, 0.0, 120, 0.0, 12);
    }

    private Map<String, MetricsCalculator.Metrics> e1Metrics() {
        Map<String, MetricsCalculator.Metrics> map = new LinkedHashMap<>();
        map.put("b0", metrics(0.0, 0.107, 1.0, 0.0, 0.0));
        map.put("b1", metrics(0.15, 0.30, 0.40, 0.75, 0.49));
        map.put("b2", metrics(0.22, 0.35, 0.25, 0.79, 0.55));
        map.put("ours", metrics(0.33, 0.42, 0.12, 0.83, 0.61));
        return map;
    }

    @Test
    @DisplayName("E1 结论：带出与 B1 的差值、幻觉率相对下降、三项门槛判定")
    void e1ConclusionMentionsDeltaAndThresholds() {
        String conclusion = ConclusionWriter.forGroup("E1", e1Metrics(), false);

        assertThat(conclusion).contains("33.0%").contains("B1").contains("幻觉率")
                .contains("Recall@5").contains("达标");
        assertThat(conclusion).doesNotContain("待填");
    }

    @Test
    @DisplayName("E2 结论：点出掉得最多的组件，并说明去校验那行的幻觉率不可比较")
    void e2ConclusionFlagsDegenerateVariant() {
        Map<String, MetricsCalculator.Metrics> map = new LinkedHashMap<>();
        map.put("ours", metrics(0.33, 0.42, 0.12, 0.83, 0.61));
        map.put("ours-去重排", metrics(0.20, 0.30, 0.30, 0.60, 0.40));
        map.put("ours-去校验", metrics(0.30, 0.40, 0.0, 0.83, 0.61));
        map.put("ours-去弃权", metrics(0.16, 0.28, 0.45, 0.83, 0.61));

        String conclusion = ConclusionWriter.forGroup("E2", map, false);

        assertThat(conclusion).contains("去弃权").contains("贡献最大");
        assertThat(conclusion).contains("量不出来");
    }

    @Test
    @DisplayName("E3 结论：给出最大噪声档位相对无噪声的变化")
    void e3ConclusionComparesExtremes() {
        Map<String, MetricsCalculator.Metrics> map = new LinkedHashMap<>();
        map.put("ours-噪声0.6", metrics(0.1, 0.20, 0.30, 0.50, 0.35));
        map.put("ours-噪声0", metrics(0.33, 0.42, 0.12, 0.83, 0.61));
        map.put("ours-噪声0.3", metrics(0.25, 0.33, 0.20, 0.70, 0.50));

        String conclusion = ConclusionWriter.forGroup("E3", map, false);

        assertThat(conclusion).contains("0 升到 0.6").contains("Recall@5").contains("83.0%");
    }

    @Test
    @DisplayName("E4 结论：两种语种时给出组间差；只有一种时明说只能给单语基线")
    void e4ConclusionHandlesSingleLanguage() {
        Map<String, MetricsCalculator.Metrics> two = new LinkedHashMap<>();
        two.put("ours-zh", metrics(0.33, 0.42, 0.12, 0.83, 0.61));
        two.put("ours-am", metrics(0.25, 0.36, 0.15, 0.75, 0.55));
        String multi = ConclusionWriter.forGroup("E4", two, false);
        assertThat(multi).contains("参照").contains("ours-am").contains("低 ");

        String single = ConclusionWriter.forGroup("E4", Map.of("ours-zh", metrics(0.33, 0.42, 0.12, 0.83, 0.61)), false);
        assertThat(single).contains("单语基线");
    }

    @Test
    @DisplayName("mock 模式：结论末尾必须带「不能作为结论」的提醒")
    void mockConclusionIsFlagged() {
        String conclusion = ConclusionWriter.forGroup("E1", e1Metrics(), true);

        assertThat(conclusion).contains("mock").contains("不能作为方案效果结论");
    }
}
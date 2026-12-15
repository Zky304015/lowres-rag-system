package com.lowres.rag.service.rerank;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 重排的"召回分特征"：修复"降级后重排反而拉低 Recall@5"的回归测试。
 * 用语义分固定的假编码器，不依赖 Python 模型，保证在任何机器上都能跑。
 */
class ContrastiveScorerFusionTest {

    /** 语义分写死的编码器；similarity 返回 [1][n] 矩阵，与真实实现同形。 */
    static class StubEncoder extends BilingualEncoder {
        private final float[] semantic;
        private final boolean fallback;

        StubEncoder(float[] semantic, boolean fallback) {
            this.semantic = semantic;
            this.fallback = fallback;
        }

        @Override
        public float[][] similarity(List<String> queries, List<String> docs, int timeoutMs) {
            return new float[][]{semantic};
        }

        @Override
        public boolean isFallback() {
            return fallback;
        }
    }

    private static List<String> candidates() {
        return List.of("长段落 A", "长段落 B", "短块 C（BM25 命中的正确段）");
    }

    private static List<Double> recall() {
        // C 的召回分最高：它才是 BM25 真正命中的段落
        return List.of(0.10, 0.20, 0.99);
    }

    @Test
    @DisplayName("语义模型可用时语义分主导，排序不被召回分带偏")
    void semanticDominatesWhenModelAvailable() {
        ContrastiveScorer scorer = new ContrastiveScorer(
                new StubEncoder(new float[]{0.9f, 0.8f, 0.1f}, false), 0.45, 5, null, 1000);
        ContrastiveScorer.RerankResult res =
                scorer.rerank("查询", candidates(), recall(), 0.45, null, 5);
        assertThat(res.keptIdx).startsWith(0, 1);
        assertThat(res.degraded).isFalse();
    }

    @Test
    @DisplayName("降级到词面匹配时召回分主导，BM25 命中的短块不再被挤出前列")
    void recallDominatesWhenDegraded() {
        ContrastiveScorer scorer = new ContrastiveScorer(
                new StubEncoder(new float[]{0.9f, 0.8f, 0.1f}, true), 0.45, 5, null, 1000);
        ContrastiveScorer.RerankResult res =
                scorer.rerank("查询", candidates(), recall(), 0.45, null, 5);
        assertThat(res.keptIdx.get(0)).isEqualTo(2);
        assertThat(res.degraded).isTrue();
    }

    @Test
    @DisplayName("不传召回分时退化为纯语义排序（旧行为不变）")
    void withoutRecallScoresKeepsLegacyOrder() {
        ContrastiveScorer scorer = new ContrastiveScorer(
                new StubEncoder(new float[]{0.9f, 0.8f, 0.1f}, true), 0.45, 5, null, 1000);
        ContrastiveScorer.RerankResult res = scorer.rerank("查询", candidates(), 0.45, null, 5);
        assertThat(res.keptIdx).startsWith(0, 1);
    }
}

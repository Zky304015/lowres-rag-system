package com.lowres.rag.api.port.mock;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.port.RerankerPort;
import com.lowres.rag.config.RuntimeConfig;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Mock 重排：按阈值过滤后保留 1—5 条，模拟阈值校准后的保留策略。
 * 阈值与保留条数从 RuntimeConfig 读，改 /api/config 立即生效，便于演示阈值敏感性。
 */
@Component
@ConditionalOnProperty(name = "app.mock.enabled", havingValue = "true", matchIfMissing = true)
public class MockRerankerPort implements RerankerPort {

    private final RuntimeConfig config;

    public MockRerankerPort(RuntimeConfig config) {
        this.config = config;
    }

    @Override
    public RerankOutcome rerank(String q, List<CandidateItem> candidates) {
        double threshold = config.getDouble("rerank.threshold", 0.45);
        int keepN = config.getInt("rerank.keepN", 5);

        List<CandidateItem> sorted = new ArrayList<>(candidates == null ? List.of() : candidates);
        sorted.sort(Comparator.comparingDouble(CandidateItem::score).reversed());

        List<CandidateItem> kept = new ArrayList<>();
        List<Double> scores = new ArrayList<>();
        for (CandidateItem candidate : sorted) {
            if (candidate.score() < threshold) {
                continue;
            }
            kept.add(candidate);
            scores.add(candidate.score());
            if (kept.size() >= keepN) {
                break;
            }
        }
        return new RerankOutcome(kept, scores, threshold, false);
    }
}
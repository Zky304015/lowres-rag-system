package com.lowres.rag.api.port.wiring;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.port.RerankerPort;
import com.lowres.rag.service.rerank.BilingualEncoder;
import com.lowres.rag.service.rerank.ContrastiveScorer;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * M2 重排口：把 {@link ContrastiveScorer} 的"分数 + 保留下标"结果翻译成网关候选列表。
 *
 * <p>注意两处口径差异，已在本类里对齐：</p>
 * <ul>
 *   <li>M2 返回的是<b>候选下标</b>（keptIdx）与对应分数，不是对象列表，需按下标回填；</li>
 *   <li>M2 保留的条目按分数降序，网关直接把 {@code score} 覆盖成重排分，
 *       避免前端同时看到"召回分 0.6 / 重排分 0.2"两个不一致的数字。</li>
 * </ul>
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "app.integration", name = "enabled", havingValue = "true", matchIfMissing = true)
public class M2RerankerAdapter implements RerankerPort {

    private static final Logger log = LoggerFactory.getLogger(M2RerankerAdapter.class);

    private final ContrastiveScorer scorer;
    private final double keepN;
    private final double threshold;

    public M2RerankerAdapter(
            @Value("${app.rerank.threshold:0.45}") double threshold,
            @Value("${app.rerank.keep-n:5}") int keepN,
            @Value("${app.timeout-seconds:10}") int timeoutSeconds) {
        BilingualEncoder encoder = new BilingualEncoder();
        this.scorer = new ContrastiveScorer(encoder, threshold, keepN, null,
                Math.max(500, timeoutSeconds * 1000 / 3));
        this.keepN = keepN;
        this.threshold = threshold;
        log.info("M2 重排口已接入：threshold={}, keepN={}", threshold, keepN);
    }

    @Override
    public RerankOutcome rerank(String q, List<CandidateItem> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return new RerankOutcome(List.of(), List.of(), threshold, false);
        }
        // 有译文时用译文打分：跨语言场景下译文与查询同语，字符重合度才有意义
        List<String> texts = new ArrayList<>(candidates.size());
        for (CandidateItem c : candidates) {
            String t = c.translation();
            texts.add(t != null && !t.isBlank() ? t : (c.text() == null ? "" : c.text()));
        }
        ContrastiveScorer.RerankResult result = scorer.rerank(q == null ? "" : q, texts);
        List<CandidateItem> kept = new ArrayList<>(result.keptIdx.size());
        List<Double> scores = new ArrayList<>(result.keptIdx.size());
        for (int i = 0; i < result.keptIdx.size(); i++) {
            int idx = result.keptIdx.get(i);
            double score = i < result.scores.size() ? result.scores.get(i) : 0.0;
            CandidateItem origin = candidates.get(idx);
            kept.add(new CandidateItem(origin.segId(), origin.docId(), origin.text(),
                    origin.translation(), score, origin.lang()));
            scores.add(score);
        }
        if (result.degraded) {
            log.warn("M2 重排降级：按原顺序保留前 {} 条（编码器不可用）", kept.size());
        }
        return new RerankOutcome(kept, scores, result.threshold, result.degraded);
    }
}

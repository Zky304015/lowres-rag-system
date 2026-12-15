package com.lowres.rag.api.port.wiring;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.port.RerankerPort;
import com.lowres.rag.config.RuntimeConfig;
import com.lowres.rag.service.rerank.BilingualEncoder;
import com.lowres.rag.service.rerank.ContrastiveScorer;
import java.util.ArrayList;
import java.util.Arrays;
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
 *   <li>支持双阈值：{@code app.rerank.dual-low / dual-high} 都配置且 low &lt; high 时，
 *       ≥high 全留、low~high 间最多 2 条、&lt;low 丢弃；否则退回单阈值。</li>
 * </ul>
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "app.integration", name = "enabled", havingValue = "true", matchIfMissing = true)
public class M2RerankerAdapter implements RerankerPort {

    private static final Logger log = LoggerFactory.getLogger(M2RerankerAdapter.class);

    private final ContrastiveScorer scorer;
    private final RuntimeConfig config;
    private final double defaultThreshold;
    private final int defaultKeepN;
    /** 双阈值缺省配置（application.yml 的 app.rerank.dual-low / dual-high），<0 表示不启用。 */
    private final double dualLow;
    private final double dualHigh;

    public M2RerankerAdapter(
            @Value("${app.rerank.threshold:0.45}") double threshold,
            @Value("${app.rerank.keep-n:5}") int keepN,
            @Value("${app.rerank.encoder-timeout-ms:6000}") int encoderTimeoutMs,
            @Value("${app.rerank.dual-low:-1}") double dualLow,
            @Value("${app.rerank.dual-high:-1}") double dualHigh,
            RuntimeConfig config) {
        // 常驻进程预热：模型加载 + torch 导入约 30s，放在启动后台线程里，不拖慢首个请求
        BilingualEncoder encoder = new BilingualEncoder(
                "python", "p2_tools/encoder.py", "p2_tools/encoder_server.py", true);
        // 编码要加载 500MB 级的多语模型，不能用 application 超时的 1/3 去卡它，
        // 否则首次调用必超时并降级成词面匹配，语义编码器等于没接上
        int bridgeTimeout = Math.max(1000, encoderTimeoutMs);
        this.scorer = new ContrastiveScorer(encoder, threshold, keepN, null, bridgeTimeout);
        this.config = config;
        this.defaultThreshold = threshold;
        this.defaultKeepN = keepN;
        this.dualLow = dualLow;
        this.dualHigh = dualHigh;
        log.info("M2 重排口已接入：threshold={}, keepN={}, 编码超时={}ms, 双阈值={}",
                threshold, keepN, bridgeTimeout, dualRange() == null ? "未启用" : Arrays.toString(dualRange()));
    }

    /**
     * 双阈值区间；任一为负或 low >= high 时视为未启用（退回单阈值）。
     *
     * <p>阈值与保留条数优先读运行期配置（设置页改完立即生效），双阈值暂时只从
     * application.yml 的 {@code app.rerank.dual-low / dual-high} 读取。</p>
     */
    private double[] dualRange() {
        if (dualLow < 0 || dualHigh < 0 || dualLow >= dualHigh) {
            return null;
        }
        return new double[]{dualLow, dualHigh};
    }

    @Override
    public RerankOutcome rerank(String q, List<CandidateItem> candidates) {
        double threshold = config.getDouble("rerank.threshold", defaultThreshold);
        int keepN = config.getInt("rerank.keepN", defaultKeepN);
        if (candidates == null || candidates.isEmpty()) {
            return new RerankOutcome(List.of(), List.of(), threshold, false);
        }
        // 有译文时用译文打分：跨语言场景下译文与查询同语，字符重合度才有意义
        List<String> texts = new ArrayList<>(candidates.size());
        List<Double> recallScores = new ArrayList<>(candidates.size());
        for (CandidateItem c : candidates) {
            String t = c.translation();
            texts.add(t != null && !t.isBlank() ? t : (c.text() == null ? "" : c.text()));
            recallScores.add(c.score());
        }
        // 召回分作为重排特征传入：编码器降级（词面匹配）时由它主导排序，
        // 避免语义分失真把 BM25 命中的正确段落挤出 keepN
        ContrastiveScorer.RerankResult result =
                scorer.rerank(q == null ? "" : q, texts, recallScores, threshold, dualRange(), keepN);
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

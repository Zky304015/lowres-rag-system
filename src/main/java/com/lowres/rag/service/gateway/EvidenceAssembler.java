package com.lowres.rag.service.gateway;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.dto.EvidenceItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 证据装配：把"召回/重排给出的候选"变成"前端看到的证据列表"。
 * <p>
 * 抽成一处的原因是之前有两份实现（问答链路一份、评测一份），
 * 结果同一套配置在 {@code /api/ask} 和评测里得到的证据条数不一样，
 * 报告里的指标就和页面上演示的对不上。现在两边都调这里。
 * <p>
 * 三件事都做成"再来一次结果不变"的幂等操作，这样 M2 的重排器无论自己有没有截断、截到几条，
 * 网关这一层都能得到确定的结果，不需要回头改他们的代码：
 * <ol>
 *   <li>{@link #normalize} 分数归一到 0—1 并降序：他们的重排分若是 logits 或 BM25 原始分，
 *       直接拿 0.45 这样的阈值去比会永远判"分低→弃权"，归一后阈值才对得上语义；</li>
 *   <li>{@link #keepTopN} 按 keepN 截断：截两次等于截一次；</li>
 *   <li>{@link #toEvidence} 赋 rank：前端 {@code citations[rank-1]} 依赖它从 1 开始连续。</li>
 * </ol>
 */
public final class EvidenceAssembler {

    private static final Logger log = LoggerFactory.getLogger(EvidenceAssembler.class);

    private EvidenceAssembler() {
    }

    /**
     * 分数归一到 0—1，并按分数降序。
     * 已在 0—1 区间内的原样保留（只排序）；超出区间说明是原始分，按批内 min-max 拉伸；
     * 批内全相同（无法拉伸）时用 logistic 压到 0—1，保证阈值比较仍有意义。
     */
    public static List<CandidateItem> normalize(List<CandidateItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        for (CandidateItem item : items) {
            min = Math.min(min, item.score());
            max = Math.max(max, item.score());
        }

        List<CandidateItem> result = new ArrayList<>(items.size());
        if (min >= 0.0 && max <= 1.0) {
            result.addAll(items);
        } else if (max - min >= 1e-6) {
            log.debug("重排分不在 0—1 区间（{}—{}），按 min-max 归一；阈值按归一后的分解释", min, max);
            for (CandidateItem item : items) {
                double scaled = (item.score() - min) / (max - min);
                result.add(withScore(item, round4(scaled)));
            }
        } else {
            log.debug("重排分全部相同（{}），用 logistic 压到 0—1", min);
            for (CandidateItem item : items) {
                result.add(withScore(item, round4(sigmoid(item.score()))));
            }
        }
        result.sort(Comparator.comparingDouble(CandidateItem::score).reversed());
        return result;
    }

    /**
     * 按 keepN 截断。keepN 是最终裁决：重排器可能按自己的策略保留更多或更少，
     * 但请求里带着的条数必须生效，否则前端在设置页改小"保留条数"点试跑会看不出变化。
     */
    public static List<CandidateItem> keepTopN(List<CandidateItem> items, int keepN) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        if (keepN <= 0 || items.size() <= keepN) {
            return items;
        }
        return List.copyOf(items.subList(0, keepN));
    }

    /** 转成证据列表：rank 从 1 开始连续 */
    public static List<EvidenceItem> toEvidence(List<CandidateItem> kept) {
        List<EvidenceItem> evidence = new ArrayList<>(kept.size());
        int rank = 1;
        for (CandidateItem candidate : kept) {
            evidence.add(new EvidenceItem(candidate.segId(), candidate.docId(),
                    candidate.lang(), candidate.text(), candidate.translation(),
                    candidate.score(), rank++));
        }
        return evidence;
    }

    private static CandidateItem withScore(CandidateItem item, double score) {
        return new CandidateItem(item.segId(), item.docId(), item.text(),
                item.translation(), score, item.lang());
    }

    private static double sigmoid(double v) {
        return 1.0 / (1.0 + Math.exp(-v));
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
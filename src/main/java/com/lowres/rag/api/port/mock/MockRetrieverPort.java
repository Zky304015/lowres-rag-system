package com.lowres.rag.api.port.mock;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.port.RetrieverPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Mock 召回：按预置分档 + 关键词加权返回 top-k。
 * 目的是让 /api/retrieve、/api/ask、前端证据面板都有结构正确的数据可看。
 * 成员1 实现 HybridRetriever 后，把 app.mock.enabled 置 false 即切到真实实现。
 */
@Component
@ConditionalOnProperty(name = "app.mock.enabled", havingValue = "true", matchIfMissing = true)
public class MockRetrieverPort implements RetrieverPort {

    @Override
    public List<CandidateItem> retrieve(String q, int k) {
        String query = q == null ? "" : q;
        int limit = k <= 0 ? 20 : k;
        return MockCorpus.SEGMENTS.stream()
                .map(seg -> {
                    double score = seg.baseScore() + keywordBoost(query, seg);
                    score = Math.max(0.0, Math.min(1.0, score));
                    return new CandidateItem(seg.segId(), seg.docId(), seg.text(),
                            seg.translation(), round4(score), seg.lang());
                })
                .sorted(Comparator.comparingDouble(CandidateItem::score).reversed())
                .limit(limit)
                .collect(Collectors.toList());
    }

    /** 问句里出现主题词时给对应段加权，模拟双路召回的粗排效果 */
    private double keywordBoost(String query, MockCorpus.Seg seg) {
        double boost = 0.0;
        if (query.contains("海拔") || query.contains("高") || query.contains("kimo")) {
            if ("km-001".equals(seg.segId()) || "km-003".equals(seg.segId())) {
                boost += 0.06;
            }
        }
        if (query.contains("位置") || query.contains("哪里") || query.contains("wapi")) {
            if ("km-002".equals(seg.segId())) {
                boost += 0.06;
            }
        }
        if (query.contains("1889") || query.contains("登顶") || query.contains("kilele")) {
            if ("km-004".equals(seg.segId())) {
                boost += 0.06;
            }
        }
        if (query.contains("冰川") || query.contains("barafu")) {
            if ("km-005".equals(seg.segId())) {
                boost += 0.06;
            }
        }
        return boost;
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
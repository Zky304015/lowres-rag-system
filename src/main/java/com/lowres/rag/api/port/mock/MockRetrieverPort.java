package com.lowres.rag.api.port.mock;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.port.RetrieverPort;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Mock 召回：按预置分档 + 关键词加权返回 top-k。
 * 目的是让 /api/retrieve、/api/ask、前端证据面板都有结构正确的数据可看。
 * 成员1 实现 HybridRetriever 后，把 app.mock.enabled 置 false 即切到真实实现。
 */
public class MockRetrieverPort implements RetrieverPort {

    @Override
    public List<CandidateItem> retrieve(String q, int k) {
        String query = q == null ? "" : q;
        int limit = k <= 0 ? 20 : k;
        boolean lalibelaQuery = isLalibela(query);
        boolean kilimanjaroQuery = isKilimanjaro(query);
        // 两个题材都不沾的问句（现场随手问一句"火星气温多少"）按低分返回：
        // 否则 mock 的基础分照样是 0.9，问答链路会一本正经地用乞力马扎罗的段落回答火星问题，
        // 演示时最容易被抓的就是这一句。压低后置信度落到 confidenceMin 之下，走弃权分支。
        boolean offTopic = !lalibelaQuery && !kilimanjaroQuery;
        return MockCorpus.SEGMENTS.stream()
                .map(seg -> {
                    double score = seg.baseScore() + keywordBoost(query, seg)
                            + topicBoost(seg, lalibelaQuery, kilimanjaroQuery);
                    if (offTopic) {
                        score *= OFF_TOPIC_DAMPING;
                    }
                    score = Math.max(0.0, Math.min(1.0, score));
                    return new CandidateItem(seg.segId(), seg.docId(), seg.text(),
                            seg.translation(), round4(score), seg.lang());
                })
                .sorted(Comparator.comparingDouble(CandidateItem::score).reversed())
                .limit(limit)
                .collect(Collectors.toList());
    }

    /** 与问句无关时的衰减系数：0.9 × 0.35 ≈ 0.32，稳定落在默认 confidenceMin(0.45) 之下 */
    private static final double OFF_TOPIC_DAMPING = 0.35;

    /**
     * 主题分流：mock 语料里有两个互相独立的题材，按问句里的关键词把另一题材压下去。
     * 不这么做的话，问"拉利贝拉有几座教堂"会召回乞力马扎罗的段落（因为它的基础分更高），
     * E4 的两组语种就变成了两组都在答同一批段落，跨语言对比失去意义。
     * 真实系统里这一步由双路召回的语义相似度自然完成，mock 只能靠关键词近似。
     */
    private double topicBoost(MockCorpus.Seg seg, boolean lalibelaQuery, boolean kilimanjaroQuery) {
        boolean isLalibela = "doc-lalibela".equals(seg.docId());
        if (lalibelaQuery && !kilimanjaroQuery) {
            return isLalibela ? 0.08 : -0.35;
        }
        if (kilimanjaroQuery && !lalibelaQuery) {
            return isLalibela ? -0.35 : 0.0;
        }
        return 0.0;
    }

    private boolean isLalibela(String query) {
        String[] markers = {"拉利贝拉", "教堂", "岩石", "埃塞俄比亚", "世界遗产",
                "lalibela", "ላሊበላ", "ቤተ", "አብያተ"};
        for (String marker : markers) {
            if (query.toLowerCase().contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private boolean isKilimanjaro(String query) {
        String[] markers = {"乞力马扎罗", "海拔", "登顶", "冰川", "国家公园", "非洲最高",
                "kilimanjaro", "kimo", "barafu"};
        for (String marker : markers) {
            if (query.toLowerCase().contains(marker)) {
                return true;
            }
        }
        return false;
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

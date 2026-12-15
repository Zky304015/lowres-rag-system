package com.lowres.rag.service.index;

import com.lowres.rag.service.data.BilingualPair;
import com.lowres.rag.service.data.CorpusSegment;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** BM25 and dense-vector fusion with deterministic 0-1 score normalization. */
public class HybridRetriever {
    public static final int DEFAULT_TOP_K = 20;
    public static final double DEFAULT_BM25_WEIGHT = 0.4;
    public static final double DEFAULT_VECTOR_WEIGHT = 0.6;

    private final double bm25Weight;
    private final double vectorWeight;
    private final int defaultTopK;
    private final SentenceEncoder encoder;
    private final Map<String, BilingualPair> pairs = new LinkedHashMap<>();
    private final Map<String, CorpusSegment> segments = new LinkedHashMap<>();
    private Bm25Index bm25Index = new Bm25Index();
    private VectorIndex vectorIndex;

    public HybridRetriever() {
        this(DEFAULT_BM25_WEIGHT, DEFAULT_VECTOR_WEIGHT, DEFAULT_TOP_K);
    }

    public HybridRetriever(double bm25Weight, double vectorWeight) {
        this(bm25Weight, vectorWeight, DEFAULT_TOP_K);
    }

    public HybridRetriever(double bm25Weight, double vectorWeight, int defaultTopK) {
        this(bm25Weight, vectorWeight, defaultTopK, new HashingSentenceEncoder(1024));
    }

    public HybridRetriever(double bm25Weight, double vectorWeight, int defaultTopK,
                           SentenceEncoder encoder) {
        if (bm25Weight < 0 || vectorWeight < 0 || bm25Weight + vectorWeight <= 0) {
            throw new IllegalArgumentException("融合权重必须非负且至少一个大于 0");
        }
        if (defaultTopK <= 0) {
            throw new IllegalArgumentException("topK 必须大于 0");
        }
        double sum = bm25Weight + vectorWeight;
        this.bm25Weight = bm25Weight / sum;
        this.vectorWeight = vectorWeight / sum;
        this.defaultTopK = defaultTopK;
        this.encoder = encoder;
        this.vectorIndex = new VectorIndex(encoder);
    }

    public synchronized void addPairs(Collection<BilingualPair> newPairs) {
        Map<String, BilingualPair> candidatePairs = new LinkedHashMap<>(pairs);
        for (BilingualPair pair : newPairs) {
            validatePair(pair);
            BilingualPair existing = candidatePairs.get(pair.segId());
            if (existing != null && !existing.equals(pair)) {
                throw new IllegalArgumentException("seg_id 冲突: " + pair.segId());
            }
            candidatePairs.put(pair.segId(), pair);
        }

        Map<String, CorpusSegment> candidateSegments = new LinkedHashMap<>();
        Bm25Index candidateBm25 = new Bm25Index();
        VectorIndex candidateVector = new VectorIndex(encoder);
        for (BilingualPair pair : candidatePairs.values()) {
            for (CorpusSegment segment : pair.toSegments()) {
                CorpusSegment previous = candidateSegments.putIfAbsent(segment.segId(), segment);
                if (previous != null && !previous.equals(segment)) {
                    throw new IllegalArgumentException("展开后的 seg_id 冲突: " + segment.segId());
                }
            }
            candidateVector.addPair(pair);
        }
        candidateBm25.addAll(candidateSegments.values());
        pairs.clear();
        pairs.putAll(candidatePairs);
        segments.clear();
        segments.putAll(candidateSegments);
        bm25Index = candidateBm25;
        vectorIndex = candidateVector;
    }

    private void validatePair(BilingualPair pair) {
        if (pair == null || pair.docId() == null || pair.segId() == null
                || pair.sourceLang() == null || pair.targetLang() == null
                || pair.sourceText() == null || pair.targetText() == null
                || pair.docId().isBlank() || pair.segId().isBlank()
                || pair.sourceLang().equalsIgnoreCase(pair.targetLang())) {
            throw new IllegalArgumentException("双语段字段不完整或语种相同");
        }
    }

    public synchronized List<RetrievalResult> retrieve(String query, Integer requestedTopK) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("查询不能为空");
        }
        int topK = requestedTopK == null ? defaultTopK : requestedTopK;
        if (topK <= 0) {
            throw new IllegalArgumentException("topK 必须大于 0");
        }
        List<ScoredSegment> lexical = bm25Weight == 0 ? List.of() : bm25Index.search(query, topK);
        List<ScoredSegment> dense = vectorWeight == 0 ? List.of() : vectorIndex.search(query, topK);
        Map<String, Double> lexicalScores = normalize(lexical);
        // 向量路保留原始余弦，不做按最大值归一化：
        // 归一化会把"这一路里最像的那条"强行抬到 1.0，哪怕它的绝对余弦只有 0.05，
        // 乘上 0.6 权重后仍压过 BM25 命中度 1.0 的条目，导致字面完全匹配的段落排在噪声后面。
        Map<String, Double> denseScores = new HashMap<>();
        for (ScoredSegment scored : dense) {
            denseScores.put(scored.segment().segId(), Math.max(0.0, Math.min(1.0, scored.score())));
        }
        Set<String> candidateIds = new LinkedHashSet<>();
        candidateIds.addAll(lexicalScores.keySet());
        candidateIds.addAll(denseScores.keySet());

        return candidateIds.stream()
                .map(id -> {
                    CorpusSegment segment = segments.get(id);
                    double bm25 = lexicalScores.getOrDefault(id, 0.0);
                    double vector = denseScores.getOrDefault(id, 0.0);
                    double score = bm25Weight * bm25 + vectorWeight * vector;
                    return new RetrievalResult(segment.docId(), segment.segId(), segment.pairId(),
                            segment.text(), segment.lang(), score, bm25, vector);
                })
                .sorted((left, right) -> {
                    int byScore = Double.compare(right.score(), left.score());
                    return byScore != 0 ? byScore : left.segId().compareTo(right.segId());
                })
                .limit(topK)
                .toList();
    }

    public List<RetrievalResult> retrieve(String query) {
        return retrieve(query, null);
    }

    private Map<String, Double> normalize(List<ScoredSegment> results) {
        double maximum = results.stream().mapToDouble(ScoredSegment::score).max().orElse(0.0);
        Map<String, Double> normalized = new HashMap<>();
        if (maximum <= 0.0) {
            return normalized;
        }
        for (ScoredSegment result : results) {
            normalized.put(result.segment().segId(), Math.max(0.0, Math.min(1.0, result.score() / maximum)));
        }
        return normalized;
    }

    public synchronized int size() {
        return segments.size();
    }

    public synchronized int pairCount() {
        return pairs.size();
    }

    public synchronized List<BilingualPair> getPairs() {
        return List.copyOf(pairs.values());
    }

    public double bm25Weight() {
        return bm25Weight;
    }

    public double vectorWeight() {
        return vectorWeight;
    }

    public int defaultTopK() {
        return defaultTopK;
    }
}


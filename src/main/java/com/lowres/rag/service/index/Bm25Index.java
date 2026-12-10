package com.lowres.rag.service.index;

import com.lowres.rag.service.data.CorpusSegment;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** In-memory BM25 index using the standard k1=1.5, b=0.75 parameters. */
public class Bm25Index {
    private static final double K1 = 1.5;
    private static final double B = 0.75;

    private final Map<String, CorpusSegment> documents = new LinkedHashMap<>();
    private final Map<String, List<String>> tokens = new HashMap<>();
    private final Map<String, Map<String, Integer>> postings = new HashMap<>();
    private final Map<String, Integer> lengths = new HashMap<>();
    private double averageLength;

    public void add(CorpusSegment segment) {
        addAll(List.of(segment));
    }

    public void addAll(Collection<CorpusSegment> segments) {
        for (CorpusSegment segment : segments) {
            documents.put(segment.segId(), segment);
        }
        rebuild();
    }

    private void rebuild() {
        tokens.clear();
        postings.clear();
        lengths.clear();
        long totalLength = 0;
        for (CorpusSegment segment : documents.values()) {
            List<String> documentTokens = TextTokenizer.tokenize(segment.text());
            tokens.put(segment.segId(), documentTokens);
            lengths.put(segment.segId(), documentTokens.size());
            totalLength += documentTokens.size();
            Map<String, Integer> frequencies = new HashMap<>();
            for (String token : documentTokens) {
                frequencies.merge(token, 1, Integer::sum);
            }
            for (Map.Entry<String, Integer> frequency : frequencies.entrySet()) {
                postings.computeIfAbsent(frequency.getKey(), ignored -> new HashMap<>())
                        .put(segment.segId(), frequency.getValue());
            }
        }
        averageLength = documents.isEmpty() ? 0.0 : (double) totalLength / documents.size();
    }

    public List<ScoredSegment> search(String query, int topK) {
        if (query == null || query.isBlank() || topK <= 0 || documents.isEmpty()) {
            return List.of();
        }
        Set<String> queryTerms = new HashSet<>(TextTokenizer.tokenize(query));
        Map<String, Double> scores = new HashMap<>();
        int documentCount = documents.size();
        for (String term : queryTerms) {
            Map<String, Integer> termPostings = postings.get(term);
            if (termPostings == null) {
                continue;
            }
            double inverseDocumentFrequency = Math.log(1.0
                    + (documentCount - termPostings.size() + 0.5) / (termPostings.size() + 0.5));
            for (Map.Entry<String, Integer> posting : termPostings.entrySet()) {
                double frequency = posting.getValue();
                double normalization = frequency + K1 * (1.0 - B
                        + B * lengths.get(posting.getKey()) / averageLength);
                scores.merge(posting.getKey(), inverseDocumentFrequency
                        * frequency * (K1 + 1.0) / normalization, Double::sum);
            }
        }
        return scores.entrySet().stream()
                .map(entry -> new ScoredSegment(documents.get(entry.getKey()), entry.getValue()))
                .sorted(scoreOrder())
                .limit(topK)
                .toList();
    }

    static Comparator<ScoredSegment> scoreOrder() {
        return Comparator.comparingDouble(ScoredSegment::score).reversed()
                .thenComparing(scored -> scored.segment().segId());
    }

    public int size() {
        return documents.size();
    }

    public List<String> tokens(String segmentId) {
        return tokens.getOrDefault(segmentId, List.of());
    }
}


package com.lowres.rag.service.index;

import com.lowres.rag.service.data.BilingualPair;
import com.lowres.rag.service.data.CorpusSegment;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Normalized dense vectors with shared bilingual-pair representations. */
public class VectorIndex {
    private final SentenceEncoder encoder;
    private final Map<String, VectorEntry> entries = new LinkedHashMap<>();

    public VectorIndex() {
        this(new HashingSentenceEncoder(1024));
    }

    public VectorIndex(SentenceEncoder encoder) {
        this.encoder = encoder;
    }

    public void addPair(BilingualPair pair) {
        String combined = pair.sourceText() + "\n" + pair.targetText();
        double[] vector = normalized(combined);
        entries.put(pair.sourceSegment().segId(), new VectorEntry(pair.sourceSegment(), vector));
        entries.put(pair.targetSegment().segId(), new VectorEntry(pair.targetSegment(), vector));
    }

    public void add(CorpusSegment segment) {
        entries.put(segment.segId(), new VectorEntry(segment, normalized(segment.text())));
    }

    private double[] normalized(String text) {
        double[] vector = encoder.encode(text);
        if (vector.length != encoder.dimensions()) {
            throw new IllegalArgumentException("编码器返回维度与声明不一致");
        }
        double norm = 0.0;
        for (double value : vector) {
            norm += value * value;
        }
        if (norm == 0.0) {
            return vector;
        }
        norm = Math.sqrt(norm);
        for (int index = 0; index < vector.length; index++) {
            vector[index] /= norm;
        }
        return vector;
    }

    public List<ScoredSegment> search(String query, int topK) {
        if (query == null || query.isBlank() || topK <= 0) {
            return List.of();
        }
        double[] queryVector = normalized(query);
        return entries.values().stream()
                .map(entry -> new ScoredSegment(entry.segment(), Math.max(0.0, dot(queryVector, entry.vector()))))
                .filter(scored -> scored.score() > 0.0)
                .sorted(Bm25Index.scoreOrder())
                .limit(topK)
                .toList();
    }

    private double dot(double[] left, double[] right) {
        double score = 0.0;
        for (int index = 0; index < left.length; index++) {
            score += left[index] * right[index];
        }
        return Math.min(1.0, score);
    }

    public int size() {
        return entries.size();
    }

    public int dimensions() {
        return encoder.dimensions();
    }

    private record VectorEntry(CorpusSegment segment, double[] vector) {
    }
}


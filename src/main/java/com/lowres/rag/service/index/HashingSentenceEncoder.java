package com.lowres.rag.service.index;

import java.text.Normalizer;
import java.util.List;

/** Deterministic local fallback; replace with LaBSE/bge-m3 through SentenceEncoder. */
public class HashingSentenceEncoder implements SentenceEncoder {
    private final int dimensions;

    public HashingSentenceEncoder(int dimensions) {
        if (dimensions <= 0) {
            throw new IllegalArgumentException("向量维度必须大于 0");
        }
        this.dimensions = dimensions;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public double[] encode(String text) {
        double[] vector = new double[dimensions];
        List<String> tokens = TextTokenizer.tokenize(text);
        for (String token : tokens) {
            add(vector, "w:" + token, 1.0);
        }
        String compact = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFC)
                .toLowerCase().replaceAll("\\s+", " ");
        addCharacterNgrams(vector, compact, 3);
        addCharacterNgrams(vector, compact, 4);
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

    private void addCharacterNgrams(double[] vector, String text, int size) {
        int[] codePoints = text.codePoints().toArray();
        if (codePoints.length < size) {
            return;
        }
        for (int start = 0; start + size <= codePoints.length; start++) {
            add(vector, "c" + size + ":" + new String(codePoints, start, size), 0.35);
        }
    }

    private void add(double[] vector, String feature, double weight) {
        int hash = feature.hashCode();
        int index = Math.floorMod(hash, dimensions);
        double sign = (hash & Integer.MIN_VALUE) == 0 ? 1.0 : -1.0;
        vector[index] += sign * weight;
    }
}

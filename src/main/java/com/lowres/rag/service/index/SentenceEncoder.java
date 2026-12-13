package com.lowres.rag.service.index;

public interface SentenceEncoder {
    int dimensions();

    double[] encode(String text);
}

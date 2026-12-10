package com.lowres.rag.service.data;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record BilingualPair(
        @JsonProperty("doc_id") String docId,
        @JsonProperty("seg_id") String segId,
        @JsonProperty("source_lang") String sourceLang,
        @JsonProperty("source_text") String sourceText,
        @JsonProperty("target_lang") String targetLang,
        @JsonProperty("target_text") String targetText
) {
    public CorpusSegment sourceSegment() {
        return new CorpusSegment(docId, segId + ":" + sourceLang, segId, sourceLang, sourceText);
    }

    public CorpusSegment targetSegment() {
        return new CorpusSegment(docId, segId + ":" + targetLang, segId, targetLang, targetText);
    }

    public List<CorpusSegment> toSegments() {
        return List.of(sourceSegment(), targetSegment());
    }

    public BilingualPair withChunk(String chunkId, String sourceChunk, String targetChunk) {
        return new BilingualPair(docId, chunkId, sourceLang, sourceChunk, targetLang, targetChunk);
    }
}

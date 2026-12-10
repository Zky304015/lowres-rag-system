package com.lowres.rag.service.index;

import com.fasterxml.jackson.annotation.JsonProperty;

public record RetrievalResult(
        @JsonProperty("doc_id") String docId,
        @JsonProperty("seg_id") String segId,
        @JsonProperty("pair_id") String pairId,
        String text,
        String lang,
        double score,
        @JsonProperty("bm25_score") double bm25Score,
        @JsonProperty("vector_score") double vectorScore
) {
}

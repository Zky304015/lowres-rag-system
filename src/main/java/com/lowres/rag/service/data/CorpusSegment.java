package com.lowres.rag.service.data;

import com.fasterxml.jackson.annotation.JsonProperty;

public record CorpusSegment(
        @JsonProperty("doc_id") String docId,
        @JsonProperty("seg_id") String segId,
        @JsonProperty("pair_id") String pairId,
        @JsonProperty("lang") String lang,
        @JsonProperty("text") String text
) {
}

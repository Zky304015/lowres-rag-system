package com.lowres.rag.service.index;

import com.lowres.rag.service.data.CorpusSegment;

public record ScoredSegment(CorpusSegment segment, double score) {
}

package com.lowres.rag.service.index;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Computes Recall@5 and MRR, including a separate cross-lingual column. */
public class RecallEvaluator {
    private final ObjectMapper objectMapper;

    public RecallEvaluator() {
        this(new ObjectMapper());
    }

    public RecallEvaluator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public List<EvaluationItem> load(Path evaluationFile) throws IOException {
        List<EvaluationItem> items = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(evaluationFile, StandardCharsets.UTF_8)) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank()) {
                    continue;
                }
                try {
                    items.add(objectMapper.readValue(line, EvaluationItem.class));
                } catch (Exception exception) {
                    throw new IOException("评测集第 " + lineNumber + " 行解析失败", exception);
                }
            }
        }
        return items;
    }

    public EvaluationResult evaluate(HybridRetriever retriever, List<EvaluationItem> items) {
        Accumulator all = new Accumulator();
        Accumulator crossLingual = new Accumulator();
        int skipped = 0;
        for (EvaluationItem item : items) {
            if (item.relevantSegIds() == null || item.relevantSegIds().isEmpty()) {
                skipped++;
                continue;
            }
            Set<String> relevant = new HashSet<>(item.relevantSegIds());
            List<RetrievalResult> results = retriever.retrieve(item.question(), 5);
            int firstRank = 0;
            for (int index = 0; index < results.size(); index++) {
                if (relevant.contains(results.get(index).segId())) {
                    firstRank = index + 1;
                    break;
                }
            }
            all.add(firstRank);
            if (item.crossLingual()) {
                crossLingual.add(firstRank);
            }
        }
        return new EvaluationResult(all.count, all.recall(), all.mrr(), crossLingual.count,
                crossLingual.recall(), crossLingual.mrr(), skipped);
    }

    private static final class Accumulator {
        private int count;
        private int hits;
        private double reciprocalRankSum;

        private void add(int firstRank) {
            count++;
            if (firstRank > 0) {
                hits++;
                reciprocalRankSum += 1.0 / firstRank;
            }
        }

        private double recall() {
            return count == 0 ? 0.0 : (double) hits / count;
        }

        private double mrr() {
            return count == 0 ? 0.0 : reciprocalRankSum / count;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EvaluationItem(
            String question,
            @JsonProperty("relevant_seg_ids") List<String> relevantSegIds,
            @JsonProperty("cross_lingual") boolean crossLingual
    ) {
    }

    public record EvaluationResult(
            int queryCount,
            double recallAt5,
            double mrr,
            int crossLingualQueryCount,
            double crossLingualRecallAt5,
            double crossLingualMrr,
            int skippedEmptyRelevance
    ) {
    }
}

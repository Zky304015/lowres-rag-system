package com.lowres.rag.service.data;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Exports the shared 200-pair snapshot and 30 cross-lingual evaluation questions. */
public class DatasetExporter {
    private final ObjectMapper objectMapper;

    public DatasetExporter() {
        this(new ObjectMapper());
    }

    public DatasetExporter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public ExportResult export(List<BilingualPair> chunks, Path snapshotFile, Path evaluationFile)
            throws IOException {
        List<BilingualPair> snapshot = chunks.stream().limit(200).toList();
        List<EvaluationQuestion> evaluation = snapshot.stream().limit(30)
                .map(pair -> new EvaluationQuestion(
                        pair.sourceText(),
                        pair.targetText(),
                        List.of(pair.targetSegment().segId()),
                        pair.sourceLang(),
                        pair.targetLang(),
                        true))
                .toList();

        writeLines(snapshotFile, snapshot);
        writeLines(evaluationFile, evaluation);
        List<String> warnings = new ArrayList<>();
        if (snapshot.size() < 200) {
            warnings.add("可用 chunk 不足 200，实际导出 " + snapshot.size());
        }
        if (evaluation.size() < 30) {
            warnings.add("可用 chunk 不足 30，实际导出评测题 " + evaluation.size());
        }
        return new ExportResult(snapshot.size(), evaluation.size(), warnings);
    }

    private void writeLines(Path target, List<?> values) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        CorpusProcessor.writeAtomically(target, temporary -> {
            try (BufferedWriter writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                for (Object value : values) {
                    writer.write(objectMapper.writeValueAsString(value));
                    writer.newLine();
                }
            }
        });
    }

    public record EvaluationQuestion(
            String question,
            String answer,
            @JsonProperty("relevant_seg_ids") List<String> relevantSegIds,
            @JsonProperty("query_lang") String queryLang,
            @JsonProperty("answer_lang") String answerLang,
            @JsonProperty("cross_lingual") boolean crossLingual
    ) {
    }

    public record ExportResult(int snapshotSize, int evaluationSize, List<String> warnings) {
        public ExportResult {
            warnings = List.copyOf(warnings);
        }
    }
}

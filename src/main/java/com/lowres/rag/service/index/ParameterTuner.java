package com.lowres.rag.service.index;

import com.lowres.rag.service.data.BilingualPair;
import com.lowres.rag.service.data.CorpusProcessor;
import com.lowres.rag.service.data.ParagraphSplitter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Reproducible parameter sweep; every row contains metrics measured on the same raw corpus. */
public class ParameterTuner {
    private static final double[] BM25_WEIGHTS = {0.0, 0.2, 0.4, 0.6, 0.8, 1.0};
    private static final int[] TOP_K_VALUES = {5, 10, 20, 40};
    private static final int[][] CHUNK_RANGES = {{200, 400}, {150, 300}, {250, 500}};

    public TuningReport tune(Path rawCorpus, Path workingDirectory) throws IOException {
        CorpusProcessor.ProcessingResult baseline = new CorpusProcessor()
                .process(rawCorpus, workingDirectory.resolve("baseline"));
        List<TuningRow> rows = new ArrayList<>();
        for (double weight : BM25_WEIGHTS) {
            HybridRetriever retriever = new HybridRetriever(weight, 1.0 - weight, 20);
            retriever.addPairs(baseline.chunks());
            rows.add(measure("bm25_weight", Double.toString(weight), retriever, baseline.chunks()));
        }
        for (int topK : TOP_K_VALUES) {
            HybridRetriever retriever = new HybridRetriever(0.4, 0.6, topK);
            retriever.addPairs(baseline.chunks());
            rows.add(measure("top_k", Integer.toString(topK), retriever, baseline.chunks()));
        }
        for (int[] range : CHUNK_RANGES) {
            String value = range[0] + "-" + range[1];
            CorpusProcessor.ProcessingResult processed = new CorpusProcessor(
                    new ParagraphSplitter(range[0], range[1]))
                    .process(rawCorpus, workingDirectory.resolve("chunks-" + value));
            HybridRetriever retriever = new HybridRetriever();
            retriever.addPairs(processed.chunks());
            rows.add(measure("chunk_length", value, retriever, processed.chunks()));
        }
        return new TuningReport(rows);
    }

    private TuningRow measure(String parameter, String value, HybridRetriever retriever,
                              List<BilingualPair> chunks) {
        List<RecallEvaluator.EvaluationItem> evaluation = chunks.stream().limit(30)
                .map(chunk -> new RecallEvaluator.EvaluationItem(chunk.sourceText(),
                        List.of(chunk.targetSegment().segId()), true))
                .toList();
        RecallEvaluator.EvaluationResult metrics = new RecallEvaluator().evaluate(retriever, evaluation);
        if (!evaluation.isEmpty()) {
            retriever.retrieve(evaluation.get(0).question(), retriever.defaultTopK());
        }
        long started = System.nanoTime();
        for (RecallEvaluator.EvaluationItem item : evaluation) {
            retriever.retrieve(item.question(), retriever.defaultTopK());
        }
        double averageMillis = evaluation.isEmpty() ? 0.0
                : (System.nanoTime() - started) / 1_000_000.0 / evaluation.size();
        return new TuningRow(parameter, value, chunks.size(), metrics.recallAt5(), metrics.mrr(),
                metrics.crossLingualRecallAt5(), metrics.crossLingualMrr(), averageMillis);
    }

    public record TuningRow(
            String parameter,
            String value,
            int chunkCount,
            double recallAt5,
            double mrr,
            double crossLingualRecallAt5,
            double crossLingualMrr,
            double averageQueryMs
    ) {
    }

    public record TuningReport(List<TuningRow> rows) {
        public TuningReport {
            rows = List.copyOf(rows);
        }
    }
}

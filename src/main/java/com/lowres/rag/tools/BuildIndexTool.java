package com.lowres.rag.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowres.rag.service.data.BilingualPair;
import com.lowres.rag.service.data.CorpusLoader;
import com.lowres.rag.service.index.HybridRetriever;
import com.lowres.rag.service.index.IndexManager;
import com.lowres.rag.service.index.RecallEvaluator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** CLI: BuildIndexTool [--append] <chunks.jsonl> <index-dir> [eval30.jsonl] [report.json]. */
public class BuildIndexTool {
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--tune")) {
            if (args.length != 4) {
                throw new IllegalArgumentException(
                        "用法: BuildIndexTool --tune <raw.jsonl> <work-dir> <report.json>");
            }
            com.lowres.rag.service.index.ParameterTuner.TuningReport tuning =
                    new com.lowres.rag.service.index.ParameterTuner()
                            .tune(Path.of(args[1]), Path.of(args[2]));
            Path output = Path.of(args[3]);
            if (output.getParent() != null) {
                Files.createDirectories(output.getParent());
            }
            String json = new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(tuning);
            Files.writeString(output, json + "\n");
            System.out.println(json);
            return;
        }
        List<String> arguments = new ArrayList<>(Arrays.asList(args));
        boolean append = !arguments.isEmpty() && arguments.get(0).equals("--append");
        if (append) {
            arguments.remove(0);
        }
        if (arguments.size() < 2 || arguments.size() > 4) {
            throw new IllegalArgumentException(
                    "用法: BuildIndexTool [--append] <chunks.jsonl> <index-dir> [eval30.jsonl] [report.json]");
        }

        ObjectMapper objectMapper = new ObjectMapper();
        CorpusLoader.LoadResult loaded = new CorpusLoader(objectMapper).load(Path.of(arguments.get(0)));
        if (!loaded.warnings().isEmpty()) {
            throw new IOException("chunks 输入存在错误: " + loaded.warnings());
        }
        List<BilingualPair> pairs = loaded.entries().stream().map(CorpusLoader.RawEntry::pair).toList();
        IndexManager manager = IndexManager.open(Path.of(arguments.get(1)));
        long started = System.nanoTime();
        IndexManager.ImportResult imported = append ? manager.append(pairs) : manager.reindex(pairs);
        double buildMillis = (System.nanoTime() - started) / 1_000_000.0;

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("mode", append ? "append" : "reindex");
        report.put("import", imported);
        report.put("metadata", manager.currentMetadata());
        report.put("build_ms", buildMillis);
        if (arguments.size() >= 3) {
            RecallEvaluator evaluator = new RecallEvaluator(objectMapper);
            List<RecallEvaluator.EvaluationItem> evaluation = evaluator.load(Path.of(arguments.get(2)));
            HybridRetriever retriever = new HybridRetriever();
            retriever.addPairs(manager.getPairs());
            List<Double> latencies = measureLatencies(retriever, evaluation);
            report.put("evaluation", evaluator.evaluate(retriever, evaluation));
            report.put("query_latency", latencyReport(latencies));
        }
        String json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(report);
        if (arguments.size() == 4) {
            Path output = Path.of(arguments.get(3));
            if (output.getParent() != null) {
                Files.createDirectories(output.getParent());
            }
            Files.writeString(output, json + "\n");
        }
        System.out.println(json);
    }

    private static List<Double> measureLatencies(HybridRetriever retriever,
                                                  List<RecallEvaluator.EvaluationItem> evaluation) {
        if (evaluation.isEmpty()) {
            return List.of();
        }
        retriever.retrieve(evaluation.get(0).question(), 20);
        List<Double> latencies = new ArrayList<>();
        for (RecallEvaluator.EvaluationItem item : evaluation) {
            long started = System.nanoTime();
            retriever.retrieve(item.question(), 20);
            latencies.add((System.nanoTime() - started) / 1_000_000.0);
        }
        return latencies;
    }

    private static Map<String, Object> latencyReport(List<Double> latencies) {
        if (latencies.isEmpty()) {
            return Map.of("query_count", 0);
        }
        List<Double> sorted = latencies.stream().sorted().toList();
        double average = latencies.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        int p95Index = Math.min(sorted.size() - 1, (int) Math.ceil(sorted.size() * 0.95) - 1);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("query_count", sorted.size());
        report.put("average_ms", average);
        report.put("p95_ms", sorted.get(p95Index));
        report.put("max_ms", sorted.get(sorted.size() - 1));
        return report;
    }
}


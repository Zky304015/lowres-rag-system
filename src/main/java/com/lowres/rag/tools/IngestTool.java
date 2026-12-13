package com.lowres.rag.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowres.rag.service.data.CorpusProcessor;
import com.lowres.rag.service.data.DatasetExporter;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** CLI: IngestTool <raw.jsonl> <processed-dir> [snapshot-dir]. */
public class IngestTool {
    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) {
            throw new IllegalArgumentException(
                    "用法: IngestTool <raw.jsonl> <processed-dir> [snapshot-dir]");
        }
        long started = System.nanoTime();
        CorpusProcessor.ProcessingResult result = new CorpusProcessor()
                .process(Path.of(args[0]), Path.of(args[1]));
        DatasetExporter.ExportResult export = null;
        if (args.length == 3) {
            Path snapshotDirectory = Path.of(args[2]);
            export = new DatasetExporter().export(result.chunks(),
                    snapshotDirectory.resolve("snapshot200.jsonl"),
                    snapshotDirectory.resolve("eval30.jsonl"));
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("raw_pairs", result.cleanedPairs().size());
        report.put("flattened_segments", result.segments().size());
        report.put("chunks", result.chunks().size());
        report.put("duplicate_rate", result.cleaningReport().duplicateRate());
        report.put("warnings", result.warnings());
        report.put("elapsed_ms", (System.nanoTime() - started) / 1_000_000.0);
        if (export != null) {
            report.put("snapshot_size", export.snapshotSize());
            report.put("evaluation_size", export.evaluationSize());
            report.put("export_warnings", export.warnings());
        }
        System.out.println(new ObjectMapper().writerWithDefaultPrettyPrinter()
                .writeValueAsString(report));
    }
}


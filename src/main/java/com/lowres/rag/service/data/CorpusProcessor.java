package com.lowres.rag.service.data;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Runs the complete corpus import pipeline and writes its deliverables. */
public class CorpusProcessor {
    private final ObjectMapper objectMapper;
    private final CorpusLoader loader;
    private final TextCleaner cleaner;
    private final ParagraphSplitter splitter;

    public CorpusProcessor() {
        this(new ObjectMapper(), new ParagraphSplitter());
    }

    public CorpusProcessor(ParagraphSplitter splitter) {
        this(new ObjectMapper(), splitter);
    }

    public CorpusProcessor(ObjectMapper objectMapper, ParagraphSplitter splitter) {
        this.objectMapper = objectMapper;
        this.loader = new CorpusLoader(objectMapper);
        this.cleaner = new TextCleaner();
        this.splitter = splitter;
    }

    public ProcessingResult process(Path input, Path outputDirectory) throws IOException {
        CorpusLoader.LoadResult loaded = loader.load(input);
        TextCleaner.CleanResult cleaned = cleaner.clean(loaded.entries());
        ParagraphSplitter.SplitResult split = splitter.split(cleaned.pairs());
        List<CorpusSegment> segments = cleaned.pairs().stream()
                .flatMap(pair -> pair.toSegments().stream())
                .toList();

        Files.createDirectories(outputDirectory);
        writeJsonLinesAtomically(outputDirectory.resolve("segs.jsonl"), segments);
        writeJsonLinesAtomically(outputDirectory.resolve("chunks.jsonl"), split.chunks());

        List<String> warnings = new ArrayList<>();
        warnings.addAll(loaded.warnings());
        warnings.addAll(cleaned.report().warnings());
        warnings.addAll(split.warnings());
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("source", input.toAbsolutePath().toString());
        log.put("raw_data_lines", loaded.dataLines());
        log.put("parsed_lines", loaded.entries().size());
        log.put("cleaned_pairs", cleaned.pairs().size());
        log.put("flattened_segments", segments.size());
        log.put("chunks", split.chunks().size());
        log.put("load_warnings", loaded.warnings());
        log.put("cleaning", cleaned.report());
        log.put("split_warnings", split.warnings());
        writeJsonAtomically(outputDirectory.resolve("cleaning-log.json"), log);

        return new ProcessingResult(cleaned.pairs(), segments, split.chunks(), cleaned.report(), warnings);
    }

    private void writeJsonLinesAtomically(Path target, List<?> rows) throws IOException {
        writeAtomically(target, temporary -> {
            try (BufferedWriter writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                for (Object row : rows) {
                    writer.write(objectMapper.writeValueAsString(row));
                    writer.newLine();
                }
            }
        });
    }

    private void writeJsonAtomically(Path target, Object value) throws IOException {
        writeAtomically(target, temporary -> objectMapper.writerWithDefaultPrettyPrinter()
                .writeValue(temporary.toFile(), value));
    }

    static void writeAtomically(Path target, FileWriterAction action) throws IOException {
        Path temporary = target.resolveSibling(target.getFileName() + "." + UUID.randomUUID() + ".tmp");
        try {
            action.write(temporary);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @FunctionalInterface
    interface FileWriterAction {
        void write(Path path) throws IOException;
    }

    public record ProcessingResult(
            List<BilingualPair> cleanedPairs,
            List<CorpusSegment> segments,
            List<BilingualPair> chunks,
            TextCleaner.CleaningReport cleaningReport,
            List<String> warnings
    ) {
        public ProcessingResult {
            cleanedPairs = List.copyOf(cleanedPairs);
            segments = List.copyOf(segments);
            chunks = List.copyOf(chunks);
            warnings = List.copyOf(warnings);
        }
    }
}

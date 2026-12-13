package com.lowres.rag.service.index;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowres.rag.service.data.BilingualPair;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/** Transactional, versioned persistence for the bilingual retrieval index. */
public class IndexManager {
    private final Path indexDirectory;
    private final Path versionsDirectory;
    private final Path currentFile;
    private final ObjectMapper objectMapper;
    private final double bm25Weight;
    private final double vectorWeight;
    private final int topK;
    private volatile HybridRetriever retriever;
    private volatile IndexMetadata metadata;

    private IndexManager(Path indexDirectory, double bm25Weight, double vectorWeight, int topK)
            throws IOException {
        this.indexDirectory = indexDirectory.toAbsolutePath().normalize();
        this.versionsDirectory = this.indexDirectory.resolve("versions");
        this.currentFile = this.indexDirectory.resolve("CURRENT");
        this.objectMapper = new ObjectMapper();
        this.bm25Weight = bm25Weight;
        this.vectorWeight = vectorWeight;
        this.topK = topK;
        Files.createDirectories(versionsDirectory);
        if (Files.exists(currentFile)) {
            loadCurrent();
        } else {
            retriever = new HybridRetriever(bm25Weight, vectorWeight, topK);
            metadata = new IndexMetadata(0, null, 0, 0, bm25Weight, vectorWeight, topK);
        }
    }

    public static IndexManager open(Path indexDirectory) throws IOException {
        return open(indexDirectory, HybridRetriever.DEFAULT_BM25_WEIGHT,
                HybridRetriever.DEFAULT_VECTOR_WEIGHT, HybridRetriever.DEFAULT_TOP_K);
    }

    public static IndexManager open(Path indexDirectory, double bm25Weight,
                                    double vectorWeight, int topK) throws IOException {
        return new IndexManager(indexDirectory, bm25Weight, vectorWeight, topK);
    }

    private void loadCurrent() throws IOException {
        String versionName = Files.readString(currentFile, StandardCharsets.UTF_8).trim();
        Path versionDirectory = versionsDirectory.resolve(versionName);
        IndexMetadata loadedMetadata = objectMapper.readValue(
                versionDirectory.resolve("metadata.json").toFile(), IndexMetadata.class);
        List<BilingualPair> pairs = readPairs(versionDirectory.resolve("pairs.jsonl"));
        HybridRetriever loaded = new HybridRetriever(bm25Weight, vectorWeight, topK);
        loaded.addPairs(pairs);
        retriever = loaded;
        metadata = loadedMetadata;
    }

    public synchronized ImportResult append(List<BilingualPair> incoming) throws IOException {
        MergeResult merged = merge(retriever.getPairs(), incoming);
        if (merged.pairs().size() == retriever.pairCount()) {
            return new ImportResult(0, merged.skipped(), currentVersion(), merged.warnings());
        }
        commit(merged.pairs());
        return new ImportResult(merged.added(), merged.skipped(), currentVersion(), merged.warnings());
    }

    public synchronized ImportResult reindex(List<BilingualPair> incoming) throws IOException {
        MergeResult merged = merge(List.of(), incoming);
        if (merged.pairs().equals(retriever.getPairs())) {
            return new ImportResult(0, merged.skipped(), currentVersion(), merged.warnings());
        }
        commit(merged.pairs());
        return new ImportResult(merged.added(), merged.skipped(), currentVersion(), merged.warnings());
    }

    private MergeResult merge(List<BilingualPair> existing, List<BilingualPair> incoming) {
        Map<String, BilingualPair> pairs = new LinkedHashMap<>();
        for (BilingualPair pair : existing) {
            pairs.put(pair.segId(), pair);
        }
        int originalSize = pairs.size();
        int skipped = 0;
        List<String> warnings = new ArrayList<>();
        for (BilingualPair pair : incoming) {
            if (pair == null || pair.segId() == null) {
                throw new IllegalArgumentException("双语段及 seg_id 不能为空");
            }
            BilingualPair previous = pairs.get(pair.segId());
            if (previous != null) {
                skipped++;
                if (!previous.equals(pair)) {
                    warnings.add("seg_id 冲突，已保留旧值: " + pair.segId());
                }
                continue;
            }
            pairs.put(pair.segId(), pair);
        }
        return new MergeResult(List.copyOf(pairs.values()), pairs.size() - originalSize, skipped, warnings);
    }

    private void commit(List<BilingualPair> pairs) throws IOException {
        HybridRetriever candidate = new HybridRetriever(bm25Weight, vectorWeight, topK);
        candidate.addPairs(pairs);
        long nextVersion = currentVersion() + 1;
        while (Files.exists(versionDirectory(nextVersion))) {
            nextVersion++;
        }
        IndexMetadata nextMetadata = new IndexMetadata(nextVersion, Instant.now().toString(),
                pairs.size(), candidate.size(), bm25Weight, vectorWeight, topK);
        Path temporary = indexDirectory.resolve(".version-" + UUID.randomUUID() + ".tmp");
        Path destination = versionDirectory(nextVersion);
        boolean destinationCreated = false;
        try {
            Files.createDirectories(temporary);
            writePairs(temporary.resolve("pairs.jsonl"), pairs);
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(
                    temporary.resolve("metadata.json").toFile(), nextMetadata);
            move(temporary, destination, false);
            destinationCreated = true;
            writeCurrent(destination.getFileName().toString());
            retriever = candidate;
            metadata = nextMetadata;
        } catch (IOException | RuntimeException exception) {
            deleteRecursively(temporary);
            if (destinationCreated) {
                deleteRecursively(destination);
            }
            throw exception;
        }
    }

    private void writeCurrent(String versionName) throws IOException {
        Path temporary = indexDirectory.resolve("CURRENT." + UUID.randomUUID() + ".tmp");
        try {
            Files.writeString(temporary, versionName + "\n", StandardCharsets.UTF_8);
            move(temporary, currentFile, true);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void writePairs(Path target, List<BilingualPair> pairs) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            for (BilingualPair pair : pairs) {
                writer.write(objectMapper.writeValueAsString(pair));
                writer.newLine();
            }
        }
    }

    private List<BilingualPair> readPairs(Path input) throws IOException {
        List<BilingualPair> pairs = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(input, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    pairs.add(objectMapper.readValue(line, BilingualPair.class));
                }
            }
        }
        return pairs;
    }

    private void move(Path source, Path target, boolean replace) throws IOException {
        try {
            if (replace) {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
            }
        } catch (AtomicMoveNotSupportedException exception) {
            if (replace) {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(source, target);
            }
        }
    }

    private void deleteRecursively(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private Path versionDirectory(long version) {
        return versionsDirectory.resolve(String.format("v%06d", version));
    }

    public List<RetrievalResult> retrieve(String query, Integer requestedTopK) {
        return retriever.retrieve(query, requestedTopK);
    }

    public List<BilingualPair> getPairs() {
        return retriever.getPairs();
    }

    public long currentVersion() {
        return metadata.version();
    }

    public IndexMetadata currentMetadata() {
        return metadata;
    }

    public List<IndexMetadata> listVersions() throws IOException {
        try (Stream<Path> paths = Files.list(versionsDirectory)) {
            return paths.filter(Files::isDirectory).sorted()
                    .map(path -> {
                        try {
                            return objectMapper.readValue(path.resolve("metadata.json").toFile(),
                                    IndexMetadata.class);
                        } catch (IOException exception) {
                            throw new IllegalStateException("无法读取索引版本: " + path, exception);
                        }
                    }).toList();
        }
    }

    public record IndexMetadata(
            long version,
            String createdAt,
            int pairCount,
            int segmentCount,
            double bm25Weight,
            double vectorWeight,
            int topK
    ) {
    }

    public record ImportResult(int added, int skipped, long version, List<String> warnings) {
        public ImportResult {
            warnings = List.copyOf(warnings);
        }
    }

    private record MergeResult(List<BilingualPair> pairs, int added, int skipped, List<String> warnings) {
    }
}

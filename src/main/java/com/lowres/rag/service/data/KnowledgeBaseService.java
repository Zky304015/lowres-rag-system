package com.lowres.rag.service.data;

import com.lowres.rag.service.index.IndexManager;
import com.lowres.rag.service.index.RetrievalService;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Service;

/** Synchronous import facade with observable progress for the P4 API layer. */
@Service
public class KnowledgeBaseService {
    private final RetrievalService retrievalService;
    private final CorpusProcessor processor;
    private final AtomicReference<ImportProgress> progress =
            new AtomicReference<>(new ImportProgress("idle", 0, 0, 0, List.of()));

    public KnowledgeBaseService(RetrievalService retrievalService) {
        this.retrievalService = retrievalService;
        this.processor = new CorpusProcessor();
        progress.set(new ImportProgress("idle", 0, 0,
                retrievalService.metadata().version(), List.of()));
    }

    public KnowledgeBaseImport importCorpus(Path input, Path processedDirectory) throws IOException {
        progress.set(new ImportProgress("processing", 0, 0, retrievalService.metadata().version(), List.of()));
        try {
            CorpusProcessor.ProcessingResult processed = processor.process(input, processedDirectory);
            progress.set(new ImportProgress("indexing", 0, processed.chunks().size(),
                    retrievalService.metadata().version(), processed.warnings()));
            IndexManager.ImportResult indexed = retrievalService.importChunks(processed.chunks());
            List<String> warnings = new ArrayList<>(processed.warnings());
            warnings.addAll(indexed.warnings());
            progress.set(new ImportProgress("completed", processed.chunks().size(),
                    processed.chunks().size(), indexed.version(), warnings));
            return new KnowledgeBaseImport(processed.segments().size(), processed.chunks().size(),
                    indexed.version(), indexed.added(), indexed.skipped(), warnings);
        } catch (IOException | RuntimeException exception) {
            ImportProgress previous = progress.get();
            progress.set(new ImportProgress("failed", previous.processed(), previous.total(),
                    previous.version(), List.of(String.valueOf(exception.getMessage()))));
            throw exception;
        }
    }

    public IndexManager.ImportResult reindex(Path chunksFile) throws IOException {
        CorpusLoader.LoadResult loaded = new CorpusLoader().load(chunksFile);
        if (!loaded.warnings().isEmpty()) {
            throw new IOException("chunks 输入存在错误: " + loaded.warnings());
        }
        List<BilingualPair> chunks = loaded.entries().stream().map(CorpusLoader.RawEntry::pair).toList();
        progress.set(new ImportProgress("indexing", 0, chunks.size(),
                retrievalService.metadata().version(), List.of()));
        IndexManager.ImportResult result = retrievalService.reindex(chunks);
        progress.set(new ImportProgress("completed", chunks.size(), chunks.size(),
                result.version(), result.warnings()));
        return result;
    }

    public ImportProgress progress() {
        return progress.get();
    }

    public record ImportProgress(
            String stage,
            int processed,
            int total,
            long version,
            List<String> warnings
    ) {
        public ImportProgress {
            warnings = List.copyOf(warnings);
        }
    }

    public record KnowledgeBaseImport(
            int segments,
            int chunks,
            long version,
            int added,
            int skipped,
            List<String> warnings
    ) {
        public KnowledgeBaseImport {
            warnings = List.copyOf(warnings);
        }
    }
}

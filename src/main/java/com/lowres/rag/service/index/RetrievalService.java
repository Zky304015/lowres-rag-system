package com.lowres.rag.service.index;

import com.lowres.rag.service.data.BilingualPair;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** P1 service boundary for the P4 retrieve and knowledge-base controllers. */
@Service
public class RetrievalService {
    private final IndexManager indexManager;

    public RetrievalService(
            @Value("${app.paths.processed:data/processed}") String processedDirectory,
            @Value("${app.retrieve.bm25-weight:0.4}") double bm25Weight,
            @Value("${app.retrieve.vector-weight:0.6}") double vectorWeight,
            @Value("${app.retrieve.top-k:20}") int topK) throws IOException {
        indexManager = IndexManager.open(Path.of(processedDirectory).resolve("index"),
                bm25Weight, vectorWeight, topK);
    }

    public List<RetrievalResult> retrieve(String query, Integer topK) {
        return indexManager.retrieve(query, topK);
    }

    public IndexManager.ImportResult importChunks(List<BilingualPair> chunks) throws IOException {
        return indexManager.append(chunks);
    }

    public IndexManager.ImportResult reindex(List<BilingualPair> chunks) throws IOException {
        return indexManager.reindex(chunks);
    }

    public IndexManager.IndexMetadata metadata() {
        return indexManager.currentMetadata();
    }

    public List<IndexManager.IndexMetadata> versions() throws IOException {
        return indexManager.listVersions();
    }
}

package com.lowres.rag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowres.rag.service.data.BilingualPair;
import com.lowres.rag.service.data.CorpusLoader;
import com.lowres.rag.service.data.CorpusProcessor;
import com.lowres.rag.service.data.DatasetExporter;
import com.lowres.rag.service.data.ParagraphSplitter;
import com.lowres.rag.service.data.TextCleaner;
import com.lowres.rag.service.index.Bm25Index;
import com.lowres.rag.service.index.HybridRetriever;
import com.lowres.rag.service.index.IndexManager;
import com.lowres.rag.service.index.RecallEvaluator;
import com.lowres.rag.service.index.RetrievalResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RetrieveServiceTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @TempDir
    Path temporaryDirectory;

    @Test
    void cleanerReportsLineNumbersDuplicatesAndNoise() {
        BilingualPair pair = pair("one", "Ажилчид гүүр барьж байна", "Workers build a bridge");
        List<CorpusLoader.RawEntry> input = List.of(
                new CorpusLoader.RawEntry(2, pair),
                new CorpusLoader.RawEntry(5, pair),
                new CorpusLoader.RawEntry(8, pair("noise", "https://example.com", "%%%")));
        TextCleaner.CleanResult result = new TextCleaner().clean(input);
        assertEquals(1, result.pairs().size());
        assertEquals(1, result.report().duplicates());
        assertEquals(1, result.report().rejected());
        assertEquals(1.0 / 3.0, result.report().duplicateRate());
        assertTrue(result.report().warnings().stream().anyMatch(warning -> warning.contains("line 5")));
        assertTrue(result.report().warnings().stream().anyMatch(warning -> warning.contains("line 8")));
    }

    @Test
    void splitterCombinesWholeAlignedPairsAndReportsShortTail() {
        String source = "с".repeat(120);
        String target = "a".repeat(120);
        ParagraphSplitter.SplitResult result = new ParagraphSplitter().split(List.of(
                pair("p1", source, target), pair("p2", source, target), pair("p3", source, target)));
        assertEquals(2, result.chunks().size());
        assertEquals(241, result.chunks().get(0).sourceText().codePointCount(0,
                result.chunks().get(0).sourceText().length()));
        assertTrue(result.chunks().get(0).sourceText().contains("\n"));
        assertTrue(result.chunks().get(0).targetText().contains("\n"));
        assertEquals("p3-chunk-2", result.chunks().get(1).segId());
        assertFalse(result.warnings().isEmpty());
    }

    @Test
    void processorWritesRequiredFieldsAndSpecificWarnings() throws Exception {
        BilingualPair pair = pair("one", "Ажилчид гүүр барьж байна", "Workers build a bridge");
        Path input = temporaryDirectory.resolve("raw.jsonl");
        Files.writeString(input, objectMapper.writeValueAsString(pair) + "\n"
                + objectMapper.writeValueAsString(pair) + "\n{bad json}\n");
        CorpusProcessor.ProcessingResult result = new CorpusProcessor()
                .process(input, temporaryDirectory.resolve("processed"));
        assertEquals(2, result.segments().size());
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("line 3")));
        List<String> segments = Files.readAllLines(temporaryDirectory.resolve("processed/segs.jsonl"));
        assertEquals(2, segments.size());
        JsonNode first = objectMapper.readTree(segments.get(0));
        assertTrue(first.hasNonNull("doc_id"));
        assertTrue(first.hasNonNull("seg_id"));
        assertTrue(first.hasNonNull("lang"));
        assertTrue(first.hasNonNull("text"));
        assertTrue(Files.exists(temporaryDirectory.resolve("processed/cleaning-log.json")));
    }

    @Test
    void loaderRejectsInvalidUtf8() throws Exception {
        Path input = temporaryDirectory.resolve("invalid.jsonl");
        Files.write(input, new byte[]{(byte) 0xC3, (byte) 0x28});
        assertThrows(IOException.class, () -> new CorpusLoader().load(input));
    }

    @Test
    void hybridRetrievalFindsCrossLingualTargetAndNormalizesScores() {
        List<BilingualPair> pairs = testPairs();
        HybridRetriever retriever = new HybridRetriever();
        retriever.addPairs(pairs);
        List<RetrievalResult> results = retriever.retrieve(pairs.get(0).sourceText(), 5);
        assertTrue(results.stream().anyMatch(result -> result.segId()
                .equals(pairs.get(0).targetSegment().segId())));
        assertTrue(results.stream().allMatch(result -> result.score() >= 0 && result.score() <= 1));
        for (int index = 1; index < results.size(); index++) {
            assertTrue(results.get(index - 1).score() >= results.get(index).score());
        }
        Bm25Index lexical = new Bm25Index();
        lexical.addAll(pairs.stream().flatMap(pair -> pair.toSegments().stream()).toList());
        assertEquals(pairs.get(0).targetSegment().segId(),
                lexical.search("bridge", 1).get(0).segment().segId());
    }

    @Test
    void indexManagerIsIdempotentRecoverableAndTransactional() throws Exception {
        Path indexDirectory = temporaryDirectory.resolve("index");
        IndexManager manager = IndexManager.open(indexDirectory);
        BilingualPair first = testPairs().get(0);
        BilingualPair second = testPairs().get(1);
        assertEquals(1, manager.append(List.of(first)).version());
        IndexManager.ImportResult duplicate = manager.append(List.of(first));
        assertEquals(0, duplicate.added());
        assertEquals(1, duplicate.skipped());
        assertEquals(1, duplicate.version());
        assertEquals(2, manager.append(List.of(second)).version());
        assertEquals(4, manager.currentMetadata().segmentCount());

        IndexManager reopened = IndexManager.open(indexDirectory);
        assertEquals(2, reopened.currentVersion());
        assertEquals(2, reopened.getPairs().size());
        assertEquals(2, reopened.listVersions().size());
        BilingualPair invalid = new BilingualPair("doc", "bad", "khk", null, "eng", "invalid");
        assertThrows(IllegalArgumentException.class, () -> reopened.append(List.of(invalid)));
        assertEquals(2, reopened.currentVersion());
        assertEquals(2, reopened.getPairs().size());
        assertEquals(2, reopened.listVersions().size());
    }

    @Test
    void recallEvaluatorSeparatesCrossLingualMetrics() {
        HybridRetriever retriever = new HybridRetriever();
        List<BilingualPair> pairs = testPairs();
        retriever.addPairs(pairs);
        RecallEvaluator evaluator = new RecallEvaluator();
        List<RecallEvaluator.EvaluationItem> items = List.of(
                new RecallEvaluator.EvaluationItem(pairs.get(0).sourceText(),
                        List.of(pairs.get(0).targetSegment().segId()), true),
                new RecallEvaluator.EvaluationItem("empty relevance", List.of(), true));
        RecallEvaluator.EvaluationResult result = evaluator.evaluate(retriever, items);
        assertEquals(1, result.queryCount());
        assertEquals(1.0, result.recallAt5());
        assertEquals(0.5, result.mrr());
        assertEquals(1.0, result.crossLingualRecallAt5());
        assertEquals(1, result.skippedEmptyRelevance());
    }

    @Test
    void exporterReportsInsufficientDataInsteadOfInventingRows() throws Exception {
        DatasetExporter.ExportResult result = new DatasetExporter().export(
                List.of(testPairs().get(0)), temporaryDirectory.resolve("snapshot.jsonl"),
                temporaryDirectory.resolve("eval.jsonl"));
        assertEquals(1, result.snapshotSize());
        assertEquals(1, result.evaluationSize());
        assertEquals(2, result.warnings().size());
    }

    private List<BilingualPair> testPairs() {
        return List.of(
                pair("bridge", "Ажилчид шинэ гүүр барьж байна", "Workers are building a new bridge"),
                pair("books", "Сурагчид шинэ ном уншиж байна", "Students are reading new books"),
                pair("weather", "Өнөөдөр цаг агаар сайхан байна", "The weather is pleasant today"));
    }

    private BilingualPair pair(String id, String source, String target) {
        return new BilingualPair("doc", id, "khk_Cyrl", source, "eng_Latn", target);
    }
}


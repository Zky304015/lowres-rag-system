package com.lowres.rag.api.port.wiring;

import com.lowres.rag.api.error.BizException;
import com.lowres.rag.api.error.ErrorCode;
import com.lowres.rag.api.port.KbPort;
import com.lowres.rag.service.data.KnowledgeBaseService;
import com.lowres.rag.service.index.IndexManager;
import com.lowres.rag.service.index.RetrievalService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * M1 知识库口：上传落盘 → {@link KnowledgeBaseService} 清洗切分 → 增量索引。
 *
 * <p>上传内容必须是<b>字节</b>：原 {@link KbPort#importCorpus(String, String, long)} 只拿到
 * 文件名和长度，落不了盘，这也是之前"导入按钮点了没反应"的根因。本类改用带 {@code byte[]}
 * 的重载，读取一律按 UTF-8，避免 Windows 默认 GBK 把中文语料读成乱码。</p>
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "app.integration", name = "enabled", havingValue = "true", matchIfMissing = true)
public class M1KbAdapter implements KbPort {

    private static final Logger log = LoggerFactory.getLogger(M1KbAdapter.class);
    private static final Pattern DOC_ID = Pattern.compile("\"doc_id\"\\s*:\\s*\"([^\"]+)\"");

    private final KnowledgeBaseService knowledgeBase;
    private final RetrievalService retrieval;
    private final Path rawDirectory;
    private final Path processedDirectory;
    private final Path evalSet;

    public M1KbAdapter(KnowledgeBaseService knowledgeBase,
                       RetrievalService retrieval,
                       @Value("${app.paths.raw:data/raw}") String rawDirectory,
                       @Value("${app.paths.processed:data/processed}") String processedDirectory,
                       @Value("${app.paths.eval-set:data/eval/eval_set.jsonl}") String evalSet) {
        this.knowledgeBase = knowledgeBase;
        this.retrieval = retrieval;
        this.rawDirectory = Path.of(rawDirectory);
        this.processedDirectory = Path.of(processedDirectory);
        this.evalSet = Path.of(evalSet);
    }

    @Override
    public KbStats stats() {
        IndexManager.IndexMetadata metadata = retrieval.metadata();
        return new KbStats(
                metadata.segmentCount(),
                countDocuments(),
                countLines(evalSet),
                metadata.createdAt() == null ? "" : metadata.createdAt());
    }

    @Override
    public ImportOutcome importCorpus(String lang, String filename, long bytes) {
        throw new BizException(ErrorCode.KB_IMPORT_FAILED,
                "导入接口必须传文件内容（byte[]），当前只收到长度 " + bytes + " 字节");
    }

    @Override
    public ImportOutcome importCorpus(String lang, String filename, byte[] content) {
        if (content == null || content.length == 0) {
            throw new BizException(ErrorCode.KB_IMPORT_FAILED, "上传文件为空");
        }
        Path target = resolveTarget(filename);
        try {
            Files.createDirectories(rawDirectory);
            Files.write(target, content, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            KnowledgeBaseService.KnowledgeBaseImport result =
                    knowledgeBase.importCorpus(target, processedDirectory);
            log.info("语料导入完成：{}（{} 段 / {} 块，新增 {}，跳过 {}）",
                    target.getFileName(), result.segments(), result.chunks(),
                    result.added(), result.skipped());
            // segments 留 0：由 KbController 用 stats() 统一回填，
            // 保证"导入后段落数"与看板 /api/stats 的 segmentCount 永远同源
            return new ImportOutcome(result.added(), result.skipped(), result.warnings(), List.of(),
                    0, result.chunks());
        } catch (IOException e) {
            throw new BizException(ErrorCode.KB_IMPORT_FAILED,
                    "语料落盘或切分失败：" + e.getMessage(), e);
        }
    }

    @Override
    public ReindexOutcome reindex() {
        Path chunks = processedDirectory.resolve("chunks.jsonl");
        if (!Files.exists(chunks)) {
            throw new BizException(ErrorCode.RETRIEVE_FAILED,
                    "尚未导入语料，找不到 " + chunks.toAbsolutePath());
        }
        long start = System.currentTimeMillis();
        try {
            IndexManager.ImportResult result = knowledgeBase.reindex(chunks);
            long elapsed = System.currentTimeMillis() - start;
            log.info("重建索引完成：新增 {}，跳过 {}，耗时 {}ms",
                    result.added(), result.skipped(), elapsed);
            return new ReindexOutcome("ok", result.added() + result.skipped(), elapsed);
        } catch (IOException e) {
            throw new BizException(ErrorCode.RETRIEVE_FAILED, "重建索引失败：" + e.getMessage(), e);
        }
    }

    private Path resolveTarget(String filename) {
        String safe = filename == null ? "" : filename.replace('\\', '/');
        safe = safe.substring(safe.lastIndexOf('/') + 1).trim();
        if (safe.isBlank()) {
            safe = "corpus-" + System.currentTimeMillis() + ".txt";
        }
        return rawDirectory.resolve(safe);
    }

    /** 文档数：从 segs.jsonl 里数不同的 doc_id，文件不存在时返回 0。 */
    private int countDocuments() {
        Path segs = processedDirectory.resolve("segs.jsonl");
        if (!Files.exists(segs)) {
            return 0;
        }
        Set<String> docs = new LinkedHashSet<>();
        try {
            for (String line : Files.readAllLines(segs, StandardCharsets.UTF_8)) {
                Matcher matcher = DOC_ID.matcher(line);
                if (matcher.find()) {
                    docs.add(matcher.group(1));
                }
            }
        } catch (IOException e) {
            log.debug("统计文档数失败：{}", e.getMessage());
        }
        return docs.size();
    }

    private int countLines(Path file) {
        if (!Files.exists(file)) {
            return 0;
        }
        try (var lines = Files.lines(file, StandardCharsets.UTF_8)) {
            return (int) lines.filter(l -> !l.isBlank()).count();
        } catch (IOException e) {
            return 0;
        }
    }
}

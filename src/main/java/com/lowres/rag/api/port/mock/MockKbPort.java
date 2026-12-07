package com.lowres.rag.api.port.mock;

import com.lowres.rag.api.port.KbPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Mock 知识库：返回固定的统计与导入/重建结果，供 /api/kb/* 与看板联调。
 * 数字与 mock 语料同量级（1000—3000 段），便于前端展示时看到合理的分布。
 */
@Component
@ConditionalOnProperty(name = "app.mock.enabled", havingValue = "true", matchIfMissing = true)
public class MockKbPort implements KbPort {

    private volatile int segments = 1240;
    private volatile String indexTime = "2026-12-07T10:00:00+08:00";

    @Override
    public KbStats stats() {
        return new KbStats(segments, 320, 120, indexTime);
    }

    @Override
    public ImportOutcome importCorpus(String lang, String filename, long bytes) {
        int added = (int) Math.max(1, bytes / 400);
        int skipped = Math.max(0, added / 20);
        segments += added;
        List<String> warnings = new ArrayList<>();
        if (skipped > 0) {
            warnings.add("第 12 行：text 字段缺失，已跳过");
            warnings.add("第 37 行：段落长度少于 30 字，已剔除");
            warnings.add("第 58 行：与已有段落近似重复（汉明距离 2），已跳过");
        }
        return new ImportOutcome(added, skipped, warnings);
    }

    @Override
    public ReindexOutcome reindex() {
        long start = System.currentTimeMillis();
        try {
            // 模拟建索引耗时，避免前端进度条一闪而过
            Thread.sleep(120);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        indexTime = java.time.OffsetDateTime.now().toString();
        return new ReindexOutcome("ok", segments, System.currentTimeMillis() - start);
    }
}
package com.lowres.rag.service.gateway;

import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 知识库状态的网关侧账本。
 * <p>
 * 为什么网关要自己记一份：{@code /api/stats} 里的"最近建索引时间"在前端看板上是个必填展示项，
 * 而 M1 的 {@code KbStats.indexTime} 可能为空（未接入、或他们没维护这个字段）。
 * 与其让看板显示"—"然后去催他们加字段，不如网关自己在每次 reindex/import 成功时记一笔，
 * 他们给了就用他们的，没给就用这份，两种都不会缺值。
 */
@Component
public class KbIndexTracker {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private volatile String lastIndexTime = "";
    private volatile int lastReindexSegmentCount = -1;
    private volatile long lastReindexDurationMs = -1;
    private volatile String lastImportAt = "";
    private volatile int lastImportAdded = 0;
    private volatile int lastImportSkipped = 0;

    public synchronized void recordReindex(int segments, long durationMs) {
        this.lastIndexTime = OffsetDateTime.now().format(ISO);
        this.lastReindexSegmentCount = segments;
        this.lastReindexDurationMs = durationMs;
    }

    public synchronized void recordImport(int added, int skipped) {
        this.lastImportAt = OffsetDateTime.now().format(ISO);
        this.lastImportAdded = added;
        this.lastImportSkipped = skipped;
    }

    /** 最近一次成功建索引的时间，从未建过为空串 */
    public String lastIndexTime() {
        return lastIndexTime;
    }

    public int lastReindexSegmentCount() {
        return lastReindexSegmentCount;
    }

    public long lastReindexDurationMs() {
        return lastReindexDurationMs;
    }

    public String lastImportAt() {
        return lastImportAt;
    }

    public int lastImportAdded() {
        return lastImportAdded;
    }

    public int lastImportSkipped() {
        return lastImportSkipped;
    }
}
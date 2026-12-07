package com.lowres.rag.api.port;

import java.util.List;

/**
 * 知识库端口：由 M1（成员1）实现。
 * <p>
 * 约定：
 * <ul>
 *   <li>importCorpus 重复导入不重复入库，warnings 要能指出具体行号；</li>
 *   <li>reindex 期间旧索引可读，完成后原子切换；</li>
 *   <li>stats 的 segments/questions 直接用于 /api/stats 与前端看板。</li>
 * </ul>
 */
public interface KbPort {

    KbStats stats();

    ImportOutcome importCorpus(String lang, String filename, long bytes);

    ReindexOutcome reindex();

    /**
     * @param segments   段落数
     * @param documents  文档数
     * @param questions  评测集题数
     * @param indexTime  最近一次重建时间（ISO-8601），未建索引为空串
     */
    record KbStats(int segments, int documents, int questions, String indexTime) {
    }

    /**
     * @param added    入库段数
     * @param skipped  跳过段数
     * @param warnings 告警明细（含行号）
     */
    record ImportOutcome(int added, int skipped, List<String> warnings) {
    }

    /**
     * @param status    ok / running / failed
     * @param segments  重建后段数
     * @param elapsedMs 耗时
     */
    record ReindexOutcome(String status, int segments, long elapsedMs) {
    }
}
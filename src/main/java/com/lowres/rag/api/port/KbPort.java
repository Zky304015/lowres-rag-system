package com.lowres.rag.api.port;

import com.lowres.rag.api.dto.KbWarning;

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

    /**
     * 带内容的导入重载：控制器把上传字节原样传下来，由实现方负责按 UTF-8 落盘。
     * <p>
     * 默认实现退化成"只报长度"的老签名，保证既有的 mock 与其他实现不用改；
     * 真实实现（M1）必须覆盖本方法，否则上传的文件落不了盘。
     */
    default ImportOutcome importCorpus(String lang, String filename, byte[] content) {
        return importCorpus(lang, filename, content == null ? 0L : content.length);
    }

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
     * 导入结果。
     * <p>
     * warnings 是"第 12 行：text 字段缺失"这类给人看的文本；
     * details 是同样的信息但行号已拆成字段，给前端表格直接用。
     * 两个都给不算重复：实现方只填得动哪个就填哪个，
     * 网关侧会优先用 details，details 为空时再把 warnings 解析成结构化（见 KbWarning.parse）。
     * 这样成员1 不必为了配合前端去改自己的返回结构。
     *
     * @param added    本次新增的索引条数（块）
     * @param skipped  跳过的条数（重复、过短、字段缺失）
     * @param warnings 告警文本（含行号）
     * @param details  结构化告警，可为空
     * @param segments 本次入库的段落数（与 /api/stats 的 segmentCount 同口径）
     * @param chunks   本次切分出的块数（= 新增 + 跳过里的重复项之外的可索引块）
     */
    record ImportOutcome(int added, int skipped, List<String> warnings, List<KbWarning> details,
                         int segments, int chunks) {

        /** 兼容只返回文本告警的实现 */
        public ImportOutcome(int added, int skipped, List<String> warnings) {
            this(added, skipped, warnings, List.of(), 0, 0);
        }

        /** 兼容尚未区分段落/块的实现：只报索引条数 */
        public ImportOutcome(int added, int skipped, List<String> warnings, List<KbWarning> details) {
            this(added, skipped, warnings, details, 0, 0);
        }

        /** 统一出口：结构化优先，文本兜底 */
        public List<KbWarning> resolvedWarnings() {
            if (details != null && !details.isEmpty()) {
                return details;
            }
            if (warnings == null || warnings.isEmpty()) {
                return List.of();
            }
            List<KbWarning> parsed = new java.util.ArrayList<>(warnings.size());
            for (String warning : warnings) {
                parsed.add(KbWarning.parse(warning));
            }
            return parsed;
        }
    }

    /**
     * @param status    ok / running / failed
     * @param segments  重建后段数
     * @param elapsedMs 耗时
     */
    record ReindexOutcome(String status, int segments, long elapsedMs) {
    }
}
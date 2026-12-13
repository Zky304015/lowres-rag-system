package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 知识库导入响应：added、skipped、segments、chunks、warnings、file
 * <p>
 * warnings 已改为结构化对象 {line,message}，与前端 KBImportResult 一致；
 * 前端之前拿 List&lt;String&gt; 直接渲染会显示 [object Object]，现在能显示"第 N 行：原因"。
 * <p>
 * added/skipped 是<b>索引条数</b>（块），segments 是<b>段落数</b>。
 * 两者此前只返回前者，前端"新增 3"与看板"段落 6"对不上，现在分开给、分开显示。
 *
 * @param added    本次新增的索引条数（块）
 * @param skipped  跳过的条数（重复、过短、字段缺失）
 * @param segments 导入后的段落总数，与 /api/stats 的 segmentCount 同源同口径
 * @param chunks   本次切分出的块数
 * @param warnings 告警明细，指出具体行号
 * @param file     导入的文件名，未带文件时为空串
 */
public record KbImportResponse(int added, int skipped, int segments, int chunks,
                               List<KbWarning> warnings, String file) {

    public KbImportResponse {
        if (warnings == null) {
            warnings = List.of();
        }
        if (file == null) {
            file = "";
        }
        if (segments < 0) {
            segments = 0;
        }
        // 老实现只报索引条数时，块数先用它兜底；段落数由控制器从 stats 回填，取不到就留 0
        if (chunks <= 0) {
            chunks = Math.max(0, added);
        }
    }

    /** 把端口层返回的自由文本告警转成结构化告警 */
    public static KbImportResponse of(int added, int skipped, List<String> rawWarnings, String file) {
        List<KbWarning> converted = rawWarnings == null
                ? List.of()
                : rawWarnings.stream().map(KbWarning::parse).toList();
        return new KbImportResponse(added, skipped, 0, 0, converted, file);
    }

    /** 已经结构化的场景（成员1 直接给 line/message）走这个，不再解析文本 */
    public static KbImportResponse ofStructured(int added, int skipped, List<KbWarning> warnings, String file) {
        return new KbImportResponse(added, skipped, 0, 0,
                warnings == null ? List.of() : warnings, file);
    }

    /** 带段落/块计数的完整版本 */
    public static KbImportResponse ofCounts(int added, int skipped, int segments, int chunks,
                                            List<KbWarning> warnings, String file) {
        return new KbImportResponse(added, skipped, segments, chunks,
                warnings == null ? List.of() : warnings, file);
    }
}
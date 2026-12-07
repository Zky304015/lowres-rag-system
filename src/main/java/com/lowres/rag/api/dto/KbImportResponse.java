package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 知识库导入响应：added、skipped、warnings、file
 * <p>
 * warnings 已改为结构化对象 {line,message}，与前端 KBImportResult 一致；
 * 前端之前拿 List&lt;String&gt; 直接渲染会显示 [object Object]，现在能显示"第 N 行：原因"。
 *
 * @param added    入库段数
 * @param skipped  跳过的段数（重复、过短、字段缺失）
 * @param warnings 告警明细，指出具体行号
 * @param file     导入的文件名，未带文件时为空串
 */
public record KbImportResponse(int added, int skipped, List<KbWarning> warnings, String file) {

    public KbImportResponse {
        if (warnings == null) {
            warnings = List.of();
        }
        if (file == null) {
            file = "";
        }
    }

    /** 把端口层返回的自由文本告警转成结构化告警 */
    public static KbImportResponse of(int added, int skipped, List<String> rawWarnings, String file) {
        List<KbWarning> converted = rawWarnings == null
                ? List.of()
                : rawWarnings.stream().map(KbWarning::parse).toList();
        return new KbImportResponse(added, skipped, converted, file);
    }

    /** 已经结构化的场景（成员1 直接给 line/message）走这个，不再解析文本 */
    public static KbImportResponse ofStructured(int added, int skipped, List<KbWarning> warnings, String file) {
        return new KbImportResponse(added, skipped, warnings == null ? List.of() : warnings, file);
    }
}
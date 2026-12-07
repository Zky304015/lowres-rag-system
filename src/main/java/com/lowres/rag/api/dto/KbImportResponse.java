package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 知识库导入响应：added、skipped、warnings
 *
 * @param added    入库段数
 * @param skipped  跳过的段数（重复、过短、字段缺失）
 * @param warnings 告警明细，需能指出具体行号
 */
public record KbImportResponse(int added, int skipped, List<String> warnings) {
}
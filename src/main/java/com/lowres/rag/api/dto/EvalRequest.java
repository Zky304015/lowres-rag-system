package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 评测请求：setId、systems
 *
 * @param setId   评测集标识，为空则用默认集
 * @param systems 参与评测的系统，默认 b0/b1/b2/ours 四套
 */
public record EvalRequest(String setId, List<String> systems) {
    public EvalRequest {
        if (systems == null || systems.isEmpty()) {
            systems = List.of("b0", "b1", "b2", "ours");
        }
    }
}
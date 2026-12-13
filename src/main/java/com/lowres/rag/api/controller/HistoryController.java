package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.HistoryItem;
import com.lowres.rag.service.history.AskHistoryStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * GET /api/history：最近若干次问答记录，供历史页回看证据与断言。
 * <p>
 * 记录来自进程内的环形缓冲（最多 200 条），重启即清空；
 * 不做持久化是为了不在这三周工期里背一个存储层，演示场景也不需要跨重启回看。
 */
@RestController
@RequestMapping("/api")
public class HistoryController {

    private final AskHistoryStore history;

    public HistoryController(AskHistoryStore history) {
        this.history = history;
    }

    @GetMapping("/history")
    public ApiResponse<List<HistoryItem>> list(
            @RequestParam(value = "limit", required = false, defaultValue = "50") int limit) {
        return ApiResponse.ok(history.recent(limit));
    }
}
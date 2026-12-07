package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.dto.RetrieveRequest;
import com.lowres.rag.api.dto.RetrieveResponse;
import com.lowres.rag.api.port.RetrieverPort;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * POST /api/retrieve：候选召回（双路融合，top-k）。
 * 字段语义由成员1 定，网关只做参数校验、异常包装与降级标记。
 */
@RestController
@RequestMapping("/api")
public class RetrieveController {

    private static final Logger log = LoggerFactory.getLogger(RetrieveController.class);

    private final RetrieverPort retriever;

    public RetrieveController(RetrieverPort retriever) {
        this.retriever = retriever;
    }

    @PostMapping("/retrieve")
    public ApiResponse<RetrieveResponse> retrieve(@Valid @RequestBody RetrieveRequest request) {
        try {
            List<CandidateItem> candidates = retriever.retrieve(request.q(), request.k());
            return ApiResponse.ok(new RetrieveResponse(candidates, false));
        } catch (Exception e) {
            // 索引未就绪等情况返回空列表 + degraded，让前端显示"证据不足"而不是报错
            log.warn("召回失败，返回降级空结果：{}", e.getMessage());
            return ApiResponse.ok(new RetrieveResponse(List.of(), true));
        }
    }
}
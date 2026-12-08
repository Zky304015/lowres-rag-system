package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.RerankRequest;
import com.lowres.rag.api.dto.RerankResponse;
import com.lowres.rag.api.port.RerankerPort;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * POST /api/rerank：候选重排与保留。
 * 超时或异常时按契约返回"原序 + degraded"，不抛 500。
 */
@RestController
@RequestMapping("/api")
public class RerankController {

    private static final Logger log = LoggerFactory.getLogger(RerankController.class);

    private final RerankerPort reranker;

    public RerankController(RerankerPort reranker) {
        this.reranker = reranker;
    }

    @PostMapping("/rerank")
    public ApiResponse<RerankResponse> rerank(@Valid @RequestBody RerankRequest request) {
        try {
            RerankerPort.RerankOutcome outcome = reranker.rerank(request.q(), request.candidates());
            return ApiResponse.ok(new RerankResponse(
                    outcome.kept(), outcome.scores(), outcome.threshold(), outcome.degraded()));
        } catch (Exception e) {
            log.warn("重排失败，返回原序降级结果：{}", e.getMessage());
            List<Double> scores = request.candidates().stream()
                    .map(c -> c.score())
                    .toList();
            return ApiResponse.ok(new RerankResponse(request.candidates(), scores, 0.0, true));
        }
    }
}
package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.CompareDataset;
import com.lowres.rag.service.eval.EvalJobRegistry;
import com.lowres.rag.service.eval.EvalViewBuilder;
import com.lowres.rag.service.eval.model.EvalReport;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/compare：四系统 × 七指标对比 + 逐题明细。
 * <p>
 * 数据源是最近一次<b>已完成</b>的评测任务，不在这里重新跑一遍 —— 跑批是 POST /api/eval 的事，
 * 本接口只负责把已有结果摊成前端表格。
 * 还没有任何完成的评测时返回空数据集而不是错误：前端首屏能正常渲染"暂无数据"，
 * 不会因为访问顺序不同就白屏。
 */
@RestController
@RequestMapping("/api")
public class CompareController {

    private final EvalJobRegistry registry;
    private final EvalViewBuilder viewBuilder;

    public CompareController(EvalJobRegistry registry, EvalViewBuilder viewBuilder) {
        this.registry = registry;
        this.viewBuilder = viewBuilder;
    }

    @GetMapping("/compare")
    public ApiResponse<CompareDataset> compare(
            @RequestParam(value = "setId", required = false) String setId) {
        EvalReport report = registry.latestReport();
        if (report == null) {
            String label = (setId == null || setId.isBlank()) ? "default" : setId;
            return ApiResponse.ok(new CompareDataset(label, 0, java.util.List.of(), java.util.List.of()));
        }
        return ApiResponse.ok(viewBuilder.compare(report));
    }
}
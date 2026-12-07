package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.EvalRequest;
import com.lowres.rag.api.dto.EvalStartResponse;
import com.lowres.rag.api.dto.EvalStatusResponse;
import com.lowres.rag.api.dto.MetricRow;
import com.lowres.rag.service.eval.EvalJobRegistry;
import com.lowres.rag.service.eval.ResultExporter;
import com.lowres.rag.service.eval.model.EvalReport;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * POST /api/eval、GET /api/eval/{runId}：评测任务与进度。
 * 提交即返回 runId，前端按 runId 轮询；跑完自动导出三个结果文件到 reports/。
 */
@RestController
@RequestMapping("/api")
public class EvalController {

    private final EvalJobRegistry registry;
    private final ResultExporter exporter;

    public EvalController(EvalJobRegistry registry, ResultExporter exporter) {
        this.registry = registry;
        this.exporter = exporter;
    }

    @PostMapping("/eval")
    public ApiResponse<EvalStartResponse> start(@RequestBody(required = false) EvalRequest request) {
        EvalRequest body = request == null ? new EvalRequest(null, null) : request;
        String runId = registry.submit(body.setId(), body.systems());
        return ApiResponse.ok(new EvalStartResponse(runId, registry.get(runId).progress()));
    }

    @GetMapping("/eval/{runId}")
    public ApiResponse<EvalStatusResponse> status(@PathVariable("runId") String runId) {
        EvalJobRegistry.Job job = registry.get(runId);
        EvalReport report = job.reportOrNull();
        List<MetricRow> rows = report == null ? List.of() : report.rows();
        return ApiResponse.ok(new EvalStatusResponse(
                runId, job.status(), job.progress(), rows, job.error()));
    }

    /** 导出最近一次完成的评测结果，便于答辩前临时补一次结果文件 */
    @PostMapping("/eval/export")
    public ApiResponse<String> exportLatest() {
        EvalReport report = registry.latestReport();
        if (report == null) {
            return ApiResponse.fail(5002, "还没有已完成的评测任务");
        }
        return ApiResponse.ok(exporter.export(report).toAbsolutePath().toString());
    }
}
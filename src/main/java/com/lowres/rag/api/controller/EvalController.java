package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.EvalProgress;
import com.lowres.rag.api.dto.EvalProgressView;
import com.lowres.rag.api.dto.EvalRequest;
import com.lowres.rag.api.dto.MetricRow;
import com.lowres.rag.service.eval.EvalJobRegistry;
import com.lowres.rag.service.eval.EvalViewBuilder;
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
 * <p>
 * 两个接口返回同一种结构 {@link EvalProgressView}（runId、setId、progress、metrics…），
 * 前端拿 POST 的返回值就能直接画进度条，不用再从嵌套对象里挖一层。
 */
@RestController
@RequestMapping("/api")
public class EvalController {

    private final EvalJobRegistry registry;
    private final ResultExporter exporter;
    private final EvalViewBuilder viewBuilder;

    public EvalController(EvalJobRegistry registry, ResultExporter exporter, EvalViewBuilder viewBuilder) {
        this.registry = registry;
        this.exporter = exporter;
        this.viewBuilder = viewBuilder;
    }

    @PostMapping("/eval")
    public ApiResponse<EvalProgressView> start(@RequestBody(required = false) EvalRequest request) {
        EvalRequest body = request == null ? new EvalRequest(null, null) : request;
        String runId = registry.submit(body.setId(), body.systems());
        return ApiResponse.ok(view(runId, registry.get(runId)));
    }

    @GetMapping("/eval/{runId}")
    public ApiResponse<EvalProgressView> status(@PathVariable("runId") String runId) {
        return ApiResponse.ok(view(runId, registry.get(runId)));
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

    /** 任务状态快照 → 前端结构 */
    private EvalProgressView view(String runId, EvalJobRegistry.Job job) {
        EvalProgress raw = job.progress();
        EvalReport report = job.reportOrNull();
        List<MetricRow> rows = report == null
                ? List.of()
                : viewBuilder.displayRows(report.rows());
        return new EvalProgressView(
                runId,
                report != null ? report.setId() : job.setId(),
                raw.percent(),
                rows,
                job.status(),
                raw.stage(),
                raw.done(),
                raw.total(),
                job.error()
        );
    }
}
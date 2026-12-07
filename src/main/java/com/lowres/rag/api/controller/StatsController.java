package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.StatsResponse;
import com.lowres.rag.api.port.KbPort;
import com.lowres.rag.config.AppProperties;
import com.lowres.rag.service.eval.AnswerMetricsRecorder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/stats：段落数、题数、延迟、弃权率。
 * 前端看板与课程报告里的"运行状态"数字都取自这里，口径与评测指标保持一致。
 */
@RestController
@RequestMapping("/api")
public class StatsController {

    private final KbPort kb;
    private final AnswerMetricsRecorder metrics;
    private final AppProperties props;

    public StatsController(KbPort kb, AnswerMetricsRecorder metrics, AppProperties props) {
        this.kb = kb;
        this.metrics = metrics;
        this.props = props;
    }

    @GetMapping("/stats")
    public ApiResponse<StatsResponse> stats() {
        KbPort.KbStats kbStats;
        try {
            kbStats = kb.stats();
        } catch (Exception e) {
            // 知识库未接入时仍返回运行期统计，避免看板整页报错
            kbStats = new KbPort.KbStats(0, 0, 0, "");
        }
        return ApiResponse.ok(new StatsResponse(
                kbStats.segments(),
                kbStats.documents(),
                kbStats.questions(),
                metrics.avgLatencyMs(),
                metrics.abstainRate(),
                metrics.recent24hQuestions(),
                kbStats.indexTime(),
                props.getMock().isEnabled()
        ));
    }
}
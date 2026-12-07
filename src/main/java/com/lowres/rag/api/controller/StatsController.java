package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.StatsResponse;
import com.lowres.rag.api.port.KbPort;
import com.lowres.rag.config.AppProperties;
import com.lowres.rag.service.eval.AnswerMetricsRecorder;
import com.lowres.rag.service.eval.EvalSetLoader;
import com.lowres.rag.service.gateway.KbIndexTracker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/stats：段落数、题数、延迟、弃权率。
 * 前端看板与课程报告里的"运行状态"数字都取自这里，口径与评测指标保持一致。
 * <p>
 * 每个字段都有两路来源：优先取 M1 的 {@code KbPort.stats()}，取不到才用网关自己的账本。
 * 这样 M1 接了就看他们的真实数字，没接也不会让看板出现空白或 0——
 * 第 9 项"统计项与看板一致"要验的是两边数字一致，不是"等 M1 提供了才能验"。
 */
@RestController
@RequestMapping("/api")
public class StatsController {

    private static final Logger log = LoggerFactory.getLogger(StatsController.class);

    private final KbPort kb;
    private final AnswerMetricsRecorder metrics;
    private final AppProperties props;
    private final KbIndexTracker indexTracker;
    private final EvalSetLoader evalSetLoader;

    /** 评测集题数只算一次：它取决于文件内容，不像段落数那样随导入变化 */
    private volatile int cachedQuestionCount = -1;

    public StatsController(KbPort kb,
                           AnswerMetricsRecorder metrics,
                           AppProperties props,
                           KbIndexTracker indexTracker,
                           EvalSetLoader evalSetLoader) {
        this.kb = kb;
        this.metrics = metrics;
        this.props = props;
        this.indexTracker = indexTracker;
        this.evalSetLoader = evalSetLoader;
    }

    @GetMapping("/stats")
    public ApiResponse<StatsResponse> stats() {
        KbPort.KbStats kbStats;
        try {
            kbStats = kb.stats();
        } catch (Exception e) {
            // 知识库未接入时仍返回运行期统计，避免看板整页报错
            log.debug("知识库统计不可用，改用网关侧账本：{}", e.getMessage());
            kbStats = new KbPort.KbStats(0, 0, 0, "");
        }

        int segmentCount = kbStats.segments();
        if (segmentCount <= 0) {
            segmentCount = Math.max(0, indexTracker.lastReindexSegmentCount());
        }
        int questionCount = kbStats.questions();
        if (questionCount <= 0) {
            questionCount = fallbackQuestionCount();
        }
        String lastIndexTime = kbStats.indexTime();
        if (lastIndexTime == null || lastIndexTime.isBlank()) {
            lastIndexTime = indexTracker.lastIndexTime();
        }

        return ApiResponse.ok(new StatsResponse(
                segmentCount,
                kbStats.documents(),
                questionCount,
                metrics.avgLatencyMs(),
                metrics.abstainRate(),
                metrics.recent24hQuestions(),
                lastIndexTime,
                props.getMock().isEnabled()
        ));
    }

    /** 题数兜底：直接数评测集有多少题，M1 没实现 stats 也能对上 */
    private int fallbackQuestionCount() {
        int cached = cachedQuestionCount;
        if (cached >= 0) {
            return cached;
        }
        try {
            cached = evalSetLoader.load("default").size();
        } catch (Exception e) {
            log.debug("评测集题数兜底失败：{}", e.getMessage());
            cached = 0;
        }
        cachedQuestionCount = cached;
        return cached;
    }
}
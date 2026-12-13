package com.lowres.rag.service.eval;

import com.lowres.rag.api.dto.EvalProgress;
import com.lowres.rag.api.error.BizException;
import com.lowres.rag.api.error.ErrorCode;
import com.lowres.rag.service.eval.model.EvalReport;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 评测任务表：POST /api/eval 立刻返回 runId，实际跑批在后台单线程执行，
 * 前端按 GET /api/eval/{runId} 轮询进度。
 * <p>
 * 为什么单线程：本地模型推理抢显存，并发跑两套系统只会让 P95 延迟失真；
 * 需求也只要求"一键跑完"，不要求并发。
 */
@Component
public class EvalJobRegistry {

    private static final Logger log = LoggerFactory.getLogger(EvalJobRegistry.class);

    private final EvalRunner runner;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final AtomicInteger sequence = new AtomicInteger();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "eval-worker");
        thread.setDaemon(true);
        return thread;
    });

    public EvalJobRegistry(EvalRunner runner) {
        this.runner = runner;
    }

    /** 提交任务，立刻返回 runId */
    public String submit(String setId, List<String> systems) {
        String runId = "run-" + System.currentTimeMillis() + "-" + sequence.incrementAndGet();
        Job job = new Job(setId == null ? "" : setId);
        jobs.put(runId, job);
        executor.submit(() -> {
            try {
                EvalReport report = runner.run(runId, setId, systems, job::update);
                job.finish(report);
            } catch (Exception e) {
                log.error("评测任务失败 {}", runId, e);
                job.fail(e instanceof BizException biz ? biz.getMessage() : String.valueOf(e.getMessage()));
            }
        });
        log.info("评测任务已提交 {}", runId);
        return runId;
    }

    public Job get(String runId) {
        Job job = jobs.get(runId);
        if (job == null) {
            throw new BizException(ErrorCode.EVAL_RUN_NOT_FOUND, "评测任务不存在：" + runId);
        }
        return job;
    }

    /** 最近一次完成的报告，供导出与报告引用 */
    public EvalReport latestReport() {
        return jobs.values().stream()
                .map(Job::reportOrNull)
                .filter(java.util.Objects::nonNull)
                .max((a, b) -> Long.compare(a.finishedAt(), b.finishedAt()))
                .orElse(null);
    }

    public int runningCount() {
        return (int) jobs.values().stream().filter(j -> "running".equals(j.status())).count();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /** 单个任务的状态快照 */
    public static class Job {

        private volatile String status = "running";
        private volatile EvalProgress progress = EvalProgress.idle();
        private volatile EvalReport report;
        private volatile String error = "";
        private final String setId;

        Job(String setId) {
            this.setId = setId;
        }

        public String setId() {
            return setId;
        }

        void update(EvalProgress next) {
            this.progress = next;
        }

        void finish(EvalReport report) {
            this.report = report;
            this.progress = new EvalProgress("done", 100, report.records().size(), report.records().size());
            this.status = "done";
        }

        void fail(String message) {
            this.error = message;
            this.status = "failed";
            this.progress = new EvalProgress("failed", progress.percent(), progress.done(), progress.total());
        }

        public String status() {
            return status;
        }

        public EvalProgress progress() {
            return progress;
        }

        public String error() {
            return error;
        }

        public EvalReport reportOrNull() {
            return report;
        }
    }
}
package com.lowres.rag.service.eval;

import org.springframework.stereotype.Component;

import java.util.Iterator;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.LongAdder;

/**
 * 运行期答题统计：/api/stats 与前端看板的延迟、弃权率都取自这里。
 * 目前只做进程内累计，重启清零；若要持久化，后续接 run 表即可（结构已按 run 表设计）。
 */
@Component
public class AnswerMetricsRecorder {

    private static final long DAY_MS = 24L * 60 * 60 * 1000;

    private final LongAdder totalAnswers = new LongAdder();
    private final LongAdder abstainedAnswers = new LongAdder();
    private final LongAdder latencySum = new LongAdder();

    /** 每项：[时间戳, 延迟毫秒]，用于"近 24 小时答题数" */
    private final ConcurrentLinkedDeque<long[]> recent = new ConcurrentLinkedDeque<>();

    public void record(long latencyMs, boolean abstained) {
        totalAnswers.increment();
        latencySum.add(Math.max(0, latencyMs));
        if (abstained) {
            abstainedAnswers.increment();
        }
        recent.addLast(new long[]{System.currentTimeMillis(), latencyMs});
        prune();
    }

    public long totalAnswers() {
        return totalAnswers.sum();
    }

    public double abstainRate() {
        long total = totalAnswers.sum();
        return total == 0 ? 0.0 : Math.round(abstainedAnswers.sum() * 10000.0 / total) / 10000.0;
    }

    public long avgLatencyMs() {
        long total = totalAnswers.sum();
        return total == 0 ? 0 : latencySum.sum() / total;
    }

    public int recent24hQuestions() {
        prune();
        return recent.size();
    }

    private void prune() {
        long deadline = System.currentTimeMillis() - DAY_MS;
        Iterator<long[]> it = recent.iterator();
        while (it.hasNext()) {
            if (it.next()[0] < deadline) {
                it.remove();
            } else {
                break;
            }
        }
    }
}
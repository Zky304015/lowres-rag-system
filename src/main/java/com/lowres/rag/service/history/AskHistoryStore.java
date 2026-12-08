package com.lowres.rag.service.history;

import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.dto.HistoryItem;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 问答历史：内存环形记录，供 GET /api/history 回看。
 * <p>
 * 为什么放内存不落库：三周工期里"能回看最近 N 条"已够演示与答辩，
 * 引入存储层只会增加部署负担；记录随进程消失，重启即清空。
 * 容量固定 200 条，超出后丢弃最旧的。
 */
@Component
public class AskHistoryStore {

    private static final int CAPACITY = 200;

    private final Deque<HistoryItem> items = new ConcurrentLinkedDeque<>();
    private final AtomicLong sequence = new AtomicLong();

    /** 记录一次问答，返回记录号 */
    public String append(String q, String lang, String system, String answer,
                         double confidence, boolean abstained, long latencyMs,
                         List<EvidenceItem> evidence, List<ClaimItem> claims) {
        String id = "h-" + System.currentTimeMillis() + "-" + sequence.incrementAndGet();
        HistoryItem item = new HistoryItem(
                id, q, lang, system, answer, confidence, abstained,
                OffsetDateTime.now().toString(), latencyMs, evidence, claims);
        items.addFirst(item);
        while (items.size() > CAPACITY) {
            items.pollLast();
        }
        return id;
    }

    /** 最近 limit 条，新的在前 */
    public List<HistoryItem> recent(int limit) {
        int max = limit <= 0 ? 50 : limit;
        List<HistoryItem> snapshot = new ArrayList<>(items);
        return snapshot.size() <= max ? snapshot : new ArrayList<>(snapshot.subList(0, max));
    }

    public int size() {
        return items.size();
    }

    public void clear() {
        items.clear();
    }
}
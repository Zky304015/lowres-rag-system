package com.lowres.rag.api.port.wiring;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.port.RetrieverPort;
import com.lowres.rag.service.index.RetrievalResult;
import com.lowres.rag.service.index.RetrievalService;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * M1 召回口：把 {@link RetrievalService} 的混合召回结果翻译成网关的 {@link CandidateItem}。
 *
 * <p>字段映射：{@code seg_id → segId}、{@code doc_id → docId}、{@code text → text}、
 * {@code lang → lang}、{@code score → score}。M1 的检索结果不带译文，
 * {@code translation} 留空，由 M3 用原文校验。</p>
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "app.integration", name = "enabled", havingValue = "true", matchIfMissing = true)
public class M1RetrieverAdapter implements RetrieverPort {

    private static final Logger log = LoggerFactory.getLogger(M1RetrieverAdapter.class);

    private final RetrievalService retrieval;

    public M1RetrieverAdapter(RetrievalService retrieval) {
        this.retrieval = retrieval;
    }

    @Override
    public List<CandidateItem> retrieve(String q, int k) {
        if (q == null || q.isBlank()) {
            return List.of();
        }
        List<RetrievalResult> hits = retrieval.retrieve(q, k <= 0 ? null : k);
        if (hits == null || hits.isEmpty()) {
            log.debug("召回为空：q={}", q);
            return List.of();
        }
        List<CandidateItem> items = new ArrayList<>(hits.size());
        for (RetrievalResult hit : hits) {
            items.add(new CandidateItem(
                    hit.segId(),
                    hit.docId(),
                    hit.text(),
                    null,
                    hit.score(),
                    hit.lang()));
        }
        return items;
    }
}

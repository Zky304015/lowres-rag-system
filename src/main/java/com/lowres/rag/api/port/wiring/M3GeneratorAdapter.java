package com.lowres.rag.api.port.wiring;

import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.port.GeneratorPort;
import com.lowres.rag.service.check.Claim;
import com.lowres.rag.service.generate.AnswerOutcome;
import com.lowres.rag.service.generate.Evidence;
import com.lowres.rag.service.generate.VerifiedAnswerService;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * M3 生成口：直接用编译期类型调 {@link VerifiedAnswerService#answer(String, String, List)}，
 * 不再走 M3Bridge 的反射路径。
 *
 * <p>这样做的收益是接口在编译期就锁死：M3 改签名、改包名，这里立刻编译失败，
 * 而不是像反射那样等到运行时静默退回 mock。</p>
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "app.integration", name = "enabled", havingValue = "true", matchIfMissing = true)
public class M3GeneratorAdapter implements GeneratorPort {

    private final VerifiedAnswerService service;

    public M3GeneratorAdapter(VerifiedAnswerService service) {
        this.service = service;
    }

    @Override
    public GeneratedAnswer generate(String q, String lang, List<EvidenceItem> evidence, String system) {
        List<Evidence> evidences = toEvidence(evidence);
        AnswerOutcome outcome = service.answer(q, lang == null ? "" : lang, evidences);
        List<Integer> citations = citations(outcome, evidence);
        double confidence = outcome.confidence();
        if (outcome.abstained()) {
            return new GeneratedAnswer("", citations, confidence, false, true);
        }
        return new GeneratedAnswer(outcome.answer(), citations, confidence, false, false);
    }

    /** 网关 DTO → M3 领域对象；字段顺序与 {@link Evidence} 的 record 定义一致。 */
    static List<Evidence> toEvidence(List<EvidenceItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<Evidence> evidences = new ArrayList<>(items.size());
        for (EvidenceItem item : items) {
            if (item == null) {
                continue;
            }
            evidences.add(new Evidence(
                    item.segId(),
                    item.docId(),
                    item.text(),
                    item.translation(),
                    item.score(),
                    item.lang()));
        }
        return evidences;
    }

    /**
     * 角标口径：返回证据序号（从 1 开始，对应前端 citations[rank-1]）。
     * 只统计"断言命中的证据"，去重后按证据顺序排列。
     */
    private static List<Integer> citations(AnswerOutcome outcome, List<EvidenceItem> evidence) {
        if (outcome.claims().isEmpty() || evidence == null || evidence.isEmpty()) {
            return List.of();
        }
        Set<Integer> ranks = new LinkedHashSet<>();
        for (Claim claim : outcome.claims()) {
            String segId = claim.bestSegId();
            if (segId == null || segId.isBlank()) {
                continue;
            }
            for (int i = 0; i < evidence.size(); i++) {
                EvidenceItem item = evidence.get(i);
                if (item != null && segId.equals(item.segId())) {
                    ranks.add(item.rank() > 0 ? item.rank() : i + 1);
                    break;
                }
            }
        }
        List<Integer> ordered = new ArrayList<>(ranks);
        ordered.sort(Integer::compareTo);
        return ordered;
    }
}

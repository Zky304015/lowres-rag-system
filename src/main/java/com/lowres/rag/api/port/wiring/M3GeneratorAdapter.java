package com.lowres.rag.api.port.wiring;

import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.port.GeneratorPort;
import com.lowres.rag.service.check.Claim;
import com.lowres.rag.service.generate.AnswerOutcome;
import com.lowres.rag.service.generate.Evidence;
import com.lowres.rag.service.generate.LlmClient;
import com.lowres.rag.service.generate.PromptBuilder;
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

    private static final String B0 = "b0";

    private final VerifiedAnswerService service;
    private final LlmClient llm;
    private final PromptBuilder prompts;

    public M3GeneratorAdapter(VerifiedAnswerService service, LlmClient llm, PromptBuilder prompts) {
        this.service = service;
        this.llm = llm;
        this.prompts = prompts;
    }

    @Override
    public GeneratedAnswer generate(String q, String lang, List<EvidenceItem> evidence, String system) {
        if ((evidence == null || evidence.isEmpty()) && B0.equalsIgnoreCase(system)) {
            return parametric(q, lang);
        }
        List<Evidence> evidences = toEvidence(evidence);
        AnswerOutcome outcome = service.answer(q, lang == null ? "" : lang, evidences);
        List<Integer> citations = citations(outcome, evidence);
        double confidence = outcome.confidence();
        if (outcome.abstained()) {
            return new GeneratedAnswer("", citations, confidence, false, true);
        }
        return new GeneratedAnswer(outcome.answer(), citations, confidence, false, false);
    }

    /**
     * B0 基线：不给任何检索证据，只凭模型参数知识作答（{@link GeneratorPort} 的约定）。
     *
     * <p>旧实现把空证据直接交给 {@link VerifiedAnswerService}，而后者"无证据即弃权"，
     * 于是真实模型路径下 B0 恒弃权，主对比里的"原生 LLM"一行全是 0，对照组形同虚设。</p>
     */
    private GeneratedAnswer parametric(String q, String lang) {
        if (!llm.available()) {
            // 没配模型时无法真正做参数知识作答，如实标记弃权
            return new GeneratedAnswer("", List.of(), 0, true, true);
        }
        PromptBuilder.PromptBundle prompt = prompts.buildParametric(q, lang == null ? "" : lang);
        return llm.chat(prompt.system(), prompt.user())
                .map(text -> new GeneratedAnswer(text, List.of(), 0, false, false))
                .orElseGet(() -> new GeneratedAnswer("", List.of(), 0, true, true));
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

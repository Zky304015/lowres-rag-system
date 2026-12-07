package com.lowres.rag.api.port.mock;

import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.port.GeneratorPort;
import com.lowres.rag.config.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Mock 生成：按证据拼装带角标的目标语答案。
 * <p>
 * 特意保留两种可演示行为：
 * <ul>
 *   <li>B0（无检索）给出一个"流畅但事实错误"的答案，用来演示校验分支能抓出矛盾；</li>
 *   <li>无证据时（ours/b1/b2）直接弃权，用来演示弃权路径。</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "app.mock.enabled", havingValue = "true", matchIfMissing = true)
public class MockGeneratorPort implements GeneratorPort {

    private static final String ABSTAIN_ANSWER = "现有资料不足以回答该问题。";

    private final AppProperties props;

    public MockGeneratorPort(AppProperties props) {
        this.props = props;
    }

    @Override
    public GeneratedAnswer generate(String q, String lang, List<EvidenceItem> evidence, String system) {
        simulateSlow();
        boolean noRetrieval = "b0".equalsIgnoreCase(system);

        if (evidence == null || evidence.isEmpty()) {
            if (noRetrieval) {
                // 参数知识作答：数值与地点都有误，供校验分支抓矛盾
                return new GeneratedAnswer(
                        "乞力马扎罗山位于肯尼亚境内，海拔约4895米，是非洲第二高峰。",
                        List.of(), 0.66, false, false);
            }
            return new GeneratedAnswer(ABSTAIN_ANSWER, List.of(), 0.12, false, true);
        }

        StringBuilder answer = new StringBuilder();
        List<Integer> citations = new ArrayList<>();
        int used = Math.min(evidence.size(), 3);
        for (int i = 0; i < used; i++) {
            EvidenceItem item = evidence.get(i);
            String sentence = firstSentence(item.translation());
            if (sentence.isBlank()) {
                continue;
            }
            answer.append(sentence).append(circled(item.index())).append("。");
            citations.add(item.index());
        }
        if (answer.isEmpty()) {
            return new GeneratedAnswer(ABSTAIN_ANSWER, List.of(), 0.12, false, true);
        }

        double confidence = "ours".equalsIgnoreCase(system) ? 0.82 : 0.74;
        return new GeneratedAnswer(answer.toString(), citations, confidence, false, false);
    }

    /**
     * 模拟推理耗时，用于验证网关超时降级。
     * 被打断时抛出异常，让调用方的 Future 走异常分支，与真实超时行为一致。
     */
    private void simulateSlow() {
        long slowMs = props.getMock().getSlowMs();
        if (slowMs <= 0) {
            return;
        }
        try {
            Thread.sleep(slowMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("模拟生成被中断", e);
        }
    }

    /** 取译文第一句，避免答案过长 */
    private String firstSentence(String text) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        int cut = indexOfAny(trimmed, "。！？；");
        String sentence = cut > 0 ? trimmed.substring(0, cut) : trimmed;
        return sentence.replaceAll("[。！？；]+$", "");
    }

    private int indexOfAny(String text, String marks) {
        int best = -1;
        for (int i = 0; i < text.length(); i++) {
            if (marks.indexOf(text.charAt(i)) >= 0) {
                best = i;
                break;
            }
        }
        return best;
    }

    /** 1→①，2→②…，超出 20 用 [n] 兜底 */
    private String circled(int n) {
        if (n >= 1 && n <= 20) {
            return String.valueOf((char) ('\u2460' + n - 1));
        }
        return "[" + n + "]";
    }
}
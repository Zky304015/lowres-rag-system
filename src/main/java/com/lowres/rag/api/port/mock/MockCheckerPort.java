package com.lowres.rag.api.port.mock;

import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimLabel;
import com.lowres.rag.api.dto.ClaimSpan;
import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.port.CheckerPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mock 校验：句切分 + 数值包含匹配 + 字符重合度，产出三档标签与证据定位。
 * <p>
 * 规则刻意做得可解释，便于演示"矛盾断言被发现"：
 * <ul>
 *   <li>断言里的数字在证据中找不到 → contradict，并定位到证据里最接近的数值；</li>
 *   <li>断言与某条证据有足够字符重合 → support，span 指向该证据；</li>
 *   <li>其余 → unsupported，span 为 none。</li>
 * </ul>
 * 真实实现由成员3 用"规则层 + 语义层 + 回译一致性"三层校验替换。
 */
@Component
@ConditionalOnProperty(name = "app.mock.enabled", havingValue = "true", matchIfMissing = true)
public class MockCheckerPort implements CheckerPort {

    private static final Pattern NUMBER = Pattern.compile("\\d[\\d,.]*");
    private static final Pattern SENTENCE_CUT = Pattern.compile("[。！？；]");

    @Override
    public List<ClaimItem> check(String answer, List<EvidenceItem> evidence) {
        List<ClaimItem> claims = new ArrayList<>();
        if (answer == null || answer.isBlank()) {
            return claims;
        }
        List<EvidenceItem> items = evidence == null ? List.of() : evidence;

        String[] sentences = SENTENCE_CUT.split(answer);
        int id = 1;
        for (String raw : sentences) {
            String sentence = raw.replaceAll("[①②③④⑤⑥⑦⑧⑨⑩]", "").trim();
            if (sentence.length() < 4) {
                continue;
            }
            claims.add(judge(id++, sentence, items));
        }
        return claims;
    }

    private ClaimItem judge(int id, String sentence, List<EvidenceItem> evidence) {
        List<String> numbers = extractNumbers(sentence);

        // 1) 有数字但证据里都没有 → 矛盾
        if (!numbers.isEmpty()) {
            boolean anyMatched = numbers.stream().anyMatch(n -> evidence.stream()
                    .anyMatch(e -> normalize(e.text()).contains(n) || normalize(e.translation()).contains(n)));
            if (!anyMatched) {
                ClaimSpan span = locateNumber(sentence, numbers.get(0), evidence);
                return new ClaimItem(String.valueOf(id), sentence, ClaimLabel.CONTRADICT, span, 0.86);
            }
        }

        // 2) 与某条证据字符重合够高 → 有据
        EvidenceItem best = null;
        double bestOverlap = 0;
        for (EvidenceItem item : evidence) {
            double overlap = overlapRatio(sentence, item.translation() + item.text());
            if (overlap > bestOverlap) {
                bestOverlap = overlap;
                best = item;
            }
        }
        if (best != null && bestOverlap >= 0.35) {
            ClaimSpan span = locateFragment(sentence, best);
            return new ClaimItem(String.valueOf(id), sentence, ClaimLabel.SUPPORT, span, 0.9);
        }

        // 3) 其余 → 无据
        return new ClaimItem(String.valueOf(id), sentence, ClaimLabel.UNSUPPORTED, ClaimSpan.none(), 0.4);
    }

    /** 找出证据里与断言重合最长的片段，作为 span */
    private ClaimSpan locateFragment(String sentence, EvidenceItem evidence) {
        String target = evidence.translation() == null ? "" : evidence.translation();
        for (int len = Math.min(12, sentence.length()); len >= 4; len--) {
            for (int i = 0; i + len <= sentence.length(); i++) {
                String piece = sentence.substring(i, i + len);
                int at = target.indexOf(piece);
                if (at >= 0) {
                    return new ClaimSpan(evidence.index(), at, at + len);
                }
            }
        }
        return new ClaimSpan(evidence.index(), 0, Math.min(20, target.length()));
    }

    /** 矛盾时把 span 指向证据里那个"正确的数值"，方便前端高亮对比 */
    private ClaimSpan locateNumber(String sentence, String wrongNumber, List<EvidenceItem> evidence) {
        for (EvidenceItem item : evidence) {
            String text = item.translation() == null ? "" : item.translation();
            List<String> evidenceNumbers = extractNumbers(text);
            if (!evidenceNumbers.isEmpty()) {
                String right = evidenceNumbers.get(0);
                int at = text.indexOf(right);
                if (at >= 0) {
                    return new ClaimSpan(item.index(), at, at + right.length());
                }
            }
        }
        return ClaimSpan.none();
    }

    private List<String> extractNumbers(String text) {
        List<String> result = new ArrayList<>();
        Matcher matcher = NUMBER.matcher(text);
        while (matcher.find()) {
            String value = matcher.group().replace(",", "").replaceAll("\\.$", "");
            if (value.length() >= 3) {
                result.add(value);
            }
        }
        return result;
    }

    private String normalize(String text) {
        return text == null ? "" : text.replace(",", "").replace(" ", "");
    }

    /** 字符集合重合度：断言中出现在证据里的字符占比 */
    private double overlapRatio(String sentence, String evidenceText) {
        if (sentence.isEmpty()) {
            return 0;
        }
        String haystack = normalize(evidenceText);
        int hit = 0;
        for (char c : sentence.toCharArray()) {
            if (haystack.indexOf(c) >= 0) {
                hit++;
            }
        }
        return (double) hit / sentence.length();
    }
}
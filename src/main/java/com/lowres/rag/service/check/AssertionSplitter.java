package com.lowres.rag.service.check;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * 断言切分：句子切分 → 角标剥离 → 指代消解 → 断言过滤。
 *
 * <p>切分粒度取“一句一断言”，因为 RAG 答案的引用角标通常标在句末，句子边界与引用边界天然对齐。
 * 指代消解是轻量启发式：若当前句以“它/其/该/这/此”等代词开头，就把上一句的主语补上，
 * 否则“它适宜在4月播种”这种句子脱离上下文后无法校验。无法识别主语时保持原样，
 * 由校验层的低分自然把该断言判为 unsupported，不做过度改写。</p>
 */
@Component
public class AssertionSplitter {

    /** 需要剥离的角标：①②…⑳、[1]、[seg-001]、【1】。 */
    private static final Pattern CITATION = Pattern.compile("[①-⑳]|\\[\\s*(?:seg-)?\\d+\\s*]|【\\s*\\d+\\s*】");

    /** 句首序号：1. / 1、/ （1）/ 一、 */
    private static final Pattern LEADING_INDEX = Pattern.compile("^\\s*(?:[（(]?\\d+[)）.、]|[一二三四五六七八九十]+、)\\s*");

    /** 弃权标记行。 */
    private static final Pattern ABSTAIN_LINE = Pattern.compile("^\\s*\\[\\[ABSTAIN]](.*)$", Pattern.DOTALL);

    /** 指代词。 */
    private static final String ANAPHORA = "它其该这此那些";

    /** 句读，用于界定主语。 */
    private static final String SUBJECT_STOP = "是在的有将可能把被和与及，,。";

    /** 过短的句子视为标题或残句，不作为断言。 */
    private static final int MIN_CLAIM_LENGTH = 6;

    /**
     * 切分答案。
     *
     * @return 断言列表，{@code start}/{@code end} 指向原答案区间，{@code raw} 保留角标
     */
    public List<Claim> split(String answer) {
        List<Claim> claims = new ArrayList<>();
        if (answer == null || answer.isBlank()) {
            return claims;
        }
        String previousSubject = null;
        for (int[] span : SentenceSplitter.spans(answer)) {
            String raw = answer.substring(span[0], span[1]);
            String trimmedRaw = raw.trim();
            if (trimmedRaw.isEmpty() || ABSTAIN_LINE.matcher(trimmedRaw).matches()) {
                continue;
            }
            String clean = clean(raw);
            if (clean.length() < MIN_CLAIM_LENGTH) {
                continue;
            }
            String resolved = resolveAnaphora(clean, previousSubject);
            if (resolved.length() >= MIN_CLAIM_LENGTH) {
                previousSubject = subjectOf(resolved);
            }
            claims.add(Claim.raw(resolved, trimmedRaw, span[0], span[1]));
        }
        return claims;
    }

    /** 去掉角标、句首序号与多余空白。 */
    public String clean(String sentence) {
        String s = CITATION.matcher(sentence).replaceAll("");
        s = LEADING_INDEX.matcher(s).replaceAll("");
        return s.replaceAll("\\s+", " ").trim();
    }

    /** 若句首是指代词，用上一句主语替换，例如“它适宜…”→“青稞适宜…”。 */
    String resolveAnaphora(String sentence, String previousSubject) {
        if (sentence == null || sentence.isEmpty() || previousSubject == null || previousSubject.isEmpty()) {
            return sentence;
        }
        int i = 0;
        while (i < sentence.length() && ANAPHORA.indexOf(sentence.charAt(i)) >= 0) {
            i++;
        }
        if (i == 0 || i > 2) {
            return sentence;
        }
        // “这些/那些”后面常跟名词，替换后语义会怪，此时只替换代词本身
        return previousSubject + sentence.substring(i);
    }

    /** 取句首到第一个谓语标记之间的片段作为主语。 */
    String subjectOf(String sentence) {
        int stop = sentence.length();
        for (int i = 0; i < sentence.length(); i++) {
            if (SUBJECT_STOP.indexOf(sentence.charAt(i)) >= 0) {
                stop = i;
                break;
            }
        }
        String subject = sentence.substring(0, stop).trim();
        if (subject.length() < 2 || subject.length() > 10) {
            return null;
        }
        return subject;
    }

    /** 判断答案是否包含模型主动弃权标记，返回原因（无标记返回 null）。 */
    public String abstainReason(String answer) {
        if (answer == null) {
            return null;
        }
        Matcher m = ABSTAIN_LINE.matcher(answer.trim());
        if (m.matches()) {
            String reason = m.group(1).trim();
            return reason.isEmpty() ? "模型主动弃权" : reason;
        }
        return null;
    }
}
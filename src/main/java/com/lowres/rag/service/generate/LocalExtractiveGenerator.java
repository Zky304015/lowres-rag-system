package com.lowres.rag.service.generate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.lowres.rag.service.check.SentenceSplitter;

/**
 * 本地抽取式生成：没有模型 Key 时的兜底通路。
 *
 * <p>做法是“按问题相关度挑句子”而不是自由生成：对每条证据的中文译文切句，
 * 用问题与句子的字符二元组覆盖率打分，取分数最高的若干个句子按证据顺序拼成答案，
 * 句末补上角标。这样即使离线，输出的每句话也必然有证据出处，校验层可正常通过，
 * 便于演示与单元测试；缺点是句式生硬、不能改写，只作为降级方案。</p>
 */
@Component
public class LocalExtractiveGenerator {

    /** 参与合成的最少得分，低于该值不取，宁可弃权。 */
    private static final double MIN_SENTENCE_SCORE = 0.12;

    /** 最多取几句。 */
    private static final int MAX_SENTENCES = 3;

    /**
     * @param question  用户问题
     * @param evidences 候选证据（按重排后的顺序）
     * @return 带角标的答案；无可用句时返回空串，交由上层弃权
     */
    public String generate(String question, List<Evidence> evidences) {
        if (evidences == null || evidences.isEmpty()) {
            return "";
        }
        Set<String> queryGrams = bigrams(question);
        List<Candidate> picked = new ArrayList<>();

        for (int i = 0; i < evidences.size(); i++) {
            Evidence ev = evidences.get(i);
            int mark = i + 1;
            double best = -1;
            String bestSentence = null;
            for (String sentence : SentenceSplitter.split(ev.displayText())) {
                if (sentence.length() < 6) {
                    continue;
                }
                double score = coverage(queryGrams, bigrams(sentence));
                // 同一证据内取最相关的一句，避免答案被单条证据淹没
                if (score > best) {
                    best = score;
                    bestSentence = sentence;
                }
            }
            if (bestSentence != null && best >= MIN_SENTENCE_SCORE) {
                picked.add(new Candidate(mark, bestSentence, best));
            }
        }

        if (picked.isEmpty()) {
            return "";
        }
        picked.sort(Comparator.comparingDouble(Candidate::score).reversed());
        picked = new ArrayList<>(picked.subList(0, Math.min(MAX_SENTENCES, picked.size())));
        picked.sort(Comparator.comparingInt(Candidate::mark));

        StringBuilder sb = new StringBuilder();
        Set<String> seen = new LinkedHashSet<>();
        for (Candidate c : picked) {
            if (!seen.add(c.text())) {
                continue;
            }
            sb.append(trimTail(c.text())).append(PromptBuilder.citation(c.mark())).append('。');
        }
        return sb.toString();
    }

    private static String trimTail(String sentence) {
        String s = sentence.trim();
        while (!s.isEmpty() && "。；;，,".indexOf(s.charAt(s.length() - 1)) >= 0) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** 字符二元组集合，中文与英文都适用，不需要分词。 */
    static Set<String> bigrams(String text) {
        Set<String> grams = new LinkedHashSet<>();
        if (text == null) {
            return grams;
        }
        String s = text.replaceAll("\\s+", "");
        for (int i = 0; i + 2 <= s.length(); i++) {
            grams.add(s.substring(i, i + 2));
        }
        return grams;
    }

    /** 问题二元组被句子覆盖的比例，取值 0~1。 */
    static double coverage(Set<String> queryGrams, Set<String> sentenceGrams) {
        if (queryGrams.isEmpty() || sentenceGrams.isEmpty()) {
            return 0;
        }
        int hit = 0;
        for (String g : queryGrams) {
            if (sentenceGrams.contains(g)) {
                hit++;
            }
        }
        return (double) hit / queryGrams.size();
    }

    private record Candidate(int mark, String text, double score) {
    }
}
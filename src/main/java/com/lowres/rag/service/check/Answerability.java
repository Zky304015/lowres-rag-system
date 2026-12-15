package com.lowres.rag.service.check;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 可答性：判断"证据能不能回答这个问题"，而不是"证据与问题像不像"。
 *
 * <p>语义相似度在这里不够用：问"国家足球队的昵称"，召回的全是坦桑尼亚地理段落，
 * 余弦照样 0.4 以上——主题相关，但答案不在里面。因此改用<b>查询要点覆盖率</b>：
 * 把问题里的内容词/二元组抽出来，看有多少真的出现在证据文本中。
 * 问"足球队/昵称"而证据通篇没有这些词，覆盖率就很低，直接弃权。</p>
 *
 * <p>跨语言场景（如维语提问、中文证据）覆盖率没有意义，返回 {@code null} 交由调用方
 * 退回语义分判断，避免把跨语言题全部误拒。</p>
 */
public final class Answerability {

    private Answerability() {
    }

    /** 疑问词与虚词：它们不构成"需要被证据覆盖"的要点。 */
    private static final Set<String> QUESTION_WORDS = Set.of(
            "什么", "哪些", "哪个", "哪里", "哪座", "哪位", "怎么", "怎样", "如何", "为什么", "为何",
            "多少", "几", "吗", "呢", "是不是", "有没有", "请问", "一下", "知道");

    /** 含这些字的二元组属于句法连接，不算内容要点。 */
    private static final String FUNCTION_CHARS = "的是了在和我你他她它们吗呢哪什和着与或及都很也就";

    /**
     * 查询要点在证据中的覆盖率，0—1；不适用（跨语言或提不出要点）时返回 null。
     *
     * @param question      原始问题
     * @param evidenceTexts 证据文本（含译文，取与问题同脚本的那部分）
     */
    public static Double coverage(String question, List<String> evidenceTexts) {
        if (question == null || question.isBlank() || evidenceTexts == null || evidenceTexts.isEmpty()) {
            return null;
        }
        boolean queryCjk = containsCjk(question);
        StringBuilder corpus = new StringBuilder();
        for (String t : evidenceTexts) {
            if (t != null && !t.isBlank() && containsCjk(t) == queryCjk) {
                corpus.append(t.toLowerCase()).append(' ');
            }
        }
        // 证据全是另一种文字（跨语言检索），覆盖率无从谈起
        if (corpus.length() == 0) {
            return null;
        }
        Set<String> points = keyPoints(question);
        if (points.size() < 2) {
            return null;
        }
        String haystack = corpus.toString();
        long hit = points.stream().filter(haystack::contains).count();
        return (double) hit / points.size();
    }

    /** 提取问题要点：拉丁/数字连续段成词，中文连续段切二元组，剔除疑问词与虚词连接。 */
    static Set<String> keyPoints(String question) {
        String q = question.toLowerCase();
        for (String w : QUESTION_WORDS) {
            q = q.replace(w, " ");
        }
        Set<String> points = new LinkedHashSet<>();
        StringBuilder latin = new StringBuilder();
        StringBuilder cjk = new StringBuilder();
        for (int i = 0; i <= q.length(); i++) {
            char c = i < q.length() ? q.charAt(i) : ' ';
            if (isCjk(c)) {
                flushLatin(latin, points);
                cjk.append(c);
            } else if (Character.isLetterOrDigit(c)) {
                flushCjk(cjk, points);
                latin.append(c);
            } else {
                flushLatin(latin, points);
                flushCjk(cjk, points);
            }
        }
        return points;
    }

    private static void flushLatin(StringBuilder latin, Set<String> points) {
        if (latin.length() >= 2) {
            points.add(latin.toString());
        }
        latin.setLength(0);
    }

    private static void flushCjk(StringBuilder cjk, Set<String> points) {
        if (cjk.length() >= 2) {
            for (int i = 0; i + 1 < cjk.length(); i++) {
                String bigram = cjk.substring(i, i + 2);
                if (FUNCTION_CHARS.indexOf(bigram.charAt(0)) < 0
                        && FUNCTION_CHARS.indexOf(bigram.charAt(1)) < 0) {
                    points.add(bigram);
                }
            }
        }
        cjk.setLength(0);
    }

    private static boolean containsCjk(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (isCjk(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCjk(char c) {
        return c >= 0x4E00 && c <= 0x9FFF;
    }
}

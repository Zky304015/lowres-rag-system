package com.lowres.rag.service.check;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * 字符 n-gram 相似度：无第三方依赖、对中文不需要分词，作为语义层的工程近似。
 *
 * <p>三个静态工具分别服务三层校验：{@link #jaccardBigram} 与 {@link #lcsRatio} 供字面层，
 * {@link #cosineTrigram} 供语义层（tf 余弦，弱化语序但保留词形）。</p>
 */
@Component
public class CharNgramSimilarity implements SimilarityProvider {

    @Override
    public double similarity(String a, String b) {
        return cosineTrigram(a, b);
    }

    /** 字符二元组 Jaccard，衡量用词重合。 */
    public static double jaccardBigram(String a, String b) {
        Set<String> ga = grams(a, 2);
        Set<String> gb = grams(b, 2);
        if (ga.isEmpty() || gb.isEmpty()) {
            return 0;
        }
        int inter = 0;
        for (String g : ga) {
            if (gb.contains(g)) {
                inter++;
            }
        }
        int union = ga.size() + gb.size() - inter;
        return union == 0 ? 0 : (double) inter / union;
    }

    /** 最长公共子串长度 / 较短串长度，衡量成段照抄的程度。 */
    public static double lcsRatio(String a, String b) {
        String x = normalize(a);
        String y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) {
            return 0;
        }
        int[] prev = new int[y.length() + 1];
        int best = 0;
        for (int i = 1; i <= x.length(); i++) {
            int[] cur = new int[y.length() + 1];
            for (int j = 1; j <= y.length(); j++) {
                if (x.charAt(i - 1) == y.charAt(j - 1)) {
                    cur[j] = prev[j - 1] + 1;
                    if (cur[j] > best) {
                        best = cur[j];
                    }
                }
            }
            prev = cur;
        }
        return (double) best / Math.min(x.length(), y.length());
    }

    /** 字符 trigram 词频向量余弦。 */
    public static double cosineTrigram(String a, String b) {
        Map<String, Integer> va = freq(a, 3);
        Map<String, Integer> vb = freq(b, 3);
        if (va.isEmpty() || vb.isEmpty()) {
            return 0;
        }
        double dot = 0;
        for (Map.Entry<String, Integer> e : va.entrySet()) {
            Integer other = vb.get(e.getKey());
            if (other != null) {
                dot += e.getValue() * other;
            }
        }
        if (dot == 0) {
            return 0;
        }
        double na = 0;
        for (int v : va.values()) {
            na += (double) v * v;
        }
        double nb = 0;
        for (int v : vb.values()) {
            nb += (double) v * v;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private static Map<String, Integer> freq(String text, int n) {
        Map<String, Integer> map = new HashMap<>();
        String s = normalize(text);
        if (s.isEmpty()) {
            return map;
        }
        int size = Math.max(1, Math.min(n, s.length()));
        for (int i = 0; i + size <= s.length(); i++) {
            map.merge(s.substring(i, i + size), 1, Integer::sum);
        }
        return map;
    }

    private static Set<String> grams(String text, int n) {
        Set<String> set = new LinkedHashSet<>();
        String s = normalize(text);
        if (s.isEmpty()) {
            return set;
        }
        int size = Math.max(1, Math.min(n, s.length()));
        for (int i = 0; i + size <= s.length(); i++) {
            set.add(s.substring(i, i + size));
        }
        return set;
    }

    /** 去掉空白与标点，只保留文字与数字。 */
    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    /** 供测试与调试：判断两个短串是否为同一实体写法。 */
    public static boolean sameToken(String a, String b) {
        return normalize(a).equals(normalize(b));
    }

    static Set<String> distinctChars(String text) {
        Set<String> set = new HashSet<>();
        for (char c : normalize(text).toCharArray()) {
            set.add(String.valueOf(c));
        }
        return set;
    }
}
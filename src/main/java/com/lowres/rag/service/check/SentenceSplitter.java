package com.lowres.rag.service.check;

import java.util.ArrayList;
import java.util.List;

/**
 * 句子切分工具：中文标点、英文标点与换行都视为句界，保留原文下标便于定位与修复。
 */
public final class SentenceSplitter {

    private SentenceSplitter() {
    }

    /** 句界字符（全角为主，兼容半角）。 */
    private static final String BOUNDARIES = "。！？!?；;\n\r";

    /**
     * 返回每句在原文中的 [start, end) 区间，区间首尾相接、不重叠。
     */
    public static List<int[]> spans(String text) {
        List<int[]> result = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return result;
        }
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean boundary = BOUNDARIES.indexOf(c) >= 0;
            // 英文句点只在后接空白或结尾时算句界，避免切断 4.5、seg-0001 这类内容
            if (c == '.' && (i + 1 == text.length() || Character.isWhitespace(text.charAt(i + 1)))) {
                boundary = true;
            }
            if (boundary) {
                result.add(new int[]{start, i + 1});
                start = i + 1;
            }
        }
        if (start < text.length()) {
            result.add(new int[]{start, text.length()});
        }
        return result;
    }

    /** 直接给出句子文本，空白句已剔除。 */
    public static List<String> split(String text) {
        List<String> sentences = new ArrayList<>();
        for (int[] span : spans(text)) {
            String s = text.substring(span[0], span[1]).trim();
            if (!s.isEmpty()) {
                sentences.add(s);
            }
        }
        return sentences;
    }
}
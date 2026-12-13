package com.lowres.rag.api.dto;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 导入告警：第几行、什么问题。与前端 KBWarning{line,message} 一致。
 * <p>
 * 成员1 若直接给 {"line":12,"message":"..."} 就原样用；
 * 若只给"第 12 行：text 字段缺失"这类文本，由 {@link #parse} 拆出行号，两种都能落地。
 *
 * @param line    原文件行号，无法定位时为 0
 * @param message 告警说明
 */
public record KbWarning(int line, String message) {

    /** 常见措辞：第 12 行 / 第12条记录 / line 12 / 第 12 行 3 列 */
    private static final Pattern LINE_PATTERN = Pattern.compile(
            "(?:第\\s*(\\d+)\\s*[行条]|line\\s*(\\d+)|(\\d+)\\s*行)", Pattern.CASE_INSENSITIVE);

    public static KbWarning of(int line, String message) {
        return new KbWarning(Math.max(0, line), message == null ? "" : message.trim());
    }

    /** 从自由文本里解析出行号与说明，解析不到行号按 0 处理（前端显示为"—"） */
    public static KbWarning parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return new KbWarning(0, "");
        }
        String text = raw.trim();
        Matcher matcher = LINE_PATTERN.matcher(text);
        if (!matcher.find()) {
            return new KbWarning(0, text);
        }
        int line = 0;
        for (int group = 1; group <= matcher.groupCount(); group++) {
            if (matcher.group(group) != null) {
                try {
                    line = Integer.parseInt(matcher.group(group));
                } catch (NumberFormatException ignored) {
                    line = 0;
                }
                break;
            }
        }
        // 说明部分：去掉行号前缀与紧随的分隔符，剩下的就是原因
        String message = (text.substring(0, matcher.start()) + text.substring(matcher.end()))
                .replaceFirst("^[\\s:：,，、-]+", "")
                .replaceFirst("[\\s:：,，、-]+$", "")
                .trim();
        return new KbWarning(line, message.isEmpty() ? text : message);
    }
}
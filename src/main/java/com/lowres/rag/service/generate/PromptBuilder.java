package com.lowres.rag.service.generate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

/**
 * 提示模板：目标语作答、强制引用角标、无证据弃权。
 *
 * <p>模板文件 {@code prompts/answer_template.txt} 与 {@code prompts/verify_template.txt} 由成员3 维护，
 * 用 {@code [SYSTEM]} 与 {@code ---USER---} 分隔两段，占位符用双花括号。
 * 模板缺失或格式被改坏时退回内置常量，保证主流程不因模板问题中断。</p>
 */
@Component
public class PromptBuilder {

    /** 圈码 ①~⑳，角标最多支持 20 条证据。 */
    private static final String CIRCLED = "①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳";

    private static final String USER_SEPARATOR = "---USER---";
    private static final String SYSTEM_TAG = "[SYSTEM]";

    private final String answerTemplate;
    private final String verifyTemplate;

    public PromptBuilder() {
        this.answerTemplate = load("prompts/answer_template.txt", DEFAULT_ANSWER_TEMPLATE);
        this.verifyTemplate = load("prompts/verify_template.txt", DEFAULT_VERIFY_TEMPLATE);
    }

    /**
     * 组装作答提示。
     *
     * @param question  用户问题
     * @param lang      目标作答语言，如“中文”
     * @param evidences 已重排、已截断的证据
     */
    public PromptBundle build(String question, String lang, List<Evidence> evidences) {
        Sections sections = split(answerTemplate, DEFAULT_ANSWER_TEMPLATE);
        String system = fill(sections.system(), "lang", lang);
        String user = sections.user()
                .replace("{{question}}", question == null ? "" : question)
                .replace("{{evidence}}", renderEvidence(evidences))
                .replace("{{lang}}", lang);
        return new PromptBundle(system, user, evidences);
    }

    /**
     * 组装校验仲裁提示，仅用于灰区断言（规则层给不出明确结论时）。
     */
    public PromptBundle buildVerify(String claim, String lang, List<Evidence> evidences) {
        Sections sections = split(verifyTemplate, DEFAULT_VERIFY_TEMPLATE);
        String system = fill(sections.system(), "lang", lang);
        String user = sections.user()
                .replace("{{claim}}", claim == null ? "" : claim)
                .replace("{{evidence}}", renderEvidence(evidences))
                .replace("{{lang}}", lang);
        return new PromptBundle(system, user, evidences);
    }

    /**
     * 组装 B0 基线（无检索、纯参数知识）的作答提示。
     *
     * <p>与 {@link #build} 的区别只有一个：【证据】块为空，并且明确允许模型使用自身知识。
     * 它同时承担“原生 LLM”对照组的提示，所以此处显式说明不引用角标。</p>
     */
    public PromptBundle buildParametric(String question, String lang) {
        Sections sections = split(DEFAULT_PARAM_TEMPLATE, DEFAULT_PARAM_TEMPLATE);
        String system = fill(sections.system(), "lang", lang);
        String user = sections.user()
                .replace("{{question}}", question == null ? "" : question)
                .replace("{{lang}}", lang == null ? "" : lang);
        return new PromptBundle(system, user, List.of());
    }

    /** 第 index 条证据的角标，index 从 1 开始；越界时返回方括号编号。 */
    public static String citation(int index) {
        if (index >= 1 && index <= CIRCLED.length()) {
            return String.valueOf(CIRCLED.charAt(index - 1));
        }
        return "[" + index + "]";
    }

    /** 证据块：角标 + 段落号 + 译文（无译文用原文）。 */
    private String renderEvidence(List<Evidence> evidences) {
        if (evidences == null || evidences.isEmpty()) {
            return "（无）";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < evidences.size(); i++) {
            Evidence ev = evidences.get(i);
            sb.append(citation(i + 1)).append(' ')
                    .append('[').append(ev.segId()).append("] ").append(ev.displayText());
            if (ev.hasTranslation() && !ev.text().isBlank()) {
                sb.append("（原文：").append(ev.text()).append('）');
            }
            if (i < evidences.size() - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    private String fill(String text, String key, String value) {
        return text.replace("{{" + key + "}}", value == null ? "" : value);
    }

    private Sections split(String template, String fallback) {
        String src = (template == null || template.isBlank()) ? fallback : template;
        int sep = src.indexOf(USER_SEPARATOR);
        if (sep < 0) {
            return new Sections(stripTag(src), "");
        }
        return new Sections(stripTag(src.substring(0, sep)), src.substring(sep + USER_SEPARATOR.length()).trim());
    }

    private String stripTag(String system) {
        String s = system.trim();
        return s.startsWith(SYSTEM_TAG) ? s.substring(SYSTEM_TAG.length()).trim() : s;
    }

    private static String load(String path, String fallback) {
        try (InputStream in = PromptBuilder.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                return fallback;
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fallback;
        }
    }

    /**
     * 一次提示调用所需的三样东西：系统提示、用户提示、被引用的证据（下标即角标）。
     */
    public record PromptBundle(String system, String user, List<Evidence> evidences) {

        public PromptBundle {
            evidences = evidences == null ? List.of() : List.copyOf(evidences);
        }

        /** 调试与日志用的短摘要，避免把整段提示打进日志。 */
        public String brief() {
            return "证据 " + evidences.size() + " 条，用户提示 " + user.length() + " 字";
        }

        public List<String> citationMarks() {
            List<String> marks = new ArrayList<>(evidences.size());
            for (int i = 1; i <= evidences.size(); i++) {
                marks.add(citation(i));
            }
            return marks;
        }
    }

    private record Sections(String system, String user) {
    }

    private static final String DEFAULT_ANSWER_TEMPLATE = """
            [SYSTEM]
            你是低资源语言问答助手。本次作答必须使用 {{lang}}。
            1. 只能使用【证据】中的表述作答，不得引入外部知识。
            2. 每句话末尾标注角标，如：青稞适宜在4月中下旬播种①。
            3. 禁止使用“它、其、该、这”等指代，主语写全。
            4. 数字与单位必须与证据一致。
            5. 证据不足时只输出一行：[[ABSTAIN]] 原因。
            ---USER---
            【问题】{{question}}

            【证据】
            {{evidence}}
            """;

    private static final String DEFAULT_PARAM_TEMPLATE = """
            [SYSTEM]
            你是低资源语言问答助手。本次作答必须使用 {{lang}}。
            1. 本次不提供任何检索证据，请只依据你自己的参数知识作答。
            2. 直接给出结论，不要输出角标，也不要输出“证据不足”之类的说明。
            ---USER---
            【问题】{{question}}
            """;

    private static final String DEFAULT_VERIFY_TEMPLATE = """
            [SYSTEM]
            你是事实校验器。只输出一行：标签|置信度|依据证据编号，标签取 support、contradict、unsupported。
            ---USER---
            【断言】
            {{claim}}

            【证据】
            {{evidence}}
            """;
}
package com.lowres.rag.service.generate;

/**
 * 生成阶段产物。
 *
 * @param text  模型或兜底生成器给出的原文（可能含 {@code [[ABSTAIN]]} 标记）
 * @param mode  生成方式：{@code llm} 真实模型 / {@code extractive} 本地抽取兜底
 */
public record GeneratedAnswer(String text, String mode) {

    public static GeneratedAnswer empty() {
        return new GeneratedAnswer("", "none");
    }

    public boolean isEmpty() {
        return text == null || text.isBlank();
    }

    public boolean fromModel() {
        return "llm".equals(mode);
    }
}
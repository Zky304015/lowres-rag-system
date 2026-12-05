package com.lowres.rag.service.generate;

/**
 * 证据条目（成员3 模块内部领域对象）。
 *
 * <p>api 层的 {@code EvidenceItem}（成员4 维护）只负责传输，进入本模块后统一转换成该对象，
 * 这样生成与校验两段逻辑不依赖 DTO 字段变动。</p>
 *
 * @param segId       段落编号，如 seg-0001，用于角标回指
 * @param docId       所属文档编号
 * @param text        原文（低资源语言，拉丁字母转写或原文字符）
 * @param translation 目标语译文，可为空
 * @param score       上游检索/重排分数
 * @param lang        原文语种
 */
public record Evidence(String segId, String docId, String text, String translation, double score, String lang) {

    public Evidence {
        segId = segId == null ? "" : segId.trim();
        docId = docId == null ? "" : docId.trim();
        text = text == null ? "" : text.trim();
        translation = translation == null ? "" : translation.trim();
        lang = lang == null ? "" : lang.trim();
    }

    /** 便于写单测与 Demo 的简写构造。 */
    public static Evidence of(String segId, String text, String translation) {
        return new Evidence(segId, "", text, translation, 1.0, "");
    }

    /** 校验与作答优先使用译文；无译文时退回原文。 */
    public String displayText() {
        return translation.isBlank() ? text : translation;
    }

    public boolean hasTranslation() {
        return !translation.isBlank();
    }
}
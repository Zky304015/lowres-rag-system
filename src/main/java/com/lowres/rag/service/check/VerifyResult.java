package com.lowres.rag.service.check;

/**
 * 单条断言的校验结果，附带三层分数便于前端展示与调参。
 *
 * @param label      三分类结论
 * @param score      融合分数 0~1
 * @param bestSegId  最相关证据段落号，未命中为 null
 * @param lexical    字面重合层分数
 * @param semantic   语义相似层分数
 * @param entity     跨语言实体一致层分数（-1 表示数字冲突，0 表示无实体可查，1 表示一致）
 * @param judgedBy   结论来源：rules 规则层 / llm 模型仲裁
 */
public record VerifyResult(VerifyLabel label, double score, String bestSegId,
                           double lexical, double semantic, double entity, String judgedBy) {

    public static VerifyResult unsupported(String reason) {
        return new VerifyResult(VerifyLabel.UNSUPPORTED, 0, null, 0, 0, 0, "rules:" + reason);
    }

    public boolean supported() {
        return label == VerifyLabel.SUPPORT;
    }

    /** 是否落在规则层给不出结论的灰区，需要模型仲裁。 */
    public boolean grayZone(double low, double high) {
        return score >= low && score <= high;
    }
}
package com.lowres.rag.service.eval.model;

import java.util.List;

/**
 * 评测题：一题一问，答案能在 1—3 段内闭合。
 *
 * @param qid        题号
 * @param question   问句
 * @param lang       提问语言
 * @param goldAnswer 参考答案
 * @param goldSegIds 金标准段号列表，至少一条
 * @param answerable 是否可答；false 表示主题相关但库中确实没有答案
 */
public record EvalQuestion(
        String qid,
        String question,
        String lang,
        String goldAnswer,
        List<String> goldSegIds,
        boolean answerable
) {
    public EvalQuestion {
        if (lang == null || lang.isBlank()) {
            lang = "zh";
        }
        if (goldSegIds == null) {
            goldSegIds = List.of();
        }
    }
}
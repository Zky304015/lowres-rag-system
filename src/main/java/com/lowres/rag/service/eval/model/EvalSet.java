package com.lowres.rag.service.eval.model;

import java.util.List;

/**
 * 评测集：需求定 90 题可答 + 30 题不可答，共计 120 题。
 *
 * @param setId     集标识
 * @param questions 题目列表
 */
public record EvalSet(String setId, List<EvalQuestion> questions) {

    public int size() {
        return questions == null ? 0 : questions.size();
    }
}
package com.lowres.rag.service.eval.model;

import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.EvidenceItem;

import java.util.List;

/**
 * 单题单系统的一次运行记录，指标计算的唯一输入。
 * 结构与 run 表对应（qid、system、answer、confidence、latency、ts）。
 *
 * @param qid            题号
 * @param system         系统标识 b0 / b1 / b2 / ours
 * @param question       问句
 * @param answer         实际输出答案（弃权时为固定句）
 * @param goldAnswer     参考答案
 * @param answerable     是否可答
 * @param abstained      是否弃权
 * @param evidenceSegIds 保留的证据段号（按重排顺序）
 * @param goldSegIds     金标准段号
 * @param claims         断言列表，空表示未校验
 * @param evidence       该题保留的证据全文，供 /api/compare 逐题回看
 * @param confidence     置信度 0—1
 * @param latencyMs      单题耗时
 * @param error          异常信息，正常为空串
 */
public record RunRecord(
        String qid,
        String system,
        String question,
        String answer,
        String goldAnswer,
        boolean answerable,
        boolean abstained,
        List<String> evidenceSegIds,
        List<String> goldSegIds,
        List<ClaimItem> claims,
        List<EvidenceItem> evidence,
        double confidence,
        long latencyMs,
        String error
) {
    public RunRecord {
        if (evidenceSegIds == null) {
            evidenceSegIds = List.of();
        }
        if (goldSegIds == null) {
            goldSegIds = List.of();
        }
        if (claims == null) {
            claims = List.of();
        }
        if (evidence == null) {
            evidence = List.of();
        }
        if (error == null) {
            error = "";
        }
    }

    public boolean failed() {
        return !error.isEmpty();
    }
}
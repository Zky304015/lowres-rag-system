package com.lowres.rag.service.check;

import java.util.List;

/**
 * 一次校验的完整结果，供 /api/check 与内部修复回路共用。
 *
 * @param answer       被校验的答案原文
 * @param claims       带三分类结论的断言
 * @param supportRatio 支持断言占比
 * @param confidence   支持断言平均分
 * @param abstained    是否应弃权
 * @param reason       弃权原因
 */
public record CheckReport(String answer, List<Claim> claims, double supportRatio,
                          double confidence, boolean abstained, String reason) {

    public CheckReport {
        claims = claims == null ? List.of() : List.copyOf(claims);
    }

    public int size() {
        return claims.size();
    }

    public long supportedCount() {
        return claims.stream().filter(Claim::supported).count();
    }

    public List<Claim> blockingClaims() {
        return claims.stream().filter(Claim::blocking).toList();
    }

    /** 报告的一行摘要，写日志与演示输出用。 */
    public String brief() {
        return String.format("断言 %d 条，支持 %d 条，支持率 %.2f，置信度 %.2f%s",
                size(), supportedCount(), supportRatio, confidence,
                abstained ? "，弃权：" + reason : "");
    }
}
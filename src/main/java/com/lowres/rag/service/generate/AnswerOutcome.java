package com.lowres.rag.service.generate;

import java.util.List;

import com.lowres.rag.service.check.Claim;
import com.lowres.rag.service.check.VerifyLabel;

/**
 * 一次问答的最终产物，字段与 {@code AskResponse} 一一对应，成员4 直接映射即可：
 * answer、claims、confidence、abstained 四个必需字段之外，多给 evidence、reason、
 * repairRounds、mode 便于前端展示与联调排查（契约允许字段只增不删）。
 *
 * @param answer       最终答案，弃权时为空串或简短说明
 * @param claims       校验后的断言
 * @param confidence   置信度 0~1
 * @param abstained    是否弃权
 * @param reason       弃权原因
 * @param repairRounds 实际修正轮数
 * @param mode         生成方式：llm / extractive / none
 * @param evidence     本次使用的证据
 */
public record AnswerOutcome(String answer, List<Claim> claims, double confidence, boolean abstained,
                            String reason, int repairRounds, String mode, List<Evidence> evidence) {

    public AnswerOutcome {
        claims = claims == null ? List.of() : List.copyOf(claims);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }

    /** 弃权结果。 */
    public static AnswerOutcome abstain(String reason, List<Claim> claims, int rounds, String mode,
                                        List<Evidence> evidences) {
        return new AnswerOutcome("", claims, 0, true, reason, rounds, mode, evidences);
    }

    public long supportedCount() {
        return claims.stream().filter(Claim::supported).count();
    }

    public long contradictCount() {
        return claims.stream().filter(c -> c.label() == VerifyLabel.CONTRADICT).count();
    }

    /** 演示与日志用的多行摘要。 */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append("模式：").append(mode).append("，修正轮数：").append(repairRounds).append('\n');
        sb.append("答案：").append(abstained ? "（弃权：" + reason + "）" : answer).append('\n');
        sb.append(String.format("置信度：%.3f，断言 %d 条（支持 %d / 矛盾 %d）%n",
                confidence, claims.size(), supportedCount(), contradictCount()));
        for (Claim c : claims) {
            sb.append("  - ").append(c.brief()).append(' ').append(shorten(c.text())).append('\n');
        }
        return sb.toString();
    }

    private static String shorten(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 40 ? text : text.substring(0, 40) + "…";
    }
}
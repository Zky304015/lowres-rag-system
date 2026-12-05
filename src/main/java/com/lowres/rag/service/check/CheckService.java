package com.lowres.rag.service.check;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.lowres.rag.service.generate.Evidence;

/**
 * 校验服务：{@code POST /api/check} 的实现体，也是内部修复回路的判定入口。
 *
 * <p>只做“切分 → 三层校验 → 汇总”，不改写答案；改写由生成侧的 AnswerRepairer 负责，
 * 保持校验与修正职责分离，便于单独测试与替换。</p>
 */
@Service
public class CheckService {

    private static final Logger log = LoggerFactory.getLogger(CheckService.class);

    private final AssertionSplitter splitter;
    private final ClaimVerifier verifier;
    private final AbstainPolicy abstainPolicy;

    public CheckService(AssertionSplitter splitter, ClaimVerifier verifier, AbstainPolicy abstainPolicy) {
        this.splitter = splitter;
        this.verifier = verifier;
        this.abstainPolicy = abstainPolicy;
    }

    /** 校验答案，返回完整报告（含弃权建议）。 */
    public CheckReport check(String answer, List<Evidence> evidences) {
        if (evidences == null || evidences.isEmpty()) {
            AbstainPolicy.Decision d = abstainPolicy.noEvidence();
            return new CheckReport(answer, List.of(), 0, 0, true, d.reason());
        }
        List<Claim> claims = verifier.verifyAll(splitter.split(answer), evidences);
        AbstainPolicy.Decision decision = abstainPolicy.decide(claims);
        CheckReport report = new CheckReport(answer, claims, decision.ratio(), decision.confidence(),
                decision.abstained(), decision.reason());
        log.debug("校验完成：{}", report.brief());
        return report;
    }

    /** 只要断言列表（去掉便于日志的包装）。 */
    public List<Claim> claimsOf(String answer, List<Evidence> evidences) {
        if (evidences == null || evidences.isEmpty()) {
            return List.of();
        }
        return verifier.verifyAll(splitter.split(answer), evidences);
    }
}
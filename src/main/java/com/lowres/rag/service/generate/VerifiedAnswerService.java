package com.lowres.rag.service.generate;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.lowres.rag.service.check.Answerability;
import com.lowres.rag.service.check.AssertionSplitter;
import com.lowres.rag.service.check.CheckReport;
import com.lowres.rag.service.check.CheckService;
import com.lowres.rag.service.check.CheckSettings;

/**
 * 生成—校验—修正闭环，对外只暴露一个 {@link #answer}。
 *
 * <p>流程：
 * <ol>
 *   <li>无证据直接弃权，不浪费模型调用；</li>
 *   <li>生成候选答案（模型优先，失败降级本地抽取）；</li>
 *   <li>切断言、三层校验，得到支持率与置信度；</li>
 *   <li>有矛盾/无支持句就删句重建，再校验，最多 {@code max-repair-rounds} 轮；</li>
 *   <li>修完仍不达标（支持率或置信度低于下限）则弃权，并把原因带出去。</li>
 * </ol>
 * 之所以“删句”而不是“让模型重写”：重写会引入新的、无法溯源的表述，删句的每一点改动都能对上证据。</p>
 */
@Service
public class VerifiedAnswerService {

    private static final Logger log = LoggerFactory.getLogger(VerifiedAnswerService.class);

    private final AnswerGenerator generator;
    private final CheckService checkService;
    private final AnswerRepairer repairer;
    private final AssertionSplitter splitter;
    private final CheckSettings settings;
    /** 实时调参出口，可为 null（单元测试直接构造时退回启动值）。 */
    private final com.lowres.rag.config.RuntimeConfig config;

    public VerifiedAnswerService(AnswerGenerator generator, CheckService checkService,
                                 AnswerRepairer repairer, AssertionSplitter splitter, CheckSettings settings) {
        this(generator, checkService, repairer, splitter, settings, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public VerifiedAnswerService(AnswerGenerator generator, CheckService checkService,
                                 AnswerRepairer repairer, AssertionSplitter splitter, CheckSettings settings,
                                 com.lowres.rag.config.RuntimeConfig config) {
        this.generator = generator;
        this.checkService = checkService;
        this.repairer = repairer;
        this.splitter = splitter;
        this.settings = settings;
        this.config = config;
    }

    /** 可答性门槛：设置页改完立即生效。 */
    private double answerabilityThreshold() {
        return config == null
                ? settings.getAnswerabilityThreshold()
                : config.getDouble("check.answerabilityThreshold", settings.getAnswerabilityThreshold());
    }

    private double queryCoverageMin() {
        return config == null
                ? settings.getQueryCoverageMin()
                : config.getDouble("check.queryCoverageMin", settings.getQueryCoverageMin());
    }

    public AnswerOutcome answer(String question, List<Evidence> evidences) {
        return answer(question, "中文", evidences);
    }

    public AnswerOutcome answer(String question, String lang, List<Evidence> evidences) {
        if (evidences == null || evidences.isEmpty()) {
            return AnswerOutcome.abstain("检索结果为空，无法作答", List.of(), 0, "none", List.of());
        }
        // 可答性前置判断：证据与问题主题不相关时直接弃权，不浪费生成与校验。
        // 只看支持率/置信度会漏掉这类情况——无关段落里总能找到几句"被支持"的废话，
        // 于是"国家足球队叫什么"也会煞有介事地答一段地理知识。
        double best = evidences.stream().mapToDouble(Evidence::score).max().orElse(0);
        double min = answerabilityThreshold();
        if (best < min) {
            log.info("证据主题相关性不足（最高分 {} < 可答阈值 {}），弃权", round(best), min);
            return AnswerOutcome.abstain(
                    String.format("检索证据与问题不相关（相关性 %.2f 低于 %.2f），无法作答", best, min),
                    List.of(), 0, "none", evidences);
        }
        // 主题相近不等于可答：问题中的内容要点必须在同脚本证据里出现足够多的比例。
        List<String> evidenceTexts = evidences.stream()
                .flatMap(item -> java.util.stream.Stream.of(item.text(), item.translation()))
                .toList();
        Double coverage = Answerability.coverage(question, evidenceTexts);
        double coverageMin = queryCoverageMin();
        if (coverage != null && coverage < coverageMin) {
            log.info("证据未覆盖问题要点（覆盖率 {} < {}），弃权", round(coverage), coverageMin);
            return AnswerOutcome.abstain(
                    String.format("证据未覆盖问题要点（覆盖率 %.2f 低于 %.2f），无法作答", coverage, coverageMin),
                    List.of(), 0, "none", evidences);
        }
        GeneratedAnswer generated = generator.generate(question, lang, evidences);
        if (generated.isEmpty()) {
            return AnswerOutcome.abstain("模型未配置且本地抽取未命中相关句", List.of(), 0, "none", evidences);
        }
        String abstainMarker = splitter.abstainReason(generated.text());
        if (abstainMarker != null) {
            return AnswerOutcome.abstain(abstainMarker, List.of(), 0, generated.mode(), evidences);
        }
        return refine(generated.text().trim(), generated.mode(), evidences);
    }

    /**
     * 校验一段现成答案并做必要修正，不重新生成。
     * 演示、单元测试与 /api/check 的“检查并修复”场景共用同一条路径。
     */
    public AnswerOutcome verify(String answer, List<Evidence> evidences) {
        if (answer == null || answer.isBlank()) {
            return AnswerOutcome.abstain("答案为空", List.of(), 0, "given", evidences);
        }
        if (evidences == null || evidences.isEmpty()) {
            return AnswerOutcome.abstain("检索结果为空，无法校验", List.of(), 0, "given", List.of());
        }
        return refine(answer.trim(), "given", evidences);
    }

    /** 校验—修正循环主体。 */
    private AnswerOutcome refine(String answer, String mode, List<Evidence> evidences) {
        String current = answer;
        int rounds = 0;
        CheckReport report;
        while (true) {
            report = checkService.check(current, evidences);
            boolean hasBlocking = !report.blockingClaims().isEmpty();
            if (!report.abstained() && !hasBlocking) {
                break;
            }
            if (rounds >= Math.max(0, settings.getMaxRepairRounds())) {
                if (report.abstained()) {
                    log.info("修正达上限仍不达标，弃权：{}", report.reason());
                    return AnswerOutcome.abstain(report.reason(), report.claims(), rounds, mode, evidences);
                }
                break;
            }
            AnswerRepairer.RepairOutcome repaired = repairer.repair(current, report.claims());
            rounds++;
            if (repaired.empty()) {
                log.info("修正后无可信断言，弃权");
                return AnswerOutcome.abstain("删除无依据表述后无可作答内容", report.claims(), rounds, mode, evidences);
            }
            current = repaired.answer();
        }

        double confidence = round(report.confidence());
        log.debug("作答完成：模式 {}，修正 {} 轮，置信度 {}", mode, rounds, confidence);
        return new AnswerOutcome(current, report.claims(), confidence, false, "", rounds, mode, evidences);
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    /** 便于单测：给出当前配置的最大修正轮数。 */
    public int maxRepairRounds() {
        return settings.getMaxRepairRounds();
    }
}
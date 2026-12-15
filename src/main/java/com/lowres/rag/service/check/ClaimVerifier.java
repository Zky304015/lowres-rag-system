package com.lowres.rag.service.check;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.lowres.rag.service.generate.Evidence;
import com.lowres.rag.service.generate.LlmClient;
import com.lowres.rag.service.generate.PromptBuilder;

/**
 * 三层校验 + 矛盾检测 + 灰区仲裁。
 *
 * <p>三层打分（权重见 {@link CheckSettings}，默认 0.4 / 0.4 / 0.2）：
 * <ol>
 *   <li><b>L1 字面重合</b>：二元组 Jaccard 与最长公共子串比的均值。抓“整句几乎照抄”，
 *       对低资源语言的中文译文最稳。</li>
 *   <li><b>L2 语义相似</b>：字符 trigram 余弦。抓“换了说法但意思相同”，
 *       由 {@link SimilarityProvider} 抽象，后续可替换为 LaBSE/bge-m3 向量而不动本类。</li>
 *   <li><b>L3 跨语言实体一致</b>：断言中的数字、专名是否在证据原文（低资源语拉丁转写）
 *       或译文中留存。这是“回译一致”的工程代理——真实回译需要接机器翻译服务，
 *       成本与延迟都不适合放在请求链路里，所以先用实体集合近似：
 *       数字是跨语言最不易漂移的锚点，专名保留拉丁写法，比较可靠。</li>
 * </ol>
 *
 * <p>硬矛盾优先于分数：数字集合完全不相交直接判 contradict；否定极性相反且字面高度重合也判 contradict。
 * 落在灰区（默认 0.35~0.55）且模型可用时，用校验模板让模型仲裁，模型异常则保留规则层结论。</p>
 */
@Component
public class ClaimVerifier {

    private static final Logger log = LoggerFactory.getLogger(ClaimVerifier.class);

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Pattern CHINESE_NUMBER = Pattern.compile("[零〇一二三四五六七八九十百千两]{1,6}");
    private static final Pattern LATIN_TOKEN = Pattern.compile("[A-Za-z][A-Za-z0-9\\-']{1,30}");
    private static final String NEGATIONS = "不没未无勿莫别";
    /** "非"单独看会误伤"非洲/非常/非法/非政府"等构词，只有后面不接这些字时才当否定。 */
    private static final String FEI_EXCEPTIONS = "洲常法政营正机贸";
    private static final String CIRCLED = "①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳";
    /** 中文数字后紧跟这些字才按数字处理，其余（统一、一般）保持原样。 */
    private static final String MEASURE_UNITS = "月日年天时分秒次个亩公顷吨米厘米斤元度倍人户岁期周号%％";

    /** 无数字可比较时的中性分，避免实体层缺席把总分拉垮。 */
    private static final double NEUTRAL_ENTITY = 0.5;

    /** 字面分相差在此窗口内视为"同档"，改由语义分决定证据排序。 */
    private static final double TIE_WINDOW = 0.05;

    private final CheckSettings settings;
    private final SimilarityProvider similarity;
    private final LlmClient llm;
    private final PromptBuilder prompts;
    /** 实时调参出口，可为 null（单元测试/演示脚本直接构造时退回 {@link CheckSettings} 的启动值）。 */
    private final com.lowres.rag.config.CheckTuning tuning;

    public ClaimVerifier(CheckSettings settings, SimilarityProvider similarity,
                         LlmClient llm, PromptBuilder prompts) {
        this(settings, similarity, llm, prompts, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ClaimVerifier(CheckSettings settings, SimilarityProvider similarity,
                         LlmClient llm, PromptBuilder prompts,
                         com.lowres.rag.config.CheckTuning tuning) {
        this.settings = settings;
        this.similarity = similarity;
        this.llm = llm;
        this.prompts = prompts;
        this.tuning = tuning;
    }

    /** 批量校验，返回带结论的新断言列表（顺序不变）。 */
    public List<Claim> verifyAll(List<Claim> claims, List<Evidence> evidences) {
        List<Claim> results = new ArrayList<>();
        if (claims == null) {
            return results;
        }
        for (Claim claim : claims) {
            results.add(claim.withResult(verify(claim, evidences)));
        }
        return results;
    }

    public VerifyResult verify(Claim claim, List<Evidence> evidences) {
        if (claim == null || claim.text() == null || claim.text().isBlank()) {
            return VerifyResult.unsupported("empty-claim");
        }
        if (evidences == null || evidences.isEmpty()) {
            return VerifyResult.unsupported("no-evidence");
        }

        Best best = findBest(claim.text(), evidences);
        if (best == null) {
            return VerifyResult.unsupported("no-match");
        }
        Evidence ev = best.evidence();

        double lexical = lexicalScore(claim.text(), ev);
        double semantic = similarity.similarity(claim.text(), ev.displayText());
        double entity = entityScore(claim.text(), ev);

        // L3 数字冲突：直接矛盾，不再看其他层
        if (entity < 0 && settings.isNumberConflictStrict()) {
            return new VerifyResult(VerifyLabel.CONTRADICT, 0, ev.segId(), lexical, semantic, 0, "rules:number-conflict");
        }

        // 否定极性相反且字面高度重合：典型如“无需灌溉”对“需要灌溉”，判矛盾
        if (hasNegation(claim.text()) != hasNegation(ev.displayText()) && lexical >= 0.5) {
            return new VerifyResult(VerifyLabel.CONTRADICT, 0, ev.segId(), lexical, semantic, entity, "rules:negation-conflict");
        }

        double[] w = weights();
        double fused = clamp(w[0] * lexical
                + w[1] * semantic
                + w[2] * Math.max(entity, 0));

        VerifyLabel label = fused >= supportThreshold() ? VerifyLabel.SUPPORT : VerifyLabel.UNSUPPORTED;
        VerifyResult rule = new VerifyResult(label, round(fused), ev.segId(), round(lexical), round(semantic), entity, "rules");

        // 灰区：规则层无把握且模型可用，交给模型仲裁；模型失败保留规则结论
        if (label == VerifyLabel.UNSUPPORTED && rule.grayZone(settings.getGrayLow(), settings.getGrayHigh())) {
            Optional<VerifyResult> arbitrated = arbitrate(claim.text(), ev.segId(), evidences);
            if (arbitrated.isPresent()) {
                return arbitrated.get();
            }
        }
        return rule;
    }

    /** 找出与断言最相关的证据：先按字面分粗排，字面分接近时取语义分高者。 */
    private Best findBest(String claim, List<Evidence> evidences) {
        double bestLexical = -1;
        double bestSemantic = -1;
        Evidence bestEv = null;
        for (Evidence ev : evidences) {
            double lexical = lexicalScore(claim, ev);
            // 字面分明显更差的候选不可能入选，省掉一次语义计算
            double semantic = 0;
            if (bestEv == null || lexical >= bestLexical - TIE_WINDOW) {
                semantic = similarity.similarity(claim, ev.displayText());
            }
            boolean better = bestEv == null
                    || lexical > bestLexical + TIE_WINDOW
                    || (Math.abs(lexical - bestLexical) <= TIE_WINDOW && semantic > bestSemantic);
            if (better) {
                bestLexical = lexical;
                bestSemantic = semantic;
                bestEv = ev;
            }
        }
        return bestEv == null ? null : new Best(bestEv, bestLexical);
    }

    /**
     * 字面相似度（bigram Jaccard 与 LCS 各半）。
     *
     * <p>跨语言场景下断言与证据不同文种，字面分普遍是 0，靠 {@link #TIE_WINDOW} 让语义分决定
     * 选哪条证据；旧实现只比字面分，"同分取语义分高者"从未生效，所有跨语言断言都落到第一条证据上。</p>
     */
    private static double lexicalScore(String claim, Evidence ev) {
        String text = ev.displayText();
        return 0.5 * CharNgramSimilarity.jaccardBigram(claim, text)
                + 0.5 * CharNgramSimilarity.lcsRatio(claim, text);
    }

    /**
     * 三层权重。有 {@link com.lowres.rag.config.CheckTuning} 时读实时值（设置页改完立即生效），
     * 否则退回 {@link CheckSettings} 的启动值。
     */
    private double[] weights() {
        if (tuning != null) {
            com.lowres.rag.config.CheckTuning.Tuning t = tuning.normalized();
            return new double[]{t.weightChar(), t.weightSemantic(), t.weightAnchor()};
        }
        return new double[]{settings.getLexicalWeight(), settings.getSemanticWeight(), settings.getEntityWeight()};
    }

    private double supportThreshold() {
        if (tuning != null) {
            return tuning.current().supportThreshold();
        }
        return settings.getSupportThreshold();
    }

    /**
     * L3 实体一致分：
     * <ul>
     *   <li>返回 -1：断言中的数字在证据里一个都找不到（硬矛盾）</li>
     *   <li>返回 0~1：命中比例</li>
     *   <li>无数字也无专名可比时返回中性值</li>
     * </ul>
     */
    double entityScore(String claim, Evidence ev) {
        // 译文与原文一起看：数字在两边通常都保留，任一命中即可
        String evidenceBag = normalizeNumerals((ev.displayText() == null ? "" : ev.displayText())
                + " " + (ev.text() == null ? "" : ev.text()));

        Set<String> claimNumbers = numbers(claim);
        if (!claimNumbers.isEmpty()) {
            int hit = 0;
            for (String n : claimNumbers) {
                if (evidenceBag.contains(n)) {
                    hit++;
                }
            }
            if (hit == 0) {
                return -1;
            }
            return (double) hit / claimNumbers.size();
        }

        Set<String> claimLatin = latinTokens(claim);
        if (!claimLatin.isEmpty()) {
            int hit = 0;
            String lowerBag = evidenceBag.toLowerCase();
            for (String t : claimLatin) {
                if (lowerBag.contains(t.toLowerCase())) {
                    hit++;
                }
            }
            // 专名一个都没留住，说明证据讲的可能不是同一对象；不给硬矛盾，只压分
            return 0.4 * hit / claimLatin.size();
        }
        return NEUTRAL_ENTITY;
    }

    private static boolean hasNegation(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (NEGATIONS.indexOf(c) >= 0) {
                return true;
            }
            if (c == '非') {
                char next = i + 1 < text.length() ? text.charAt(i + 1) : 0;
                if (FEI_EXCEPTIONS.indexOf(next) < 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 抽取数字：先把“四月中旬”这类写法归一成“4月中旬”，再用正则提数字，
     * 保证中英文数字混写时仍能对齐。
     */
    static Set<String> numbers(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (text == null) {
            return result;
        }
        Matcher m = NUMBER.matcher(normalizeNumerals(text));
        while (m.find()) {
            result.add(stripTrailingZero(m.group()));
        }
        return result;
    }

    /**
     * 中文数字归一：只转换后面紧跟量词/单位或位于句末的连续数字串，
     * 避免把“统一”“一般”这类词当数字。
     */
    static String normalizeNumerals(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (CHINESE_NUMBER.matcher(String.valueOf(c)).matches()) {
                int j = i;
                while (j < text.length() && CHINESE_NUMBER.matcher(String.valueOf(text.charAt(j))).matches()) {
                    j++;
                }
                String run = text.substring(i, j);
                boolean followedByUnit = j < text.length() && MEASURE_UNITS.indexOf(text.charAt(j)) >= 0;
                Integer value = followedByUnit ? chineseToInt(run) : null;
                if (value != null) {
                    sb.append(value);
                } else {
                    sb.append(run);
                }
                i = j;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    static Set<String> latinTokens(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (text == null) {
            return result;
        }
        Matcher m = LATIN_TOKEN.matcher(text);
        while (m.find()) {
            result.add(m.group());
        }
        return result;
    }

    private static String stripTrailingZero(String number) {
        if (number.contains(".")) {
            String s = number.replaceAll("0+$", "");
            return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
        }
        return number;
    }

    /** 中文数字转整数，支持 1~9999；无法解析返回 null（如“两”单独出现时按 2 处理）。 */
    static Integer chineseToInt(String cn) {
        if (cn == null || cn.isEmpty()) {
            return null;
        }
        String s = cn.replace('两', '二').replace('〇', '零');
        int total = 0;
        int section = 0;
        int number = 0;
        for (char ch : s.toCharArray()) {
            int digit = digitOf(ch);
            if (digit >= 0) {
                number = digit;
            } else if (ch == '十' || ch == '百' || ch == '千') {
                int unit = ch == '十' ? 10 : ch == '百' ? 100 : 1000;
                section += (number == 0 ? 1 : number) * unit;
                number = 0;
            } else {
                return null;
            }
        }
        total += section + number;
        return total == 0 ? null : total;
    }

    private static int digitOf(char ch) {
        String digits = "零一二三四五六七八九";
        int i = digits.indexOf(ch);
        return i;
    }

    /** 灰区模型仲裁：解析“标签|置信度|证据编号”，任何异常都返回 empty。 */
    private Optional<VerifyResult> arbitrate(String claim, String ruleSegId, List<Evidence> evidences) {
        if (!llm.available()) {
            return Optional.empty();
        }
        try {
            List<Evidence> top = evidences.size() <= 5 ? evidences : evidences.subList(0, 5);
            PromptBuilder.PromptBundle bundle = prompts.buildVerify(claim, "中文", top);
            Optional<String> reply = llm.chat(bundle.system(), bundle.user());
            if (reply.isEmpty()) {
                return Optional.empty();
            }
            String line = reply.get().split("\\R")[0].trim();
            String[] parts = line.split("\\|");
            VerifyLabel label = VerifyLabel.fromCode(parts[0]);
            double score = parts.length > 1 ? parseDouble(parts[1], label == VerifyLabel.SUPPORT ? 0.6 : 0.0) : 0.0;
            String segId = parts.length > 2 ? mapCitation(parts[2].trim(), top, ruleSegId) : ruleSegId;
            return Optional.of(new VerifyResult(label, round(score), segId, 0, 0, 0, "llm"));
        } catch (Exception e) {
            log.warn("灰区仲裁失败，保留规则结论：{}", e.toString());
            return Optional.empty();
        }
    }

    /** 把模型回的①/②映射回证据段落号；映射失败用规则层段落号。 */
    private static String mapCitation(String token, List<Evidence> evidences, String fallback) {
        if (token == null || token.isEmpty()) {
            return fallback;
        }
        int idx = CIRCLED.indexOf(token.charAt(0));
        if (idx >= 0 && idx < evidences.size()) {
            return evidences.get(idx).segId();
        }
        if (token.matches("\\d+")) {
            int n = Integer.parseInt(token);
            if (n >= 1 && n <= evidences.size()) {
                return evidences.get(n - 1).segId();
            }
        }
        return fallback;
    }

    private static double parseDouble(String text, double fallback) {
        try {
            return Double.parseDouble(text.replace("%", "").trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    private record Best(Evidence evidence, double lexical) {
    }
}
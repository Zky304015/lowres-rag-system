package com.lowres.rag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.lowres.rag.service.check.AbstainPolicy;
import com.lowres.rag.service.check.AssertionSplitter;
import com.lowres.rag.service.check.CharNgramSimilarity;
import com.lowres.rag.service.check.CheckReport;
import com.lowres.rag.service.check.CheckService;
import com.lowres.rag.service.check.CheckSettings;
import com.lowres.rag.service.check.Claim;
import com.lowres.rag.service.check.ClaimVerifier;
import com.lowres.rag.service.check.VerifyLabel;
import com.lowres.rag.service.generate.AnswerGenerator;
import com.lowres.rag.service.generate.AnswerOutcome;
import com.lowres.rag.service.generate.AnswerRepairer;
import com.lowres.rag.service.generate.Evidence;
import com.lowres.rag.service.generate.GenerateSettings;
import com.lowres.rag.service.generate.LlmClient;
import com.lowres.rag.service.generate.LocalExtractiveGenerator;
import com.lowres.rag.service.generate.PromptBuilder;
import com.lowres.rag.service.generate.VerifiedAnswerService;

/**
 * M3 校验测试：标签正确性与 span 定位。
 *
 * <p>不启动 Spring 容器，手工装配依赖，保证测试不依赖成员1/2/4 的实现进度。
 * 样本沿用演示数据：青稞播种期与播量，含一条故意写错的数字。</p>
 */
class CheckServiceTest {

    private CheckSettings settings;
    private PromptBuilder prompts;
    private LlmClient llm;
    private AssertionSplitter splitter;
    private ClaimVerifier verifier;
    private CheckService checkService;
    private AnswerRepairer repairer;
    private VerifiedAnswerService service;

    private static final List<Evidence> EVIDENCES = List.of(
            Evidence.of("seg-0001", "bod thug zla bzhi'i 'bring po 'debs pa", "青稞适宜在4月中下旬播种。"),
            Evidence.of("seg-0002", "bod thug kyi son 'debs tshad 15 kg", "青稞每亩播种量为15公斤。"));

    @BeforeEach
    void setUp() {
        settings = new CheckSettings();
        prompts = new PromptBuilder();
        llm = new LlmClient(new GenerateSettings());
        splitter = new AssertionSplitter();
        verifier = new ClaimVerifier(settings, new CharNgramSimilarity(), llm, prompts);
        checkService = new CheckService(splitter, verifier, new AbstainPolicy(settings));
        repairer = new AnswerRepairer();
        service = new VerifiedAnswerService(
                new AnswerGenerator(prompts, llm, new LocalExtractiveGenerator()),
                checkService, repairer, splitter, settings);
    }

    @Test
    @DisplayName("切分：一句话一条断言，角标剥离，span 可定位")
    void splitKeepsSpanAndStripsCitation() {
        String answer = "青稞适宜在4月中下旬播种①。青稞每亩播种量为15公斤②。";
        List<Claim> claims = splitter.split(answer);

        assertEquals(2, claims.size());
        assertEquals("青稞适宜在4月中下旬播种。", claims.get(0).text());
        assertEquals("青稞适宜在4月中下旬播种①。", claims.get(0).raw());
        assertEquals(answer.indexOf("青稞每亩"), claims.get(1).start());
        assertTrue(claims.get(1).text().contains("15公斤"));
        assertFalse(claims.get(1).text().contains("②"));
    }

    @Test
    @DisplayName("切分：句首代词用上一句主语替换")
    void splitResolvesAnaphora() {
        List<Claim> claims = splitter.split("青稞适宜在4月中下旬播种①。它每亩播种量为15公斤②。");
        assertEquals(2, claims.size());
        assertTrue(claims.get(1).text().startsWith("青稞"), "代词应被替换为主语：" + claims.get(1).text());
    }

    @Test
    @DisplayName("校验：数字与证据不符判 contradict")
    void numberConflictIsContradict() {
        Claim wrong = Claim.raw("青稞每亩播种量为25公斤。", "青稞每亩播种量为25公斤②。", 0, 15);
        assertEquals(VerifyLabel.CONTRADICT, verifier.verify(wrong, EVIDENCES).label());
    }

    @Test
    @DisplayName("校验：照抄证据的断言判 support，且命中正确段落")
    void faithfulClaimIsSupported() {
        Claim right = Claim.raw("青稞适宜在4月中下旬播种。", "青稞适宜在4月中下旬播种①。", 0, 14);
        var result = verifier.verify(right, EVIDENCES);
        assertEquals(VerifyLabel.SUPPORT, result.label());
        assertEquals("seg-0001", result.bestSegId());
    }

    @Test
    @DisplayName("校验：无关断言判 unsupported 并触发弃权")
    void irrelevantClaimAbstains() {
        CheckReport report = checkService.check("茶树适宜在三月采摘。", EVIDENCES);
        assertTrue(report.abstained());
        assertNotNull(report.reason());
        assertFalse(report.reason().isBlank());
    }

    @Test
    @DisplayName("修正：删掉矛盾句，保留带角标的正确句")
    void repairRemovesContradictSentence() {
        String answer = "青稞适宜在4月中下旬播种①。青稞每亩播种量为25公斤②。";
        CheckReport report = checkService.check(answer, EVIDENCES);
        AnswerRepairer.RepairOutcome outcome = repairer.repair(answer, report.claims());

        assertTrue(outcome.changed());
        assertEquals(1, outcome.removed().size());
        assertEquals("青稞适宜在4月中下旬播种①。", outcome.answer());
    }

    @Test
    @DisplayName("闭环：错误答案经修正后不再弃权，答案中无 25 公斤")
    void endToEndRepairKeepsAnswerReliable() {
        AnswerOutcome outcome = service.verify("青稞适宜在4月中下旬播种①。青稞每亩播种量为25公斤②。", EVIDENCES);

        assertFalse(outcome.abstained());
        assertEquals(1, outcome.repairRounds());
        assertFalse(outcome.answer().contains("25"));
        assertTrue(outcome.answer().contains("①"));
    }

    @Test
    @DisplayName("闭环：无证据直接弃权，不产生断言")
    void emptyEvidenceAbstains() {
        AnswerOutcome outcome = service.answer("青稞什么时候播种？", List.of());
        assertTrue(outcome.abstained());
        assertTrue(outcome.claims().isEmpty());
        assertEquals("none", outcome.mode());
    }

    @Test
    @DisplayName("闭环：无模型 Key 时走本地抽取式生成并通过校验")
    void extractiveFallbackWorks() {
        AnswerOutcome outcome = service.answer("青稞什么时候播种？", EVIDENCES);
        assertFalse(llm.available(), "本机未配置 Key，应走兜底");
        assertFalse(outcome.abstained());
        assertEquals("extractive", outcome.mode());
        assertTrue(outcome.answer().contains("4月"), outcome.answer());
    }
}
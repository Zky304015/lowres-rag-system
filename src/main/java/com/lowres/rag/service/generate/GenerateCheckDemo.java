package com.lowres.rag.service.generate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import com.lowres.rag.service.check.AbstainPolicy;
import com.lowres.rag.service.check.AssertionSplitter;
import com.lowres.rag.service.check.CharNgramSimilarity;
import com.lowres.rag.service.check.CheckService;
import com.lowres.rag.service.check.CheckSettings;
import com.lowres.rag.service.check.ClaimVerifier;

/**
 * 成员3 模块自测入口：不启动 Spring，手工装配依赖跑四个场景，结果同时打印并写入
 * {@code reports/m3_demo_result.txt}，方便组内复现与截图。
 *
 * <p>运行方式（项目根目录）：
 * <pre>
 * mvn -q compile exec:java -Dexec.mainClass=com.lowres.rag.service.generate.GenerateCheckDemo
 * </pre>
 * 没有配置模型 Key 时自动走本地抽取式生成，也能完整演示“生成 → 校验 → 修正 → 弃权”闭环。</p>
 */
public final class GenerateCheckDemo {

    private GenerateCheckDemo() {
    }

    public static void main(String[] args) throws IOException {
        GenerateSettings generateSettings = new GenerateSettings();
        CheckSettings checkSettings = new CheckSettings();

        PromptBuilder prompts = new PromptBuilder();
        LlmClient llm = new LlmClient(generateSettings);
        LocalExtractiveGenerator extractive = new LocalExtractiveGenerator();
        AnswerGenerator generator = new AnswerGenerator(prompts, llm, extractive);

        AssertionSplitter splitter = new AssertionSplitter();
        ClaimVerifier verifier = new ClaimVerifier(checkSettings, new CharNgramSimilarity(), llm, prompts);
        AbstainPolicy abstainPolicy = new AbstainPolicy(checkSettings);
        CheckService checkService = new CheckService(splitter, verifier, abstainPolicy);
        AnswerRepairer repairer = new AnswerRepairer();
        VerifiedAnswerService service = new VerifiedAnswerService(generator, checkService, repairer, splitter, checkSettings);

        StringBuilder log = new StringBuilder();
        log.append("=== 成员3 生成与校验模块演示 ===\n");
        log.append("模型可用：").append(llm.available())
                .append(llm.available() ? "（走真实模型调用）" : "（未配置 Key，走本地抽取式兜底）").append('\n');
        log.append("参数：支持率下限 ").append(checkSettings.getSupportRatioMin())
                .append("，置信度下限 ").append(checkSettings.getConfidenceMin())
                .append("，最大修正轮数 ").append(checkSettings.getMaxRepairRounds()).append("\n\n");

        // 场景1：证据充分，但答案里混入一句数字与证据冲突的表述，应被修复回路删除
        log.append("--- 场景1：数字冲突触发修正 ---\n");
        List<Evidence> tillage = List.of(
                Evidence.of("seg-0001", "bod thug zla bzhi'i 'bring po 'debs pa",
                        "青稞适宜在4月中下旬播种。"),
                Evidence.of("seg-0002", "bod thug kyi son 'debs tshad 15 kg",
                        "青稞每亩播种量为15公斤。"));
        String faulty = "青稞适宜在4月中下旬播种①。青稞每亩播种量为25公斤②。";
        AnswerOutcome fixed = service.verify(faulty, tillage);
        log.append("输入：").append(faulty).append('\n');
        log.append(fixed.describe()).append('\n');

        // 场景2：本地抽取式正常作答（无 Key 的默认路径）
        log.append("--- 场景2：本地抽取式作答 + 三层校验 ---\n");
        AnswerOutcome answered = service.answer("青稞什么时候播种？", tillage);
        log.append(answered.describe()).append('\n');

        // 场景3：问题与证据无关，抽取式拿不到相关句，应弃权
        log.append("--- 场景3：证据不相关触发弃权 ---\n");
        List<Evidence> yak = List.of(Evidence.of("seg-0101",
                "brag gsum gyi 'brog yag grangs stong phrag gnyis",
                "高原牧场的牦牛数量约为两千头。"));
        AnswerOutcome irrelevant = service.answer("茶树几月采摘？", yak);
        log.append(irrelevant.describe()).append('\n');

        // 场景4：证据为空，直接弃权，不产生模型调用
        log.append("--- 场景4：无证据直接弃权 ---\n");
        AnswerOutcome noEvidence = service.answer("青稞什么时候播种？", List.of());
        log.append(noEvidence.describe()).append('\n');

        String text = log.toString();
        System.out.print(text);

        Path out = Paths.get("reports", "m3_demo_result.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, text, StandardCharsets.UTF_8);
        System.out.println("已写入 " + out.toAbsolutePath());
    }
}
package com.lowres.rag.service.generate;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 作答门面：装配提示 → 调模型 → 失败或未配置时走本地抽取式兜底。
 *
 * <p>这里只负责“产出一段候选答案”，不做校验也不做修复；是否可信由 {@link VerifiedAnswerService}
 * 调校验服务判断。把两件事分开，才能单独替换模型、单独调阈值。</p>
 */
@Service
public class AnswerGenerator {

    private static final Logger log = LoggerFactory.getLogger(AnswerGenerator.class);

    private final PromptBuilder prompts;
    private final LlmClient llm;
    private final LocalExtractiveGenerator extractive;

    public AnswerGenerator(PromptBuilder prompts, LlmClient llm, LocalExtractiveGenerator extractive) {
        this.prompts = prompts;
        this.llm = llm;
        this.extractive = extractive;
    }

    /**
     * @param question  用户问题
     * @param lang      作答语言
     * @param evidences 重排后的证据
     */
    public GeneratedAnswer generate(String question, String lang, List<Evidence> evidences) {
        if (evidences == null || evidences.isEmpty()) {
            return GeneratedAnswer.empty();
        }
        String language = (lang == null || lang.isBlank()) ? "中文" : lang;

        if (llm.available()) {
            PromptBuilder.PromptBundle bundle = prompts.build(question, language, evidences);
            var reply = llm.chat(bundle.system(), bundle.user());
            if (reply.isPresent()) {
                return new GeneratedAnswer(reply.get(), "llm");
            }
            log.info("模型未返回有效内容，转本地抽取式生成");
        }

        String text = extractive.generate(question, evidences);
        return text.isBlank() ? GeneratedAnswer.empty() : new GeneratedAnswer(text, "extractive");
    }
}
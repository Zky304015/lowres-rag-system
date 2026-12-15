package com.lowres.rag.service.generate;

import com.lowres.rag.service.check.AssertionSplitter;
import com.lowres.rag.service.check.CheckService;
import com.lowres.rag.service.check.CheckSettings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 可答性门槛：证据与问题主题不相关时，在生成之前直接弃权。
 * 覆盖"国家足球队叫什么也能被几句无关但可支持的句子糊过去"的漏洞。
 */
class AnswerabilityGateTest {

    private static VerifiedAnswerService service(AnswerGenerator generator) {
        return new VerifiedAnswerService(generator, mock(CheckService.class),
                mock(AnswerRepairer.class), new AssertionSplitter(), new CheckSettings());
    }

    @Test
    @DisplayName("证据分低于可答阈值：直接弃权，完全不调用生成器")
    void offTopicEvidenceAbstainsBeforeGeneration() {
        AnswerGenerator generator = mock(AnswerGenerator.class);
        AnswerOutcome out = service(generator).answer("国家足球队叫什么",
                List.of(new Evidence("s1", "d1", "乞力马扎罗山位于坦桑尼亚东北部", "", 0.12, "zh")));

        assertThat(out.abstained()).isTrue();
        assertThat(out.reason()).contains("不相关");
        verifyNoInteractions(generator);
    }

    @Test
    @DisplayName("证据分高于可答阈值：不被可答性门槛拦截")
    void relevantEvidencePassesGate() {
        AnswerGenerator generator = mock(AnswerGenerator.class);
        GeneratedAnswer empty = mock(GeneratedAnswer.class);
        when(empty.isEmpty()).thenReturn(true);
        when(generator.generate(any(), any(), anyList())).thenReturn(empty);

        AnswerOutcome out = service(generator).answer("坦桑尼亚的首都是哪座城市？",
                List.of(new Evidence("s1", "d1", "坦桑尼亚首都为多多马", "", 0.62, "zh")));

        assertThat(out.reason()).doesNotContain("不相关");
    }

    @Test
    @DisplayName("主题相关但未覆盖问题要点：高分证据也在生成前弃权")
    void insufficientQueryCoverageAbstainsBeforeGeneration() {
        AnswerGenerator generator = mock(AnswerGenerator.class);
        AnswerOutcome out = service(generator).answer("坦桑尼亚国家足球队的昵称叫什么？",
                List.of(new Evidence("s1", "d1", "坦桑尼亚位于东非，国土总面积947303平方公里", "", 0.82, "zh")));

        assertThat(out.abstained()).isTrue();
        assertThat(out.reason()).contains("要点");
        verifyNoInteractions(generator);
    }

    @Test
    @DisplayName("跨语言证据无法计算字面覆盖率：不被该门槛误拒")
    void crossLanguageEvidenceSkipsCoverageGate() {
        AnswerGenerator generator = mock(AnswerGenerator.class);
        GeneratedAnswer empty = mock(GeneratedAnswer.class);
        when(empty.isEmpty()).thenReturn(true);
        when(generator.generate(any(), any(), anyList())).thenReturn(empty);

        AnswerOutcome out = service(generator).answer("تانزانىيەنىڭ پايتەختى قەيەر؟",
                List.of(new Evidence("s1", "d1", "坦桑尼亚首都为多多马", "", 0.62, "zh")));

        assertThat(out.reason()).doesNotContain("要点");
    }
}

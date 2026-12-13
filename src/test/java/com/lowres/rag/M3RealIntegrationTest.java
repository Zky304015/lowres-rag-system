package com.lowres.rag;

import com.lowres.rag.api.port.GeneratorPort;
import com.lowres.rag.api.port.RerankerPort;
import com.lowres.rag.api.port.RetrieverPort;
import com.lowres.rag.api.port.wiring.M3GeneratorAdapter;
import com.lowres.rag.support.FakePorts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 真实 M3 经网关的集成测试。
 *
 * <p>历史背景：合并前这条用例叫 {@code M3ServiceOnlyTest}，用一个假的
 * {@code verifiedAnswerService} bean 模拟"M3 还没交"。M3 落地后，该 bean 与真实的
 * {@code VerifiedAnswerService} 同名冲突（{@code BeanDefinitionOverrideException}），
 * 因此改为直接验证真实链路：假召回 + 假重排 + <b>真生成校验</b>。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(M3RealIntegrationTest.Wiring.class)
@TestPropertySource(properties = {
        "app.mock.enabled=false",
        "app.paths.runtime-config=target/test-runtime-config-m3.json",
        "app.paths.reports=target/test-reports-m3",
        "app.paths.processed=target/test-processed",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class M3RealIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GeneratorPort generator;

    @TestConfiguration
    static class Wiring {

        @Bean
        @Primary
        RetrieverPort retrieverPort() {
            return new FakePorts.MarkerRetriever();
        }

        @Bean
        @Primary
        RerankerPort rerankerPort() {
            return new FakePorts.PassReranker();
        }
    }

    @Test
    @DisplayName("装配：生成口由 M3 直连适配器提供，不是 mock")
    void generatorIsM3Adapter() {
        assertThat(generator).isInstanceOf(M3GeneratorAdapter.class);
    }

    @Test
    @DisplayName("问答：答案与断言来自真实 M3，证据来自召回口")
    void answerFromRealM3() throws Exception {
        mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"q\":\"真实召回实现讲了什么？\",\"lang\":\"zh\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.answer").isNotEmpty())
                .andExpect(jsonPath("$.data.evidence[0].segId").value("km-marker"))
                .andExpect(jsonPath("$.data.claims[0].text").exists())
                .andExpect(jsonPath("$.data.abstained").value(false))
                .andExpect(jsonPath("$.data.degraded").value(false));
    }
}
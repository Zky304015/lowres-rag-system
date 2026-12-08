package com.lowres.rag;

import com.lowres.rag.api.port.GeneratorPort;
import com.lowres.rag.api.port.RerankerPort;
import com.lowres.rag.api.port.RetrieverPort;
import com.lowres.rag.support.FakePorts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 场景二：全组交齐，但 M3 只提供一体化的 {@code VerifiedAnswerService.answer(...)}，
 * 生成与校验是两个口，靠适配桥接上。
 * <p>
 * 这一条以前会导致启动失败（PortConfig 的兜底 Bean 和适配桥撞车，报
 * {@code found 2: m3Bridge,generatorPort}）。现在要求：应用正常启动，
 * 生成与校验都由 M3 顶掉，断言也来自 M3 返回的 claims。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(M3ServiceOnlyTest.Wiring.class)
@TestPropertySource(properties = {
        "app.mock.enabled=false",
        "app.paths.runtime-config=target/test-runtime-config-m3.json",
        "app.paths.reports=target/test-reports-m3",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class M3ServiceOnlyTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GeneratorPort generator;

    @TestConfiguration
    static class Wiring {

        @Bean
        RetrieverPort retrieverPort() {
            return new FakePorts.MarkerRetriever();
        }

        @Bean
        RerankerPort rerankerPort() {
            return new FakePorts.PassReranker();
        }

        @Bean
        FakePorts.FakeM3AnswerService verifiedAnswerService() {
            return new FakePorts.FakeM3AnswerService();
        }
    }

    @Test
    @DisplayName("装配：生成口由适配桥顶上，不是兜底的 9001")
    void generatorIsBridge() {
        assertThat(generator).isNotNull();
        // 适配桥是 lambda（m3::generate），类名不会等于 MockGeneratorPort
        assertThat(generator.getClass().getName()).doesNotContain("MockGeneratorPort");
    }

    @Test
    @DisplayName("问答：答案与断言都来自 M3，证据由 M1 的真召回提供")
    void answerComesFromM3() throws Exception {
        mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"q\":\"乞力马扎罗山有多高？\",\"lang\":\"zh\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.answer").value("M3-SERVICE-ANSWER①"))
                .andExpect(jsonPath("$.data.evidence[0].segId").value("km-marker"))
                .andExpect(jsonPath("$.data.claims[0].span.segId").value("km-marker"))
                .andExpect(jsonPath("$.data.abstained").value(false))
                .andExpect(jsonPath("$.data.degraded").value(false));
    }
}
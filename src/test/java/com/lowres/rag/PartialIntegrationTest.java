package com.lowres.rag;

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

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 场景一：只有成员1 交了召回实现，mock 开关没动。
 * <p>
 * 这是并行开发最常见的一天 —— 三个模块里先到一个。要求是"把类推上来就能用"：
 * 召接口自动换成真实实现，重排/生成/校验继续走 mock，不用改任何配置、不用等别人。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PartialIntegrationTest.RealRetriever.class)
@TestPropertySource(properties = {
        "app.integration.enabled=false",
        "app.mock.enabled=true",
        "app.paths.runtime-config=target/test-runtime-config-partial.json",
        "app.paths.reports=target/test-reports-partial",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class PartialIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @TestConfiguration
    static class RealRetriever {

        @Bean
        RetrieverPort retrieverPort() {
            return new FakePorts.MarkerRetriever();
        }
    }

    @Test
    @DisplayName("只交 M1：召接口用真实现，其余仍走 mock，配置一个都不用改")
    void onlyRetrieverDelivered() throws Exception {
        mockMvc.perform(post("/api/retrieve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"q\":\"乞力马扎罗山\",\"k\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.candidates[0].segId").value("km-marker"));
    }

    @Test
    @DisplayName("只交 M1：问答链路照常出答案，证据来自真召回")
    void askStillWorks() throws Exception {
        mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"q\":\"乞力马扎罗山有多高？\",\"lang\":\"zh\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.evidence[0].segId").value("km-marker"))
                .andExpect(jsonPath("$.data.degraded").value(false));
    }

    /** 兜底：确认容器里始终只有一个 RetrieverPort 候选，不会因为多实现而启动失败 */
    @Autowired
    private List<RetrieverPort> retrieverPorts;

    @Test
    @DisplayName("装配：召回口只有一个 Bean，真实实现顶掉了 mock")
    void singleRetrieverCandidate() {
        org.assertj.core.api.Assertions.assertThat(retrieverPorts)
                .hasSize(1)
                .first()
                .isInstanceOf(FakePorts.MarkerRetriever.class);
    }
}

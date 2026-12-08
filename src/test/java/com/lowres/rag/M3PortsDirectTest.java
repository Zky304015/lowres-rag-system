package com.lowres.rag;

import com.lowres.rag.api.port.CheckerPort;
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
 * 场景三：M3 按契约文档直接实现 {@code GeneratorPort} / {@code CheckerPort}，
 * 同时容器里还存在一个形似 M3 服务的类。
 * <p>
 * 要求是"真实端口实现优先"：适配桥必须让开，否则就是两套都在跑，
 * 出问题时谁也说不清答案是谁生成的。这一条防的是"适配桥抢活"。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(M3PortsDirectTest.Wiring.class)
@TestPropertySource(properties = {
        "app.mock.enabled=false",
        "app.paths.runtime-config=target/test-runtime-config-ports.json",
        "app.paths.reports=target/test-reports-ports",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class M3PortsDirectTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GeneratorPort generator;

    @Autowired
    private CheckerPort checker;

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
        GeneratorPort generatorPort() {
            return new FakePorts.PortGenerator();
        }

        @Bean
        CheckerPort checkerPort() {
            return new FakePorts.PortChecker();
        }

        /** 故意放一个适配桥能认出来的服务类：验证有真实端口实现时它不会抢活 */
        @Bean
        FakePorts.FakeM3AnswerService verifiedAnswerService() {
            return new FakePorts.FakeM3AnswerService();
        }
    }

    @Test
    @DisplayName("装配：有真实端口实现时，适配桥让开")
    void adapterBacksOff() {
        assertThat(generator).isInstanceOf(FakePorts.PortGenerator.class);
        assertThat(checker).isInstanceOf(FakePorts.PortChecker.class);
    }

    @Test
    @DisplayName("问答：答案来自 M3 自己的端口实现，不是适配桥转出来的那份")
    void answerFromDirectPorts() throws Exception {
        mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"q\":\"乞力马扎罗山有多高？\",\"lang\":\"zh\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.answer").value("M3-PORT-ANSWER①"))
                .andExpect(jsonPath("$.data.claims[0].reason").value("端口实现自己校验"))
                .andExpect(jsonPath("$.data.degraded").value(false));
    }
}
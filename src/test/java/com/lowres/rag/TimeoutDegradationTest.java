package com.lowres.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 超时降级实测：把生成环节模拟成 1500ms，网关预算 1 秒。
 * <p>
 * 这是需求 4.8"任一题不出现 5xx、超时降级"的唯一硬证据。
 * 断言三件事：① 到点就返回，不等模型跑完；② degraded=true 且 HTTP 200；
 * ③ 已经拿到的证据照常返回，不是整包丢弃。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.integration.enabled=false",
        "app.mock.enabled=true",
        "app.timeout-seconds=1",
        "app.mock.slow-ms=1500",
        "app.paths.runtime-config=target/test-runtime-config-timeout.json",
        "app.paths.reports=target/test-reports-timeout",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class TimeoutDegradationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper mapper;

    @Test
    @DisplayName("生成超时：1 秒到点返回，degraded=true，证据保留")
    void generationTimeoutDegrades() throws Exception {
        long start = System.currentTimeMillis();
        MvcResult result = mockMvc.perform(post("/api/ask")
                        .contentType(JSON)
                        .content("""
                                {"q":"乞力马扎罗山海拔多少米？","system":"ours"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.degraded").value(true))
                .andExpect(jsonPath("$.data.abstained").value(true))
                .andReturn();
        long elapsed = System.currentTimeMillis() - start;

        JsonNode data = mapper.readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).path("data");
        // ① 确实按预算截断，没有等满 1500ms
        assertThat(elapsed)
                .as("应在 1 秒预算附近返回")
                .isLessThan(1400L);
        // ② 检索已完成的证据不丢
        assertThat(data.path("evidence").size())
                .as("检索在预算内完成，证据应保留")
                .isGreaterThan(0);
        // ③ 降级时给的是弃权话术，不是半截答案
        assertThat(data.path("answer").asText()).contains("现有资料不足");
    }

    @Test
    @DisplayName("正常耗时：未超预算时不置 degraded")
    void fastPathIsNotDegraded() throws Exception {
        mockMvc.perform(post("/api/retrieve")
                        .contentType(JSON)
                        .content("{\"q\":\"乞力马扎罗山\",\"k\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.degraded").value(false));
    }
}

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M4 接口测试：统一响应体、错误码、八个接口可调、评测任务可跑完。
 * 断言全部落在 {code, msg, data} 结构上，HTTP 状态一律 200。
 * <p>
 * 运行期配置与导出目录都指向 target/，避免测试改动污染 data/processed 与 reports/。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.integration.enabled=false",
        "app.mock.enabled=true",
        "app.paths.runtime-config=target/test-runtime-config.json",
        "app.paths.reports=target/test-reports",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class ApiContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper mapper;

    @Test
    @DisplayName("统一响应体：成功 code=0，数据在 data 里")
    void unifiedResponseShape() throws Exception {
        mockMvc.perform(get("/api/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.msg").value("ok"))
                .andExpect(jsonPath("$.data.segmentCount").isNumber());
    }

    @Test
    @DisplayName("问答主链路：返回答案、证据、断言三栏数据")
    void askHappyPath() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":"乞力马扎罗山海拔多少米？","lang":"zh","system":"ours"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();

        JsonNode data = mapper
                .readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .path("data");
        assertThat(data.path("answer").asText()).isNotBlank();
        assertThat(data.path("evidence").size()).isGreaterThan(0);
        assertThat(data.path("claims").size()).isGreaterThan(0);
        assertThat(data.path("abstained").asBoolean()).isFalse();
        // 证据编号必须从 1 开始连续，前端角标 ①②③ 依赖 rank
        assertThat(data.path("evidence").get(0).path("rank").asInt()).isEqualTo(1);
        // 角标文案与证据条数等长，前端 citations[rank-1] 直接取
        assertThat(data.path("citations").size()).isEqualTo(data.path("evidence").size());
        assertThat(data.path("citations").get(0).asText()).isEqualTo("①");
    }

    @Test
    @DisplayName("弃权路径：阈值调高后回答弃权且给出固定句式")
    void askAbstainWhenConfidenceTooLow() throws Exception {
        mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":"乞力马扎罗山海拔多少米？","system":"ours",
                                 "config":{"check.confidenceMin":0.99}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.abstained").value(true))
                .andExpect(jsonPath("$.data.answer").value("现有资料不足以回答该问题。"));
    }

    @Test
    @DisplayName("参数校验：空问题返回 1xxx，且 HTTP 仍是 200")
    void askBlankQuestion() throws Exception {
        mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":""}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1001))
                .andExpect(jsonPath("$.msg").isString());
    }

    @Test
    @DisplayName("召回与重排：候选带分数，重排按阈值保留")
    void retrieveAndRerank() throws Exception {
        mockMvc.perform(post("/api/retrieve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":"乞力马扎罗山海拔多少米？","k":20}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.candidates.length()").value(20))
                .andExpect(jsonPath("$.data.candidates[0].score").isNumber())
                .andExpect(jsonPath("$.data.candidates[0].segId").isString());

        mockMvc.perform(post("/api/rerank")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":"乞力马扎罗山海拔多少米？","candidates":[
                                  {"segId":"km-001","docId":"d1","text":"t1","translation":"海拔5895米","score":0.91,"lang":"sw"},
                                  {"segId":"tz-001","docId":"d2","text":"t2","translation":"大迁徙","score":0.12,"lang":"sw"}
                                ]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.kept.length()").value(1))
                .andExpect(jsonPath("$.data.kept[0].segId").value("km-001"));
    }

    @Test
    @DisplayName("断言校验：数值冲突判 contradict，并有证据定位")
    void checkDetectsContradiction() throws Exception {
        mockMvc.perform(post("/api/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"answer":"乞力马扎罗山海拔约4895米。",
                                 "evidence":[{"rank":1,"segId":"km-001","docId":"d1",
                                   "text":"Kilimanjaro ni mlima mrefu","translation":"乞力马扎罗山海拔5895米。",
                                   "score":0.91,"lang":"sw"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.claims[0].label").value("contradict"))
                // 定位用 segId，前端 claim.span.segId === evidence.segId 直接高亮
                .andExpect(jsonPath("$.data.claims[0].span.segId").value("km-001"));
    }

    @Test
    @DisplayName("配置读写：返回扁平结构，扁平键与点号键都能写，非法键整批拒绝")
    void configReadWrite() throws Exception {
        // 前端口径：扁平键 rerankThreshold
        mockMvc.perform(put("/api/config")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"rerankThreshold":0.6}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.rerankThreshold").value(0.6));

        // 旧口径：点号键 rerank.threshold，仍然兼容
        mockMvc.perform(put("/api/config")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"rerank.threshold":0.5}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.rerankThreshold").value(0.5));

        mockMvc.perform(put("/api/config")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"not.exist.key":1}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1001));
    }

    @Test
    @DisplayName("知识库：重建索引返回段数与耗时")
    void kbReindex() throws Exception {
        mockMvc.perform(post("/api/kb/reindex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("ok"))
                .andExpect(jsonPath("$.data.segmentCount").isNumber());
    }

    @Test
    @DisplayName("评测：四系统跑完整集，产出 4×7 指标")
    void evalRunsAllSystems() throws Exception {
        MvcResult started = mockMvc.perform(post("/api/eval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"setId":"default","systems":["b0","b1","b2","ours"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();

        String runId = mapper.readTree(started.getResponse().getContentAsString())
                .path("data").path("runId").asText();
        assertThat(runId).startsWith("run-");

        JsonNode statusNode = null;
        for (int i = 0; i < 60; i++) {
            MvcResult polled = mockMvc.perform(get("/api/eval/" + runId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andReturn();
            statusNode = mapper.readTree(polled.getResponse().getContentAsString()).path("data");
            if (!"running".equals(statusNode.path("status").asText())) {
                break;
            }
            Thread.sleep(100);
        }

        assertThat(statusNode).isNotNull();
        assertThat(statusNode.path("status").asText()).isEqualTo("done");
        assertThat(statusNode.path("metrics").size()).isEqualTo(28);
    }

    @Test
    @DisplayName("评测：不存在的 runId 返回 5002")
    void evalRunNotFound() throws Exception {
        mockMvc.perform(get("/api/eval/run-not-exist"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(5002));
    }
}

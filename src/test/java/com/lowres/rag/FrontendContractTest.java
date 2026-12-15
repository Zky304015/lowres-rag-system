package com.lowres.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 与 M5 前端的字段契约测试：前端不改代码就能接。
 * <p>
 * 断言全部照抄 `frontend/src/api/types.ts` 里的字段名与结构，
 * 一旦服务端把字段名改回去（比如 rank 改回 index、config 加回嵌套），本测试立刻红。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.integration.enabled=false",
        "app.mock.enabled=true",
        "app.paths.runtime-config=target/test-runtime-config-frontend.json",
        "app.paths.reports=target/test-reports-frontend",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class FrontendContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper mapper;

    @Test
    @DisplayName("配置：扁平一层，键名与前端 AppConfig 一致")
    void configIsFlat() throws Exception {
        mockMvc.perform(get("/api/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.topK").isNumber())
                .andExpect(jsonPath("$.data.bm25Weight").isNumber())
                .andExpect(jsonPath("$.data.rerankThreshold").isNumber())
                .andExpect(jsonPath("$.data.keepN").isNumber())
                .andExpect(jsonPath("$.data.model").isString())
                .andExpect(jsonPath("$.data.maxTokens").isNumber())
                .andExpect(jsonPath("$.data.temperature").isNumber())
                .andExpect(jsonPath("$.data.supportRatioMin").isNumber())
                .andExpect(jsonPath("$.data.confidenceMin").isNumber())
                .andExpect(jsonPath("$.data.maxRepairRounds").isNumber())
                .andExpect(jsonPath("$.data.checkEnabled").isBoolean())
                // 前端 AppConfig 没有 config / editableKeys 这一层
                .andExpect(jsonPath("$.data.config").doesNotExist())
                .andExpect(jsonPath("$.data.editableKeys").doesNotExist());
    }

    @Test
    @DisplayName("配置：前端保存时整个 AppConfig 回传，不能因此报 1001")
    void configSaveRoundTrip() throws Exception {
        String body = """
                {"topK":12,"bm25Weight":0.4,"vectorWeight":0.6,"rerankThreshold":0.45,"keepN":5,
                 "model":"low-res-demo","maxTokens":512,"temperature":0.3,
                 "supportRatioMin":0.5,"confidenceMin":0.45,"maxRepairRounds":2,
                 "checkEnabled":true}
                """;
        mockMvc.perform(put("/api/config")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.topK").value(12));
        // 复原，避免影响其它用例
        mockMvc.perform(post("/api/config/reset")).andExpect(jsonPath("$.code").value(0));
    }

    @Test
    @DisplayName("问答：evidence.rank、claim.span.segId、citations 与前端一致")
    void askShapeMatchesFrontend() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":"乞力马扎罗山海拔多少米？","lang":"zh","system":"ours"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();

        JsonNode data = readData(result);
        JsonNode evidence = data.path("evidence");
        assertThat(evidence.size()).isGreaterThan(0);

        JsonNode first = evidence.get(0);
        // 前端 EvidencePanel 用 rank 排序与展示
        assertThat(first.path("rank").asInt()).isEqualTo(1);
        assertThat(first.path("index").isMissingNode()).isTrue();
        assertThat(first.path("segId").asText()).isNotBlank();
        assertThat(first.path("translation").asText()).isNotBlank();

        // 前端 AskView 用 citations[rank-1] 做角标
        assertThat(data.path("citations").size()).isEqualTo(evidence.size());
        assertThat(data.path("citations").get(0).asText()).isEqualTo("①");

        // 前端 EvidencePanel 用 claim.span.segId 比对高亮
        JsonNode claim = data.path("claims").get(0);
        assertThat(claim.path("span").has("segId")).isTrue();
        assertThat(claim.path("span").path("segId").asText()).isNotBlank();
        assertThat(claim.path("span").has("evidenceIndex")).isFalse();
    }

    @Test
    @DisplayName("问答：system 传前端写法 B1 也能跑通，返回结构不变")
    void askAcceptsFrontendSystemKey() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":"乞力马扎罗山海拔多少米？","lang":"zh","system":"B1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.abstained").value(false))
                .andReturn();

        JsonNode data = readData(result);
        assertThat(data.path("evidence").size()).isGreaterThan(0);

        // 历史记录里的 system 也统一成前端写法，历史页的系统标签才能正确显示
        MvcResult history = mockMvc.perform(get("/api/history")).andExpect(status().isOk()).andReturn();
        JsonNode latest = readData(history).get(0);
        assertThat(latest.path("system").asText()).isIn("B0", "B1", "B2", "ours");
    }

    @Test
    @DisplayName("问答：config 覆盖用扁平键，改了确实生效")
    void askAcceptsFlatConfigOverride() throws Exception {
        MvcResult narrow = mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":"乞力马扎罗山海拔多少米？","system":"ours","config":{"topK":5,"keepN":1}}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        int narrowSize = readData(narrow).path("evidence").size();

        MvcResult wide = mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":"乞力马扎罗山海拔多少米？","system":"ours","config":{"topK":20,"keepN":5}}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        int wideSize = readData(wide).path("evidence").size();

        assertThat(narrowSize).isLessThan(wideSize);
    }

    @Test
    @DisplayName("问答：语料里根本没有的问句要弃权，不能拿别的题材硬答")
    void offTopicQuestionAbstains() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":"火星地表平均气温是多少度？","system":"ours"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = readData(result);

        assertThat(data.path("abstained").asBoolean()).isTrue();
        // 相关段落分数被压到 rerank 阈值以下，证据集合会被重排层整体过滤掉，所以证据为空是正常的
        assertThat(data.path("evidence").size()).isZero();
        assertThat(data.path("confidence").asDouble()).isLessThan(0.45);
        assertThat(data.path("answer").asText()).contains("不足以");
    }

    @Test
    @DisplayName("评测：返回 EvalProgress{runId,setId,progress,metrics}，指标用展示名")
    void evalProgressShape() throws Exception {
        MvcResult started = mockMvc.perform(post("/api/eval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"setId":"eval30","systems":["B0","B1","B2","ours"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.runId").isString())
                // 前端进度条直接读 progress（数字），不是嵌套对象
                .andExpect(jsonPath("$.data.progress").isNumber())
                .andReturn();

        String runId = readData(started).path("runId").asText();
        assertThat(runId).startsWith("run-");

        JsonNode statusNode = null;
        for (int i = 0; i < 80; i++) {
            MvcResult polled = mockMvc.perform(get("/api/eval/" + runId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andReturn();
            statusNode = readData(polled);
            if (!"running".equals(statusNode.path("status").asText())) {
                break;
            }
            Thread.sleep(100);
        }

        assertThat(statusNode).isNotNull();
        assertThat(statusNode.path("status").asText()).isEqualTo("done");
        assertThat(statusNode.path("setId").asText()).isEqualTo("eval30");
        assertThat(statusNode.path("progress").asInt()).isEqualTo(100);

        JsonNode metrics = statusNode.path("metrics");
        assertThat(metrics.size()).isEqualTo(32);
        // 前端 SystemKey 是大写 B，metric 是展示名
        assertThat(metrics.get(0).path("system").asText()).isIn("B0", "B1", "B2", "ours");
        assertThat(metrics.get(0).path("metric").asText()).isIn(
                "EM", "F1", "幻觉率", "Recall@5", "NDCG@5", "误拒率", "P95延迟", "要点覆盖率");
    }

    @Test
    @DisplayName("对比页：GET /api/compare 返回四系统指标与逐题明细")
    void compareDataset() throws Exception {
        mockMvc.perform(post("/api/eval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"setId":"eval30","systems":["B0","B1","B2","ours"]}
                                """))
                .andExpect(status().isOk());
        Thread.sleep(1500);

        MvcResult result = mockMvc.perform(get("/api/compare").param("setId", "eval30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.questionCount").isNumber())
                .andReturn();

        JsonNode data = readData(result);
        assertThat(data.path("questionCount").asInt()).isGreaterThan(0);
        assertThat(data.path("metrics").size()).isEqualTo(32);

        JsonNode question = data.path("questions").get(0);
        assertThat(question.path("qid").asText()).isNotBlank();
        assertThat(question.path("system").asText()).isIn("B0", "B1", "B2", "ours");
        assertThat(question.has("evidence")).isTrue();
        assertThat(question.has("claims")).isTrue();
    }

    @Test
    @DisplayName("历史页：GET /api/history 能回看刚才的问答")
    void historyAfterAsk() throws Exception {
        mockMvc.perform(post("/api/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"q":"乞力马扎罗山在哪？","lang":"zh","system":"ours"}
                                """))
                .andExpect(status().isOk());

        MvcResult result = mockMvc.perform(get("/api/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();

        JsonNode list = readData(result);
        assertThat(list.isArray()).isTrue();
        assertThat(list.size()).isGreaterThan(0);

        JsonNode latest = list.get(0);
        assertThat(latest.path("q").asText()).isEqualTo("乞力马扎罗山在哪？");
        assertThat(latest.path("id").asText()).startsWith("h-");
        assertThat(latest.path("ts").asText()).isNotBlank();
        assertThat(latest.has("evidence")).isTrue();
        assertThat(latest.has("claims")).isTrue();
    }

    @Test
    @DisplayName("配置：M3 的校验参数也在同一份扁平视图里，按 kebab 写法也能保存")
    void configCarriesCheckTuning() throws Exception {
        mockMvc.perform(get("/api/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.supportThreshold").isNumber())
                .andExpect(jsonPath("$.data.weightSemantic").isNumber())
                .andExpect(jsonPath("$.data.maxClaimLength").isNumber())
                .andExpect(jsonPath("$.data.targetSupportRatio").isNumber());

        // 成员3 文档里用的是 yml 风格键名，网关要能直接吃
        mockMvc.perform(put("/api/config")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"support-threshold":0.72,"weight-semantic":0.55,"evidence-top-k":4}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.supportThreshold").value(0.72))
                .andExpect(jsonPath("$.data.weightSemantic").value(0.55))
                .andExpect(jsonPath("$.data.evidenceTopK").value(4));

        mockMvc.perform(post("/api/config/reset")).andExpect(jsonPath("$.code").value(0));
    }

    @Test
    @DisplayName("统计：题数由网关自己数评测集，M1 没实现 stats 也不为空")
    void statsFallbackWithoutKb() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();

        JsonNode data = readData(result);
        assertThat(data.path("questionCount").asInt()).isGreaterThan(0);
        assertThat(data.path("segmentCount").asInt()).isGreaterThan(0);
        assertThat(data.path("lastIndexTime").isTextual()).isTrue();
    }

    @Test
    @DisplayName("知识库：导入告警是结构化对象，前端表格能直接取 line 与 message")
    void kbImportWarningsAreStructured() throws Exception {
        // 带一个够大的文件，让 mock 知识库进入"有跳过项"的分支，才拿得到告警
        MockMultipartFile file = new MockMultipartFile("file", "corpus.tsv", "text/tab-separated-values",
                "x".repeat(9000).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        MvcResult result = mockMvc.perform(multipart("/api/kb/import").file(file).param("lang", "sw"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.file").value("corpus.tsv"))
                .andReturn();

        JsonNode warnings = readData(result).path("warnings");
        assertThat(warnings.isArray()).isTrue();
        assertThat(warnings.size()).isGreaterThan(0);
        JsonNode first = warnings.get(0);
        assertThat(first.path("line").asInt()).isGreaterThan(0);
        assertThat(first.path("message").asText()).isNotBlank();
    }

    private JsonNode readData(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body).path("data");
    }
}

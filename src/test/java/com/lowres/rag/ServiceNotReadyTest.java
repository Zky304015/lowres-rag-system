package com.lowres.rag;

import com.lowres.rag.api.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * mock 关闭、成员1/2/3 尚未接入时的行为：服务必须能启动，接口必须给出明确信号。
 * <p>
 * 这一层最容易出事：如果端口缺 Bean，应用直接起不来，全组联调停摆；
 * 如果接口静默返回空数据，前端会以为是"没检索到"而不是"模块还没写"。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.integration.enabled=false",
        "app.mock.enabled=false",
        "app.paths.runtime-config=target/test-runtime-config-nomock.json",
        "app.paths.reports=target/test-reports-nomock",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class ServiceNotReadyTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("9001：知识库未接入时，建索引明确报模块尚未接入而不是 500")
    void kbReindexNotReady() throws Exception {
        mockMvc.perform(post("/api/kb/reindex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.SERVICE_NOT_READY.code()))
                .andExpect(jsonPath("$.msg").value(org.hamcrest.Matchers.containsString("M1")));
    }

    @Test
    @DisplayName("9001：知识库未接入时，导入同样给出明确错误码")
    void kbImportNotReady() throws Exception {
        mockMvc.perform(post("/api/kb/import?lang=sw"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.SERVICE_NOT_READY.code()));
    }

    @Test
    @DisplayName("问答链路：模块未接入时降级返回，不抛 500，仍给出可展示的弃权话术")
    void askDegradesWhenPortsMissing() throws Exception {
        mockMvc.perform(post("/api/ask").contentType(JSON).content("{\"q\":\"乞力马扎罗山海拔多少米？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.degraded").value(true))
                .andExpect(jsonPath("$.data.abstained").value(true))
                .andExpect(jsonPath("$.data.answer").isString());
    }

    @Test
    @DisplayName("召回接口：模块未接入时返回空列表 + degraded 标记，前端据此提示")
    void retrieveDegradesWhenPortsMissing() throws Exception {
        mockMvc.perform(post("/api/retrieve").contentType(JSON).content("{\"q\":\"乞力马扎罗山\",\"k\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.degraded").value(true))
                .andExpect(jsonPath("$.data.candidates.length()").value(0));
    }
}

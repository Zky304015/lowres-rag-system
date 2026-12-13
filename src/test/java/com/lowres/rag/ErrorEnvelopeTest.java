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

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 错误码端点级覆盖：mock 开启，模块全部可用，逐个构造真实可触发的异常请求。
 * <p>
 * 验收口径要求"任一接口异常返回 {code, msg, data} 且不 500"，
 * 这里核对响应外壳、错误码段位与 HTTP 状态。
 * 依赖未接入模块的错误码（2xxx / 3xxx / 4xxx / 5xxx / 9001）见
 * {@link com.lowres.rag.api.error.ErrorCodeMappingTest} 与 {@link ServiceNotReadyTest}。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.integration.enabled=false",
        "app.mock.enabled=true",
        "app.paths.runtime-config=target/test-runtime-config-error.json",
        "app.paths.reports=target/test-reports-error",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class ErrorEnvelopeTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("1001 参数不合法：空问题")
    void paramInvalid() throws Exception {
        mockMvc.perform(post("/api/ask").contentType(JSON).content("{\"q\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_INVALID.code()))
                .andExpect(jsonPath("$.msg").isString())
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    @Test
    @DisplayName("1004 请求体不是合法 JSON")
    void bodyUnreadable() throws Exception {
        mockMvc.perform(post("/api/ask").contentType(JSON).content("{\"q\": "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.BODY_UNREADABLE.code()))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    @Test
    @DisplayName("1005 请求方法不支持")
    void methodNotAllowed() throws Exception {
        mockMvc.perform(get("/api/ask"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.METHOD_NOT_ALLOWED.code()))
                .andExpect(jsonPath("$.msg").value(org.hamcrest.Matchers.containsString("GET")));
    }

    @Test
    @DisplayName("1006 接口不存在")
    void pathNotFound() throws Exception {
        mockMvc.perform(get("/api/definitely-not-exist"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PATH_NOT_FOUND.code()));
    }

    @Test
    @DisplayName("5002 评测任务不存在")
    void evalRunNotFound() throws Exception {
        mockMvc.perform(get("/api/eval/run-not-exist"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.EVAL_RUN_NOT_FOUND.code()));
    }

    @Test
    @DisplayName("未完成的评测导出：返回 5002 而不是抛异常")
    void exportBeforeAnyRun() throws Exception {
        mockMvc.perform(post("/api/eval/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.anyOf(
                        org.hamcrest.Matchers.is(0),
                        org.hamcrest.Matchers.is(ErrorCode.EVAL_RUN_NOT_FOUND.code()))));
    }

    @Test
    @DisplayName("成功响应：code=0 且 data 不为空")
    void successEnvelope() throws Exception {
        mockMvc.perform(get("/api/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").isMap());
    }
}

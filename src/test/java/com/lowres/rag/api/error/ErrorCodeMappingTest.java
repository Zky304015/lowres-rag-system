package com.lowres.rag.api.error;

import com.lowres.rag.api.dto.ApiResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 错误码全量映射：不启动 Spring，直接喂给 GlobalExceptionHandler。
 * <p>
 * 目的有两个：
 * 1. 19 个错误码全部能转成 {code, msg, data} 且 HTTP 200 —— 包括那些当前还没法从
 *    真实接口触发的（2xxx 检索、3xxx 生成、4xxx 校验，模块尚未接入）；
 * 2. 码值不重复、分段正确 —— 防止后续加码时撞号。
 */
class ErrorCodeMappingTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("每个业务错误码都能映射成自身编号的响应外壳")
    void everyCodeMapsToItself() {
        for (ErrorCode code : ErrorCode.values()) {
            ResponseEntity<ApiResponse<Void>> response = handler.handleBiz(new BizException(code));

            assertThat(response.getStatusCode().value())
                    .as("%s 的 HTTP 状态", code)
                    .isEqualTo(200);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().code())
                    .as("%s 返回的 code", code)
                    .isEqualTo(code.code());
            assertThat(response.getBody().msg())
                    .as("%s 的 msg", code)
                    .isNotBlank();
            assertThat(response.getBody().data())
                    .as("%s 的 data 必须为空", code)
                    .isNull();
        }
    }

    @Test
    @DisplayName("错误码不重复，且落在 1xxx—9xxx 六个分段内")
    void codesAreUniqueAndSegmented() {
        Set<Integer> seen = new HashSet<>();
        for (ErrorCode code : ErrorCode.values()) {
            assertThat(seen.add(code.code()))
                    .as("错误码 %d 重复", code.code())
                    .isTrue();
            int segment = code.segment();
            assertThat(segment)
                    .as("%s 分段", code)
                    .isIn(1000, 2000, 3000, 4000, 5000, 9000);
            assertThat(code.code() - segment)
                    .as("%s 段内编号应在 1—999", code)
                    .isBetween(0, 999);
        }
    }

    @Test
    @DisplayName("1002 缺少请求参数")
    void missingParameter() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleMissingParam(
                new MissingServletRequestParameterException("k", "int"));
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.PARAM_MISSING.code());
        assertThat(response.getBody().msg()).contains("k");
    }

    @Test
    @DisplayName("1003 参数类型不匹配")
    void typeMismatch() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleTypeMismatch(
                new MethodArgumentTypeMismatchException("abc", Integer.class, "k", null,
                        new NumberFormatException("For input string: abc")));
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.PARAM_TYPE_MISMATCH.code());
        assertThat(response.getBody().msg()).contains("k");
    }

    @Test
    @DisplayName("9999 未预期异常兜底，仍然不抛 500")
    void unexpectedException() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleOther(new IllegalStateException("boom"));
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.INTERNAL.code());
        assertThat(response.getBody().msg()).isEqualTo(ErrorCode.INTERNAL.defaultMsg());
    }
}
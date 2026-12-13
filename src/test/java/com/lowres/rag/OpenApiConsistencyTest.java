package com.lowres.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 契约一致性：`docs/openapi.yaml` 与真实注册的路由必须一一对应。
 * <p>
 * 这条测试是「文档即契约」的机械保障 —— 有人加了接口忘了写文档、或者改了路径忘了同步，
 * 测试直接红。比人工对照可靠，也不需要引入 springdoc 之类的额外依赖。
 */
@SpringBootTest
@TestPropertySource(properties = {
        "app.integration.enabled=false",
        "app.mock.enabled=true",
        "app.paths.runtime-config=target/test-runtime-config-openapi.json",
        "app.paths.reports=target/test-reports-openapi",
        "app.paths.eval-set=target/not-exist-eval-set.jsonl"
})
class OpenApiConsistencyTest {

    private static final Path SPEC = Path.of("docs/openapi.yaml");

    /** Spring 自带错误转发端点，不属于业务契约 */
    private static final String ERROR_ENDPOINT = "/error";

    @Autowired
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    @DisplayName("契约文件存在")
    void specExists() {
        assertThat(Files.exists(SPEC))
                .as("缺少 docs/openapi.yaml")
                .isTrue();
    }

    @Test
    @DisplayName("OpenAPI 声明的接口集合 == 代码实际注册的接口集合")
    void specMatchesImplementation() throws Exception {
        Set<String> declared = declaredEndpoints();
        Set<String> implemented = implementedEndpoints();

        assertThat(implemented)
                .as("接口有实现但契约里没写，或路径/方法拼错")
                .containsExactlyInAnyOrderElementsOf(declared);
    }

    @Test
    @DisplayName("十五个接口一个不少")
    void endpointCount() throws Exception {
        assertThat(declaredEndpoints()).hasSize(15);
    }

    // ===== 契约侧 =====

    @SuppressWarnings("unchecked")
    private Set<String> declaredEndpoints() throws Exception {
        Map<String, Object> root;
        try (InputStream in = Files.newInputStream(SPEC)) {
            root = new Yaml().load(in);
        }
        Map<String, Object> paths = (Map<String, Object>) root.get("paths");
        Set<String> result = new TreeSet<>();
        paths.forEach((path, node) -> {
            Map<String, Object> operations = (Map<String, Object>) node;
            for (String method : operations.keySet()) {
                if ("GET".equalsIgnoreCase(method) || "POST".equalsIgnoreCase(method)
                        || "PUT".equalsIgnoreCase(method) || "DELETE".equalsIgnoreCase(method)) {
                    result.add(method.toUpperCase() + " " + path);
                }
            }
        });
        return result;
    }

    // ===== 实现侧 =====

    private Set<String> implementedEndpoints() {
        Set<String> result = new TreeSet<>();
        for (Map.Entry<RequestMappingInfo, ?> entry : handlerMapping.getHandlerMethods().entrySet()) {
            RequestMappingInfo info = entry.getKey();
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPatternValues()) {
                if (ERROR_ENDPOINT.equals(pattern)) {
                    continue;
                }
                if (methods.isEmpty()) {
                    // 未限定方法的映射按 GET 记，业务代码里不应出现
                    result.add("GET " + pattern);
                    continue;
                }
                for (RequestMethod method : methods) {
                    result.add(method.name() + " " + pattern);
                }
            }
        }
        return result;
    }
}

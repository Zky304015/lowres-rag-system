package com.lowres.rag.service.generate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 模型调用：OpenAI 兼容的 /chat/completions，带超时与指数退避重试。
 *
 * <p>配置来源优先级：环境变量 &gt; JVM 参数 &gt; application.yml。
 * <ul>
 *   <li>{@code LOWRES_LLM_BASE_URL} / {@code -Dlowres.llm.baseUrl}，默认 https://api.openai.com/v1</li>
 *   <li>{@code LOWRES_LLM_API_KEY} / {@code -Dlowres.llm.apiKey}，为空则视为未配置</li>
 *   <li>{@code app.generate.model} 决定模型名，为空同样视为未配置</li>
 * </ul>
 * 未配置时 {@link #available()} 返回 false，上层自动走本地抽取式兜底，保证离线也能演示。</p>
 */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    private static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";

    private final GenerateSettings settings;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http;
    private final String baseUrl;
    private final String apiKey;

    public LlmClient(GenerateSettings settings) {
        this.settings = settings;
        this.baseUrl = trimSlash(firstNonBlank(
                System.getenv("LOWRES_LLM_BASE_URL"),
                System.getProperty("lowres.llm.baseUrl"),
                DEFAULT_BASE_URL));
        this.apiKey = firstNonBlank(
                System.getenv("LOWRES_LLM_API_KEY"),
                System.getProperty("lowres.llm.apiKey"),
                "");
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(1, settings.getTimeoutSeconds())))
                .build();
    }

    /** 是否具备真实调用条件（配置了模型名与 Key）。 */
    public boolean available() {
        return apiKey != null && !apiKey.isBlank()
                && settings.getModel() != null && !settings.getModel().isBlank();
    }

    /** 当前模型名，供日志与响应元信息使用。 */
    public String modelName() {
        return settings.getModel() == null ? "" : settings.getModel();
    }

    /**
     * 单轮问答调用，失败返回 {@link Optional#empty()}，由调用方回退。
     *
     * @param system 系统提示
     * @param user   用户提示
     */
    public Optional<String> chat(String system, String user) {
        if (!available()) {
            return Optional.empty();
        }
        int attempts = Math.max(1, settings.getMaxRetries() + 1);
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                Optional<String> answer = callOnce(system, user);
                if (answer.isPresent() && !answer.get().isBlank()) {
                    return answer;
                }
            } catch (Exception e) {
                log.warn("模型调用失败（第 {}/{} 次）：{}", attempt, attempts, e.toString());
            }
            if (attempt < attempts) {
                sleep(300L * attempt);
            }
        }
        return Optional.empty();
    }

    private Optional<String> callOnce(String system, String user) throws Exception {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", settings.getModel());
        body.put("temperature", settings.getTemperature());
        body.put("max_tokens", settings.getMaxTokens());
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", system == null ? "" : system);
        messages.addObject().put("role", "user").put("content", user == null ? "" : user);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofSeconds(Math.max(1, settings.getTimeoutSeconds())))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(
                        mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException("HTTP " + response.statusCode() + " " + abbreviate(response.body()));
        }
        JsonNode root = mapper.readTree(response.body());
        String content = root.path("choices").path(0).path("message").path("content").asText("");
        return content.isBlank() ? Optional.empty() : Optional.of(content.trim());
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
    }

    private static String trimSlash(String url) {
        String s = url == null ? "" : url.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        String s = text.replaceAll("\\s+", " ");
        return s.length() <= 160 ? s : s.substring(0, 160) + "…";
    }
}
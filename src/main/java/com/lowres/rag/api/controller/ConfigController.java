package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.config.RuntimeConfig;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GET/PUT /api/config：运行配置读写。
 * <p>
 * 返回结构 {config: 当前值, editableKeys: 可改项白名单}，前端设置页据此渲染表单，
 * 不要在页面里硬编码可选项 —— 契约变了表单跟着变。
 */
@RestController
@RequestMapping("/api")
public class ConfigController {

    private final RuntimeConfig runtimeConfig;

    public ConfigController(RuntimeConfig runtimeConfig) {
        this.runtimeConfig = runtimeConfig;
    }

    @GetMapping("/config")
    public ApiResponse<Map<String, Object>> get() {
        return ApiResponse.ok(payload());
    }

    @PutMapping("/config")
    public ApiResponse<Map<String, Object>> put(@RequestBody @NotNull Map<String, Object> patch) {
        runtimeConfig.patch(patch);
        return ApiResponse.ok(payload());
    }

    /** 恢复默认值：单独一个入口，避免与 PUT /api/config 的请求体冲突 */
    @PostMapping("/config/reset")
    public ApiResponse<Map<String, Object>> reset() {
        runtimeConfig.reset();
        return ApiResponse.ok(payload());
    }

    private Map<String, Object> payload() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("config", runtimeConfig.snapshot());
        body.put("editableKeys", RuntimeConfig.editableKeys());
        return body;
    }
}
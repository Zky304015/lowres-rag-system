package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.AppConfigView;
import com.lowres.rag.config.ConfigKeys;
import com.lowres.rag.config.RuntimeConfig;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * GET/PUT /api/config、POST /api/config/reset：运行配置读写。
 * <p>
 * 对外只有扁平一层 {@link AppConfigView}，与前端 src/api/types.ts 的 AppConfig 逐字一致，
 * 前端 Object.assign 直接绑表单，不再多包一层 {config, editableKeys}。
 * 请求体同时接受扁平名（topK）与点号名（retrieve.topK），历史调用方不用改。
 */
@RestController
@RequestMapping("/api")
public class ConfigController {

    private final RuntimeConfig runtimeConfig;

    public ConfigController(RuntimeConfig runtimeConfig) {
        this.runtimeConfig = runtimeConfig;
    }

    @GetMapping("/config")
    public ApiResponse<AppConfigView> get() {
        return ApiResponse.ok(AppConfigView.from(runtimeConfig.snapshot()));
    }

    @PutMapping("/config")
    public ApiResponse<AppConfigView> put(@RequestBody @NotNull Map<String, Object> patch) {
        runtimeConfig.patch(ConfigKeys.normalize(patch));
        return ApiResponse.ok(AppConfigView.from(runtimeConfig.snapshot()));
    }

    /** 恢复默认值：单独一个入口，避免与 PUT /api/config 的请求体冲突 */
    @PostMapping("/config/reset")
    public ApiResponse<AppConfigView> reset() {
        runtimeConfig.reset();
        return ApiResponse.ok(AppConfigView.from(runtimeConfig.snapshot()));
    }
}
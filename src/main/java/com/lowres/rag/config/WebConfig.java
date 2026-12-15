package com.lowres.rag.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 配置：跨域。
 * 前端 vite 默认跑在 5173，跨域白名单由 app.cors.allowed-origins 控制，不硬编码。
 *
 * <p>用 allowedOriginPatterns 而不是 allowedOrigins：vite 端口被占用时会自动顺延（5174、5175…），
 * 精确匹配的白名单一旦对不上，浏览器拿到的就是一个纯文本 403，前端只能显示"环境异常"。
 * 通配写法（如 {@code http://localhost:*}）只在 allowedOriginPatterns 下生效。</p>
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AppProperties props;

    public WebConfig(AppProperties props) {
        this.props = props;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = props.getCors().getAllowedOrigins().toArray(new String[0]);
        registry.addMapping("/api/**")
                .allowedOriginPatterns(origins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);
    }
}
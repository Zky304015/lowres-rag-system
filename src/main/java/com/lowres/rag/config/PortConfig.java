package com.lowres.rag.config;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.error.BizException;
import com.lowres.rag.api.error.ErrorCode;
import com.lowres.rag.api.port.CheckerPort;
import com.lowres.rag.api.port.GeneratorPort;
import com.lowres.rag.api.port.KbPort;
import com.lowres.rag.api.port.RerankerPort;
import com.lowres.rag.api.port.RetrieverPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * 端口接线：mock 关闭时的兜底实现。
 * <p>
 * 真实实现由成员1/2/3 完成，届时只需在各自 service 包下写一个
 * {@code @Component implements XxxPort} 的适配类，Spring 会优先注入它，
 * 本类可以整体删除。当前之所以保留兜底，是为了让
 * {@code app.mock.enabled=false} 时服务仍能启动而不是因缺少 Bean 起不来。
 */
@Configuration
@ConditionalOnProperty(name = "app.mock.enabled", havingValue = "false")
public class PortConfig {

    private static BizException notReady(String module) {
        return new BizException(ErrorCode.SERVICE_NOT_READY,
                module + " 尚未接入：请在 service 包下实现对应 XxxPort，或把 app.mock.enabled 置回 true");
    }

    @Bean
    RetrieverPort retrieverPort() {
        return (q, k) -> {
            throw notReady("M1 召回");
        };
    }

    @Bean
    RerankerPort rerankerPort() {
        return (q, candidates) -> {
            throw notReady("M2 重排");
        };
    }

    @Bean
    GeneratorPort generatorPort() {
        return (q, lang, evidence, system) -> {
            throw notReady("M3 生成");
        };
    }

    @Bean
    CheckerPort checkerPort() {
        return (answer, evidence) -> {
            throw notReady("M3 校验");
        };
    }

    @Bean
    KbPort kbPort() {
        return new KbPort() {
            @Override
            public KbStats stats() {
                throw notReady("M1 知识库");
            }

            @Override
            public ImportOutcome importCorpus(String lang, String filename, long bytes) {
                throw notReady("M1 知识库");
            }

            @Override
            public ReindexOutcome reindex() {
                throw notReady("M1 知识库");
            }
        };
    }

    /** 给 IDE 一个引用点，避免未使用告警 */
    static List<Class<?>> ports() {
        return List.of(RetrieverPort.class, RerankerPort.class, GeneratorPort.class,
                CheckerPort.class, KbPort.class, CandidateItem.class, EvidenceItem.class, ClaimItem.class);
    }
}
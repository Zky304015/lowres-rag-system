package com.lowres.rag.config;

import com.lowres.rag.api.error.BizException;
import com.lowres.rag.api.error.ErrorCode;
import com.lowres.rag.api.port.CheckerPort;
import com.lowres.rag.api.port.GeneratorPort;
import com.lowres.rag.api.port.KbPort;
import com.lowres.rag.api.port.RerankerPort;
import com.lowres.rag.api.port.RetrieverPort;
import com.lowres.rag.api.port.m3.M3Bridge;
import com.lowres.rag.api.port.mock.MockCheckerPort;
import com.lowres.rag.api.port.mock.MockGeneratorPort;
import com.lowres.rag.api.port.mock.MockKbPort;
import com.lowres.rag.api.port.mock.MockRerankerPort;
import com.lowres.rag.api.port.mock.MockRetrieverPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * 端口装配的唯一入口：五个能力口各给一个"默认实现"，谁提供了真实实现谁就生效。
 * <p>
 * 为什么必须写在自动配置里，而不是普通的 {@code @Configuration}：
 * {@link ConditionalOnMissingBean} 只有对自动配置类才保证"用户 Bean 先注册、条件后判断"。
 * 写在普通配置类里，条件可能在成员1/2/3 的 {@code @Component} 被扫到之前就判完，
 * 于是出现"他们交了代码、但网关还在用 mock"或者"两个 Bean 撞车启动失败"这种不确定性。
 * <p>
 * 装配优先级（从高到低），三种情况都不用改任何配置：
 * <ol>
 *   <li><b>成员自己实现的端口</b>：{@code @Component implements XxxPort} → 默认实现自动退让；</li>
 *   <li><b>M3 的一体化服务</b>：只提供 {@code VerifiedAnswerService.answer(...)} 时，
 *       由 {@link M3Bridge} 顶上 {@code GeneratorPort} 与 {@code CheckerPort}；</li>
 *   <li><b>什么都没交</b>：{@code app.mock.enabled=true} 走 mock；
 *       {@code false} 时给出可读的 9001，保证应用能启动、接口不抛 500。</li>
 * </ol>
 * 这条链意味着：一个模块先交，只需要把类推上来，页面立刻能用它跑；
 * 不会因为"别的模块还没交"而整站起不来。
 */
@AutoConfiguration
public class PortWiringAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(PortWiringAutoConfiguration.class);

    private static BizException notReady(String module) {
        return new BizException(ErrorCode.SERVICE_NOT_READY,
                module + " 尚未接入：在 service 包下实现对应 XxxPort 即可（加 @Component 自动顶掉默认实现，不用改配置）");
    }

    // ===== 五个能力口：默认实现都带 @ConditionalOnMissingBean =====

    @Bean
    @ConditionalOnMissingBean(RetrieverPort.class)
    RetrieverPort retrieverPort(AppProperties props) {
        if (props.getMock().isEnabled()) {
            log.info("召回口未接入真实实现，使用 mock（MockRetrieverPort）");
            return new MockRetrieverPort();
        }
        return (q, k) -> {
            throw notReady("M1 召回");
        };
    }

    @Bean
    @ConditionalOnMissingBean(RerankerPort.class)
    RerankerPort rerankerPort(AppProperties props, RuntimeConfig config) {
        if (props.getMock().isEnabled()) {
            log.info("重排口未接入真实实现，使用 mock（MockRerankerPort）");
            return new MockRerankerPort(config);
        }
        return (q, candidates) -> {
            throw notReady("M2 重排");
        };
    }

    @Bean
    @ConditionalOnMissingBean(GeneratorPort.class)
    GeneratorPort generatorPort(AppProperties props, ObjectProvider<M3Bridge> bridge) {
        if (props.getMock().isEnabled()) {
            log.info("生成口未接入真实实现，使用 mock（MockGeneratorPort）");
            return new MockGeneratorPort(props);
        }
        M3Bridge m3 = bridge.getIfAvailable();
        if (m3 != null) {
            log.info("生成口走 M3 适配桥（M3Bridge），未提供 generateOnly 时按一体化调用");
            return m3::generate;
        }
        return (q, lang, evidence, system) -> {
            throw notReady("M3 生成");
        };
    }

    @Bean
    @ConditionalOnMissingBean(CheckerPort.class)
    CheckerPort checkerPort(AppProperties props, ObjectProvider<M3Bridge> bridge) {
        if (props.getMock().isEnabled()) {
            log.info("校验口未接入真实实现，使用 mock（MockCheckerPort）");
            return new MockCheckerPort();
        }
        M3Bridge m3 = bridge.getIfAvailable();
        if (m3 != null) {
            return m3::check;
        }
        return (answer, evidence) -> {
            throw notReady("M3 校验");
        };
    }

    @Bean
    @ConditionalOnMissingBean(KbPort.class)
    KbPort kbPort(AppProperties props) {
        if (props.getMock().isEnabled()) {
            log.info("知识库口未接入真实实现，使用 mock（MockKbPort）");
            return new MockKbPort();
        }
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

    // ===== M3 适配桥：默认开启，M3 直接实现端口时它自然不会被用到 =====

    /**
     * 适配桥只在没有任何 {@code GeneratorPort} 真实实现时才起作用
     * （见上面两个 @Bean 的 {@code ObjectProvider}），所以不需要人工判断 M3 选了甲案还是乙案。
     * 留一个 {@code app.m3.adapter-enabled=false} 的开关，是为了将来 M3 的类名恰好与适配桥识别的名字撞车时能关掉。
     */
    @Bean
    @ConditionalOnProperty(name = "app.m3.adapter-enabled", havingValue = "true", matchIfMissing = true)
    M3Bridge m3Bridge(ApplicationContext context) {
        return new M3Bridge(context);
    }
}
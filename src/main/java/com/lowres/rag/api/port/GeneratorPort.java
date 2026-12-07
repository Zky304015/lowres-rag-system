package com.lowres.rag.api.port;

import com.lowres.rag.api.dto.EvidenceItem;

import java.util.List;

/**
 * 生成端口：由 M3（成员3）实现。
 * <p>
 * 约定：
 * <ul>
 *   <li>答案中每个事实句末必须带角标 ①②③…，与 evidence.index 对应；</li>
 *   <li>citations 为答案中实际出现的证据编号，必须落在 evidence 集合内；</li>
 *   <li>B0（无检索）调用时 evidence 为空，走参数知识作答；</li>
 *   <li>超时 10 秒内必须返回，失败抛 BizException(3001/3002) 由网关降级。</li>
 * </ul>
 */
public interface GeneratorPort {

    GeneratedAnswer generate(String q, String lang, List<EvidenceItem> evidence, String system);

    /**
     * @param answer     答案正文
     * @param citations  引用的证据编号
     * @param confidence 生成侧自评置信度 0—1
     * @param degraded   是否降级
     * @param abstained  生成侧是否主动弃权
     */
    record GeneratedAnswer(
            String answer,
            List<Integer> citations,
            double confidence,
            boolean degraded,
            boolean abstained
    ) {
    }
}
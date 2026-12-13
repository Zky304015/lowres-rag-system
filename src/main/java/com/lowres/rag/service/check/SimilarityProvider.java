package com.lowres.rag.service.check;

/**
 * 语义相似度接口：当前由 {@link CharNgramSimilarity} 提供工程近似实现，
 * 后续接入 LaBSE / bge-m3 等跨语言向量模型时只需新增实现并切换注入，校验逻辑无需改动。
 */
public interface SimilarityProvider {

    /**
     * @return 0~1 的相似度，1 表示完全一致
     */
    double similarity(String a, String b);
}
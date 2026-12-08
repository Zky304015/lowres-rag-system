package com.lowres.rag.api.port;

import com.lowres.rag.api.dto.CandidateItem;

import java.util.List;

/**
 * 召回端口：由 M1（成员1）实现。
 * <p>
 * 网关只依赖本接口，不依赖 service/index 下的任何具体类，
 * 因此成员1 换 BM25、换向量库都不会影响 api 层。
 * <p>
 * 约定：
 * <ul>
 *   <li>返回按 score 降序，score 已归一化到 0—1；</li>
 *   <li>跨语查询时两路结果合并，各自带 lang 字段；</li>
 *   <li>索引未就绪时返回空列表，由调用方置 degraded，不要抛异常。</li>
 * </ul>
 */
public interface RetrieverPort {

    List<CandidateItem> retrieve(String q, int k);
}
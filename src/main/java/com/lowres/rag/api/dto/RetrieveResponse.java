package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 召回响应：candidates
 *
 * @param candidates 候选段，按归一化分数降序；跨语查询时混入目标语与译文两路
 * @param degraded   是否降级（索引未就绪时返回空列表并置 true）
 */
public record RetrieveResponse(List<CandidateItem> candidates, boolean degraded) {
}
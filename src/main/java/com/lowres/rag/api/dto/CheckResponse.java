package com.lowres.rag.api.dto;

import java.util.List;

/**
 * 校验响应：claims
 *
 * @param claims       断言列表，含 label 与 span
 * @param supportRatio 支持断言占比 0—1，低于阈值触发弃权
 */
public record CheckResponse(List<ClaimItem> claims, double supportRatio) {
}
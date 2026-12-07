package com.lowres.rag.api.port;

import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.EvidenceItem;

import java.util.List;

/**
 * 校验端口：由 M3（成员3）实现。
 * <p>
 * 约定：
 * <ul>
 *   <li>把答案切成最小断言，逐条与证据比对；</li>
 *   <li>label 只能是 support / contradict / unsupported / pending；</li>
 *   <li>span 必须能定位回某条证据的字符区间，定位不到用 ClaimSpan.none()；</li>
 *   <li>单条断言不超过 40 字，超长按谓词拆开。</li>
 * </ul>
 */
public interface CheckerPort {

    List<ClaimItem> check(String answer, List<EvidenceItem> evidence);
}
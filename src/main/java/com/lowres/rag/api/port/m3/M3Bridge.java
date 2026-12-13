package com.lowres.rag.api.port.m3;

import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimLabel;
import com.lowres.rag.api.dto.ClaimSpan;
import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.error.BizException;
import com.lowres.rag.api.error.ErrorCode;
import com.lowres.rag.api.port.GeneratorPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * M3 生成+校验的适配桥：让网关不必等 M3 决定用哪种形态。
 * <p>
 * <b>现状（集成后）：默认不走本类。</b> M3 已由
 * {@code api/port/wiring/M3GeneratorAdapter} 与 {@code M3CheckerAdapter} 以编译期类型直连，
 * 这两个 {@code @Component} 会顶掉 {@code PortWiringAutoConfiguration} 里由本类派生的兜底 Bean。
 * 保留本类只为两种情况：① 有人把 {@code app.integration.enabled} 关掉、又没交真实端口；
 * ② 换一批只给 {@code answer(...)} 的一体化实现时，不必改网关。改动 M3 接口时不必再维护这里。
 * <p>
 * M3 的《模块说明》给的是一体化入口 {@code VerifiedAnswerService.answer(question, lang, evidences)}
 * （生成→校验→修正→弃权全包），而网关的端口契约是分段两件事（{@link GeneratorPort}）。
 * 这两种形态不用谁迁就谁，本类在运行期按"实际有哪些方法"自动选路：
 * <ul>
 *   <li><b>甲案</b>：M3 额外提供 {@code generateOnly(...)} → 生成走它，校验仍走 {@code check(...)}，
 *       两段可分别计时，消融实验能归因到"校验"这一环；</li>
 *   <li><b>乙案</b>：M3 只有 {@code answer(...)} → 生成直接用它；如果它的返回值里带 claims，
 *       本类按答案文本记下来供 {@code check()} 复用，避免同一份答案被校验两遍。</li>
 * </ul>
 * 两种都不需要改 M3 的代码，也不需要网关重新编译——类名与方法名按名字识别。
 * <p>
 * 本类<b>不实现</b> {@code GeneratorPort} / {@code CheckerPort}：它只是两个普通方法，
 * 由 {@code PortWiringAutoConfiguration} 在"没有任何真实端口实现"时把方法挂上去。
 * 这样 M3 若选择直接实现端口，两套不会同时存在、不会出现两个 Bean 撞车。
 * <p>
 * 识别的类名：VerifiedAnswerService / AnswerService / GenerateCheckService / M3AnswerService。
 * 只在本项目包内找，避免扫描到无关 bean。
 */
public class M3Bridge {

    private static final Logger log = LoggerFactory.getLogger(M3Bridge.class);

    private static final List<String> TARGET_SIMPLE_NAMES = List.of(
            "VerifiedAnswerService", "AnswerService", "GenerateCheckService", "M3AnswerService");

    private static final String[] GENERATE_ONLY = {"generateOnly", "generateAnswer", "generate"};
    private static final String[] ONE_SHOT = {"answer", "verifiedAnswer", "answerQuestion", "qa"};
    private static final String[] CHECK = {"check", "verifyClaims", "verify"};

    private final ApplicationContext context;

    /** 已识别的 M3 服务，识别一次后缓存 */
    private volatile Object service;

    /** 乙案：从生成结果里带出来的 claims，按答案文本缓存，供随后的 check() 复用 */
    private final Map<String, List<ClaimItem>> embeddedClaims = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<ClaimItem>> eldest) {
            return size() > 32;
        }
    };

    public M3Bridge(ApplicationContext context) {
        this.context = context;
    }

    // ===== 生成（由 PortWiringAutoConfiguration 挂到 GeneratorPort 上）=====

    public GeneratorPort.GeneratedAnswer generate(String q, String lang, List<EvidenceItem> evidence, String system) {
        Object target = service();
        // 甲案优先：能单独生成就单独生成，校验留在下一段，消融实验才有意义
        Method oneShot = M3Reflect.findMethod(target.getClass(), 3, GENERATE_ONLY);
        boolean separateGenerate = oneShot != null;
        Method method = separateGenerate ? oneShot : M3Reflect.findMethod(target.getClass(), 3, ONE_SHOT);
        if (method == null) {
            throw new BizException(ErrorCode.SERVICE_NOT_READY,
                    "已启用 M3 适配，但 " + target.getClass().getSimpleName()
                            + " 既没有 generateOnly(q,lang,evidences) 也没有 answer(q,lang,evidences)");
        }

        Object result;
        try {
            result = invoke(target, method, q, lang, convertEvidenceList(evidence, method));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.GENERATE_FAILED,
                    "M3 生成调用失败：" + e.getClass().getSimpleName() + " " + e.getMessage(), e);
        }
        if (result == null) {
            throw new BizException(ErrorCode.GENERATE_FAILED, "M3 生成返回 null");
        }

        String answer = M3Reflect.readString(result, "answer", "text", "content");
        List<Integer> citations = toCitations(M3Reflect.readList(result, "citations", "refs", "evidenceIds", "usedIds"));
        double confidence = M3Reflect.readDouble(result, 0.0,
                "confidence", "selfConfidence", "score", "supportRatio");
        boolean degraded = M3Reflect.readBoolean(result, false, "degraded", "fallback", "declined");
        boolean explicitAbstain = M3Reflect.readBoolean(result, false,
                "abstained", "abstain", "refused", "rejected", "insufficient");

        // 乙案把校验内嵌在 answer() 里：把 claims 抓出来存着，后面 check() 直接复用，
        // 避免网关再调用一次校验（既省时间，也避免两次校验口径不同导致答案与断言不一致）。
        List<Object> rawClaims = M3Reflect.readList(result, "claims", "claimList", "assertions");
        if (!separateGenerate && !rawClaims.isEmpty() && answer != null) {
            List<ClaimItem> mapped = new ArrayList<>();
            int index = 1;
            for (Object rawClaim : rawClaims) {
                ClaimItem claim = toClaim(rawClaim, answer.length(), index++);
                if (claim != null) {
                    mapped.add(claim);
                }
            }
            remember(answer, mapped);
        }

        // 弃权语义统一：他们可能只返回一句"不足以回答"而不置标志位，
        // 只用标志位判断会把弃权当正常答案返回，指标里的弃权率就统计不到。
        boolean abstained = explicitAbstain || isAbstainText(answer);
        if (abstained && answer != null && isAbstainText(answer)) {
            // 保留他们的文案，但同时把标志位置起来，网关据此走弃权分支
            log.debug("M3 返回弃权文案，已按弃权处理：{}", abbreviate(answer));
        }
        return new GeneratorPort.GeneratedAnswer(answer == null ? "" : answer, citations, confidence, degraded, abstained);
    }

    // ===== 校验（由 PortWiringAutoConfiguration 挂到 CheckerPort 上）=====

    public List<ClaimItem> check(String answer, List<EvidenceItem> evidence) {
        Object target = service();
        Method method = M3Reflect.findMethod(target.getClass(), 2, CHECK);
        if (method == null) {
            // 乙案：校验已在 answer() 内完成，用刚才带出来的那份
            List<ClaimItem> embedded = recall(answer);
            if (embedded != null) {
                return embedded;
            }
            log.debug("M3 未提供独立 check 方法，也没有内嵌 claims，本次返回空断言表");
            return List.of();
        }
        Object result;
        try {
            result = invoke(target, method, answer, convertEvidenceList(evidence, method));
        } catch (Exception e) {
            throw new BizException(ErrorCode.CHECK_FAILED,
                    "M3 校验调用失败：" + e.getClass().getSimpleName() + " " + e.getMessage(), e);
        }
        List<Object> raw = result instanceof Iterable<?>
                ? M3Reflect.asList(result)
                : M3Reflect.readList(result, "claims", "items", "claimList");
        int length = answer == null ? 0 : answer.length();
        List<ClaimItem> claims = new ArrayList<>(raw.size());
        int index = 1;
        for (Object item : raw) {
            ClaimItem claim = toClaim(item, length, index++);
            if (claim != null) {
                claims.add(claim);
            }
        }
        return claims;
    }

    // ===== 内部 =====

    /** 识别 M3 的服务实例：先按文档写明的类名找，找不到再按"有没有 answer 三参方法"兜底 */
    private Object service() {
        Object cached = service;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (service != null) {
                return service;
            }
            Object byName = null;
            Object byShape = null;
            for (String beanName : context.getBeanDefinitionNames()) {
                Class<?> type = typeOf(beanName);
                if (type == null || !type.getName().startsWith("com.lowres")) {
                    continue;
                }
                if (TARGET_SIMPLE_NAMES.contains(type.getSimpleName())) {
                    byName = context.getBean(beanName);
                    break;
                }
                if (byShape == null
                        && (M3Reflect.findMethod(type, 3, ONE_SHOT) != null
                        || M3Reflect.findMethod(type, 3, GENERATE_ONLY) != null)) {
                    byShape = context.getBean(beanName);
                }
            }
            Object resolved = byName != null ? byName : byShape;
            if (resolved == null) {
                throw new BizException(ErrorCode.SERVICE_NOT_READY,
                        "已启用 M3 适配（app.m3.adapter-enabled=true），但容器里没有找到 M3 的生成校验服务。"
                                + "请确认类名在 " + TARGET_SIMPLE_NAMES + " 之内，或提供 answer(q,lang,evidences)");
            }
            log.info("M3 适配已接上：{}", resolved.getClass().getName());
            service = resolved;
            return resolved;
        }
    }

    private Class<?> typeOf(String beanName) {
        try {
            return context.getType(beanName);
        } catch (Exception e) {
            return null;
        }
    }

    /** 调方法，并把异常里的 InvocationTargetException 拆出真正原因 */
    private Object invoke(Object target, Method method, Object... args) throws Exception {
        try {
            return method.invoke(target, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            throw e;
        }
    }

    /** 把证据列表转成方法第三个参数声明的类型；声明是 List<我的 EvidenceItem> 时零转换 */
    private List<Object> convertEvidenceList(List<EvidenceItem> evidence, Method method) throws Exception {
        List<Object> result = new ArrayList<>();
        if (evidence == null) {
            return result;
        }
        Class<?> elementType = elementTypeOf(method, 2);
        for (EvidenceItem item : evidence) {
            result.add(elementType == null ? item : M3Reflect.toTargetEvidence(item, elementType, "evidence"));
        }
        return result;
    }

    /** 取第 index 个参数的泛型实参；推不出来返回 null（调用方原样传） */
    private Class<?> elementTypeOf(Method method, int index) {
        Type[] types = method.getGenericParameterTypes();
        if (index >= types.length) {
            return null;
        }
        if (types[index] instanceof ParameterizedType parameterized) {
            Type[] args = parameterized.getActualTypeArguments();
            if (args.length == 1 && args[0] instanceof Class<?> clazz) {
                return clazz;
            }
        }
        return null;
    }

    private List<Integer> toCitations(List<Object> raw) {
        List<Integer> citations = new ArrayList<>(raw.size());
        for (Object value : raw) {
            if (value instanceof Number n) {
                citations.add(n.intValue());
                continue;
            }
            String text = String.valueOf(value).trim();
            Integer parsed = parseLeadingInt(text);
            if (parsed != null) {
                citations.add(parsed);
            }
        }
        return citations;
    }

    /** "②"、"2"、"seg-2" 都取成 2；取不到返回 null */
    private Integer parseLeadingInt(String text) {
        for (char c : text.toCharArray()) {
            if (c >= '0' && c <= '9') {
                int value = 0;
                for (char d : text.toCharArray()) {
                    if (d >= '0' && d <= '9') {
                        value = value * 10 + (d - '0');
                    } else if (value > 0) {
                        break;
                    }
                }
                return value;
            }
            int circled = "①②③④⑤⑥⑦⑧⑨⑩".indexOf(c);
            if (circled >= 0) {
                return circled + 1;
            }
        }
        return null;
    }

    /**
     * M3 的 claim → 网关的 ClaimItem。
     * 字段名对不上时按语义兜底：bestSegId ≈ segId，start/end 是原答案下标。
     */
    private ClaimItem toClaim(Object raw, int answerLength, int id) {
        if (raw == null) {
            return null;
        }
        String text = M3Reflect.readString(raw, "text", "claim", "sentence", "content");
        String segId = M3Reflect.readString(raw, "bestSegId", "segId", "span.segId", "evidenceId", "matchedSegId");
        int start = M3Reflect.readInt(raw, -1, "start", "span.start", "begin", "offset");
        int end = M3Reflect.readInt(raw, -1, "end", "span.end", "stop");
        String code = M3Reflect.codeOf(M3Reflect.read(raw, "label", "verdict", "verifyLabel", "status"));
        ClaimLabel label = ClaimLabel.from(code);
        double score = M3Reflect.readDouble(raw, 0.5, "score", "confidence", "similarity", "ratio");
        String reason = M3Reflect.readString(raw, "reason", "explain", "detail", "note");

        ClaimSpan span;
        if (segId == null || segId.isBlank() || "null".equals(segId)) {
            span = ClaimSpan.none();
        } else if (start >= 0 && end > start) {
            // 他们的 start/end 是"答案中该断言的区间"，超出答案长度的按答案长度裁剪，
            // 避免前端按数组下标切字符串时抛越界
            int safeEnd = answerLength > 0 ? Math.min(end, answerLength) : end;
            span = safeEnd > start ? new ClaimSpan(segId, start, safeEnd) : ClaimSpan.none();
        } else {
            // 只给了段落号、没给偏移：用断言自身长度铺一段，前端高亮整段也不算错
            span = new ClaimSpan(segId, 0, Math.max(1, text == null ? 1 : text.length()));
        }
        return new ClaimItem(String.valueOf(id), text == null ? "" : text, label, span, score, reason);
    }

    private synchronized void remember(String answer, List<ClaimItem> claims) {
        embeddedClaims.put(answer, claims);
    }

    private synchronized List<ClaimItem> recall(String answer) {
        return answer == null ? null : embeddedClaims.get(answer);
    }

    /** 弃权文案识别：覆盖中英常见说法，避免他们只返回文案不置标志位 */
    private boolean isAbstainText(String answer) {
        if (answer == null || answer.isBlank()) {
            return true;
        }
        String text = answer.trim().toLowerCase(Locale.ROOT);
        if (text.length() > 80) {
            return false;
        }
        String[] markers = {
                "不足以", "无法回答", "无法确定", "没有足够", "暂无相关", "资料不足", "未找到相关",
                "insufficient", "cannot answer", "can't answer", "not enough", "unable to answer", "no relevant"
        };
        for (String marker : markers) {
            if (text.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private String abbreviate(String text) {
        return text.length() <= 40 ? text : text.substring(0, 40) + "…";
    }
}
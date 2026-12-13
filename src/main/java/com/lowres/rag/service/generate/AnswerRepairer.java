package com.lowres.rag.service.generate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.lowres.rag.service.check.Claim;

/**
 * 修正回路：按校验结论删句重建，不重写、不润色，最大限度保留模型原话与引用角标。
 *
 * <p>策略是“外科手术式”的：
 * <ol>
 *   <li>只保留 {@code support} 的断言，{@code contradict} 与 {@code unsupported} 一律删除；</li>
 *   <li>按原 {@code start} 顺序拼接各断言的 {@code raw}（含①②角标），因此修复后引用链不断；</li>
 *   <li>一条都不剩则返回空串，由上层转弃权，而不是硬凑一句。</li>
 * </ol>
 * 之所以不改写句子：低资源语言场景下模型改写极易引入新事实，逐句删除是保守且可审计的做法。</p>
 */
@Component
public class AnswerRepairer {

    private static final Logger log = LoggerFactory.getLogger(AnswerRepairer.class);

    /**
     * @param answer 原始答案
     * @param claims 已带校验结论的断言
     */
    public RepairOutcome repair(String answer, List<Claim> claims) {
        if (claims == null || claims.isEmpty()) {
            return new RepairOutcome("", List.of(), 0);
        }
        List<Claim> sorted = new ArrayList<>(claims);
        sorted.sort(Comparator.comparingInt(Claim::start));

        List<Claim> kept = new ArrayList<>();
        List<Claim> removed = new ArrayList<>();
        for (Claim c : sorted) {
            if (c.supported()) {
                kept.add(c);
            } else {
                removed.add(c);
            }
        }
        if (removed.isEmpty()) {
            return new RepairOutcome(answer == null ? "" : answer, List.of(), 0);
        }

        StringBuilder sb = new StringBuilder();
        for (Claim c : kept) {
            String piece = c.raw() == null ? c.text() : c.raw();
            if (piece == null || piece.isBlank()) {
                continue;
            }
            sb.append(piece.trim());
        }
        String repaired = normalize(sb.toString());
        log.debug("修正回路：保留 {} 条、删除 {} 条，答案 {} → {} 字",
                kept.size(), removed.size(), answer == null ? 0 : answer.length(), repaired.length());
        return new RepairOutcome(repaired, removed, 1);
    }

    /** 收拾删除后留下的重复标点与多余空白。 */
    private static String normalize(String text) {
        String s = text.replaceAll("[ \\t]{2,}", " ").replaceAll("\\n{3,}", "\n\n");
        s = s.replaceAll("([。！？；])[。！？；]+", "$1");
        s = s.replaceAll("^[，、；：。\\s]+", "");
        return s.trim();
    }

    /**
     * 修正结果。
     *
     * @param answer       修复后的答案，可能为空
     * @param removed      被删掉的断言
     * @param rounds       本次消耗的轮数（0 表示无需修复）
     */
    public record RepairOutcome(String answer, List<Claim> removed, int rounds) {

        public RepairOutcome {
            removed = removed == null ? List.of() : List.copyOf(removed);
        }

        public boolean changed() {
            return rounds > 0;
        }

        public boolean empty() {
            return answer == null || answer.isBlank();
        }
    }
}
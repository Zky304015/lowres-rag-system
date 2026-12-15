"""P2 对比式重排打分模块

输入 query 和 candidates 列表，输出 kept/ scores / threshold。
分数 = 归一化余弦相似度 ∈ [-1, 1]；默认阈值 0.45（与 application.yml 对齐）。

验收：
- 分数单调、可解释（越大越相关）
- 同输入两次打分 diff < 0.01
- 空输入 / 异常输入 / 模型不可用时安全降级
- 20 条候选 < 300 ms
"""

from __future__ import annotations

import time
import numpy as np
from typing import Iterable, List, Optional, Dict, Any

from encoder import BilingualEncoder


DEFAULT_THRESHOLD = 0.45
FALLBACK_KEEP_N = 5


def _stable_order_sort(scores: np.ndarray) -> np.ndarray:
    return np.argsort(-scores, kind="mergesort")


def _is_cjk(ch: str) -> bool:
    o = ord(ch)
    return (0x4E00 <= o <= 0x9FFF       # 基本汉字
            or 0x3400 <= o <= 0x4DBF   # 扩展 A
            or 0x3040 <= o <= 0x30FF   # 日文假名
            or 0xAC00 <= o <= 0xD7AF)  # 韩文


class ContrastiveScorer:
    def __init__(
        self,
        encoder: Optional[BilingualEncoder] = None,
        model_name: str = "distiluse-base-multilingual-cased-v2",
        threshold: float = DEFAULT_THRESHOLD,
        keep_n: int = FALLBACK_KEEP_N,
        dual_threshold: Optional[tuple] = None,
    ):
        self.model_name = model_name
        self.threshold = threshold
        self.keep_n = keep_n
        self.dual_threshold = dual_threshold

        self._encoder: Optional[BilingualEncoder] = encoder
        self._fallback = False

    # ---------- lazy encoder ----------
    @property
    def encoder(self) -> Optional[BilingualEncoder]:
        if self._encoder is None and not self._fallback:
            try:
                self._encoder = BilingualEncoder(self.model_name)
            except Exception as e:
                print(f"[scorer] encoder init failed -> fallback to lexical baseline: {e}", flush=True)
                self._fallback = True
        return self._encoder

    # ---------- core ----------
    def score(self, query: str, candidates: List[str]) -> np.ndarray:
        if not candidates:
            return np.zeros(0, dtype=np.float32)
        query = "" if query is None else str(query)
        cands = [str(c) if c is not None else "" for c in candidates]
        if self._fallback or self.encoder is None:
            return self._lexical_score(query, cands)
        try:
            sims = self.encoder.similarity([query], cands)
            return sims[0].astype(np.float32)
        except Exception as e:
            print(f"[scorer] encode failed -> lexical fallback: {e}", flush=True)
            self._fallback = True
            return self._lexical_score(query, cands)

    def rerank(
        self,
        query: str,
        candidates: List[Any],
        text_getter=lambda x: x if isinstance(x, str) else getattr(x, "text", str(x)),
        threshold: Optional[Any] = None,
        keep_n: Optional[int] = None,
        fill: bool = True,
    ) -> Dict[str, Any]:
        """返回 {kept: List[原对象], scores: List[float], threshold, degraded, all_scores, all_order}

        保留策略：
        - 传入 (t_low, t_high) 或构造时给了 dual_threshold：>=t_high 全留；t_low<=s<t_high 最多 2 条；
          <t_low 丢弃；最终条数限制在 [1, keep_n]
        - 单阈值：>= threshold 全留；不足则按分数顺序补齐 keep_n 条
        - fill=False：不强制保留 top1、也不补足 keep_n，只返回真正过阈值的候选
          （阈值校准必须用这个模式，否则每条 query 恒返回 keep_n 条，阈值完全不起作用）
        """
        if candidates is None:
            candidates = []
        cands = list(candidates)
        if threshold is None:
            threshold = self.dual_threshold if self.dual_threshold is not None else self.threshold
        keep_n = keep_n if keep_n is not None else self.keep_n

        if len(cands) == 0:
            return {"kept": [], "scores": [], "threshold": threshold, "degraded": False,
                    "all_scores": [], "all_order": []}

        texts = [text_getter(c) for c in cands]
        scores = self.score(query, texts)
        order = _stable_order_sort(scores)

        is_dual = isinstance(threshold, (tuple, list)) and len(threshold) == 2
        if is_dual:
            # (t_low, t_high) 顺序写反只会让"中间档"永不命中，这里统一纠正
            t_low, t_high = sorted(float(x) for x in threshold)
            kept_idx = []
            mid_idx = []
            for i in order:
                s = float(scores[i])
                if s >= t_high:
                    kept_idx.append(int(i))
                elif s >= t_low:
                    mid_idx.append(int(i))
                else:
                    break
            kept_idx.extend(mid_idx[:2])
            if len(kept_idx) == 0 and fill:
                kept_idx = [int(order[0])]
            if len(kept_idx) > keep_n:
                kept_idx = kept_idx[:keep_n]
        else:
            thr = float(threshold[0] if isinstance(threshold, (tuple, list)) else threshold)
            kept_idx = [int(i) for i in order if float(scores[i]) >= thr]
            if fill and len(kept_idx) == 0:
                kept_idx = [int(order[0])]
            if fill and len(kept_idx) < min(keep_n, len(cands)):
                # 只补真正有正向相似度的候选：0 分噪声补进证据等于让"过滤低质量结果"失效
                for i in order:
                    if float(scores[i]) <= 0.0:
                        continue
                    if int(i) not in kept_idx:
                        kept_idx.append(int(i))
                    if len(kept_idx) >= keep_n:
                        break

        kept = [cands[i] for i in kept_idx]
        kept_scores = [float(scores[i]) for i in kept_idx]
        # 重排后按分数降序重排 kept
        pair = sorted(zip(kept, kept_scores), key=lambda x: -x[1])
        kept, kept_scores = [p[0] for p in pair], [p[1] for p in pair]

        return {
            "kept": kept,
            "scores": kept_scores,
            "threshold": threshold,
            "degraded": self._fallback,
            "all_scores": [float(s) for s in scores],
            "all_order": [int(i) for i in order],
        }

    # ---------- fallback ----------
    @staticmethod
    def _tokenize(text: str) -> List[str]:
        """拉丁按词、CJK 按"字 + 相邻二元组"切分，与 Java 侧 BilingualEncoder.tokenize 一致。

        只按空白切时中文整句会变成一个 token，query 与候选永远不相等，所有中文候选恒得 0 分
        （旧实现的实际后果）。
        """
        tokens: List[str] = []
        latin: List[str] = []
        cjk: List[str] = []

        def flush_latin():
            if latin:
                tokens.append("".join(latin))
                latin.clear()

        def flush_cjk():
            if len(cjk) == 1:
                tokens.append(cjk[0])
            elif len(cjk) > 1:
                for i in range(len(cjk) - 1):
                    tokens.append(cjk[i] + cjk[i + 1])
            cjk.clear()

        for ch in text:
            if _is_cjk(ch):
                flush_latin()
                cjk.append(ch)
            elif ch.isalnum():
                flush_cjk()
                latin.append(ch.lower())
            else:
                flush_latin()
                flush_cjk()
        flush_latin()
        flush_cjk()
        return tokens

    @classmethod
    def _lexical_score(cls, query: str, cands: List[str]) -> np.ndarray:
        q = set(cls._tokenize(query))
        out = np.zeros(len(cands), dtype=np.float32)
        if not q:
            return out
        for i, c in enumerate(cands):
            cs = set(cls._tokenize(c))
            if not cs:
                continue
            out[i] = float(len(q & cs)) / float(len(q | cs))
        return out

    # ---------- acceptance ----------
    def reproducibility_check(self, query: str, candidates: List[str]) -> float:
        s1 = self.score(query, candidates)
        s2 = self.score(query, candidates)
        return float(np.max(np.abs(s1 - s2)))

    def perf_check(self, query: str, candidates: List[str], warmup: int = 2, repeat: int = 5) -> float:
        for _ in range(warmup):
            self.score(query, candidates)
        t0 = time.perf_counter()
        for _ in range(repeat):
            self.score(query, candidates)
        return (time.perf_counter() - t0) / repeat * 1000.0  # ms


def main() -> None:
    q = "信息检索系统"
    cands = [
        "信息检索是计算机科学中一个重要领域",
        "information retrieval helps finding relevant documents",
        "今天吃什么好呢",
        "retrieval augmented generation improves factual accuracy",
        "低资源语言的检索增强面临跨语言对齐困难",
        "contrastive learning narrows the gap between query and passage",
        "天气真好啊",
        "检索模块负责召回候选段落",
        "向量相似度计算通常使用余弦距离",
        "LaBSE 和 bge-m3 都是多语向量模型",
        "重排阶段对候选重新打分并保留关键证据",
        "阈值决定了保留策略",
        "InfoNCE 损失用于对比式训练",
        "负样本的质量决定了对比学习上限",
        "same_doc_diff_seg 是一种 hard negative",
        "cross_lang_near 来自跨语言近邻",
        "random 负样本固定 seed",
        "防止数据泄漏需要隔离 train/val/test",
        "NDCG@5 衡量排序质量",
        "dual threshold 先高阈值后低阈值",
    ]

    scorer = ContrastiveScorer(threshold=0.45, keep_n=5)

    # 1) reproducibility
    diff = scorer.reproducibility_check(q, cands)
    print(f"REPRODUCIBILITY diff_max = {diff:.6f}  (<0.01: {'PASS' if diff < 0.01 else 'FAIL'})")

    # 2) perf 20 candidates
    ms = scorer.perf_check(q, cands)
    print(f"PERF 20-cand avg = {ms:.2f} ms  (<300ms: {'PASS' if ms < 300 else 'FAIL'})")

    # 3) rerank with single threshold
    out = scorer.rerank(q, cands)
    print(f"\nRERANK threshold={out['threshold']} degraded={out['degraded']}")
    print(f"  kept={len(out['kept'])}, scores={[round(s,3) for s in out['scores']]}")
    for t, s in zip(out["kept"], out["scores"]):
        print(f"    [{s:.3f}] {t}")

    # 4) dual threshold demo（顺序是 (t_low, t_high)）
    out2 = scorer.rerank(q, cands, threshold=(0.4, 0.6))
    print(f"\nDUAL-THRESHOLD (0.4,0.6) kept={len(out2['kept'])}")
    for t, s in zip(out2["kept"], out2["scores"]):
        print(f"    [{s:.3f}] {t}")

    # 5) empty
    print(f"\nEMPTY INPUT: {scorer.rerank(q, [])}")


if __name__ == "__main__":
    main()

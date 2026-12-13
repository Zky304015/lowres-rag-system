"""P2 消融实验：无重排 / 单语重排 / 双语对比重排

三组使用同一 eval 集（Mock 或 --eval 传入），计算 NDCG@5。

无重排（no_rerank）：保持 retrieve 返回的候选原始顺序（Mock eval 中假设原始按 BM25
排序，取 top-5）。
单语重排（mono_rerank）：只在候选和 query 同语种时才按分数排；跨语种直接忽略。
双语对比重排（bilingual_contrastive）：完整 ContrastiveScorer。

用法：python p2_tools/ablation.py [--eval PATH]
"""

from __future__ import annotations

import argparse
import json
import os
import random
import math
from pathlib import Path
from typing import Any, Dict, List

import numpy as np

os.environ.setdefault("HF_ENDPOINT", "https://hf-mirror.com")
os.environ.setdefault("HF_HUB_DISABLE_SYMLINKS_WARNING", "1")

from scorer import ContrastiveScorer


def _build_mock_eval(n_queries: int = 80, seed: int = 20261130) -> List[Dict[str, Any]]:
    from hardneg import MOCK_CORPUS, MOCK_POS_PAIRS
    rng = random.Random(seed)
    eval_set = []
    zh_qs = ["中国历史朝代顺序", "检索增强生成核心思想", "InfoNCE 损失作用", "跨语言检索困难"]
    bo_qs = ["བོད་ཡིག་ནི་བོད་རིགས་ཀྱི་སྐད་ཡིག་ཡིན།",
            "བརྗོད་གཞི་བསྐྱར་སྤྱོད་བསྟེགས་བཅོས་ནི་རྒྱ་གཞུང་རིག་གནས་ཀྱི་མཉམ་འདེན་ཡིན།"]
    for _ in range(n_queries):
        lang = rng.choice(["zh", "bo"])
        q = rng.choice(zh_qs if lang == "zh" else bo_qs)
        gold = [c for c in MOCK_CORPUS if c["lang"] == lang]
        golds = rng.sample(gold, min(rng.randint(1, 2), len(gold)))
        gold_ids = {g["seg_id"] for g in golds}
        noises = [c for c in MOCK_CORPUS if c["seg_id"] not in gold_ids]
        picks = rng.sample(noises, min(rng.randint(3, 7), len(noises)))
        cands = [{"id": g["seg_id"], "text": g["text"], "lang": g["lang"], "is_gold": 1} for g in golds] \
              + [{"id": c["seg_id"], "text": c["text"], "lang": c["lang"], "is_gold": 0} for c in picks]
        rng.shuffle(cands)
        eval_set.append({"q": q, "lang": lang, "gold_ids": list(gold_ids), "candidates": cands})
    return eval_set


def ndcg_at_k(gold_ids, ranked_ids, k=5):
    ranked = ranked_ids[:k]
    dcg = 0.0
    for i, id_ in enumerate(ranked):
        if id_ in gold_ids:
            dcg += 1.0 / math.log2(i + 2)
    idcg = 0.0
    for i in range(min(len(gold_ids), k)):
        idcg += 1.0 / math.log2(i + 2)
    return dcg / idcg if idcg > 0 else 0.0


def run_ablation(eval_set: List[Dict[str, Any]]):
    scorer = ContrastiveScorer(threshold=0.0, keep_n=5)

    no_rerank = []
    mono_rerank = []
    bi_rerank = []

    for e in eval_set:
        q = e["q"]
        q_lang = e.get("lang")
        gold_ids = set(e["gold_ids"])
        cands = e["candidates"]
        cand_ids = [c["id"] for c in cands]
        cand_texts = [c["text"] for c in cands]
        cand_langs = [c.get("lang", "") for c in cands]

        # 1) no rerank：直接取前 5（模拟 retrieve top-k 顺序）
        no_rerank.append(ndcg_at_k(gold_ids, cand_ids[:5], 5))

        # 2) mono rerank：只重排同语种，其他按原序
        mono_scores = scorer.score(q, cand_texts)
        mono_order = sorted(range(len(cands)), key=lambda i: -mono_scores[i])
        mono_filtered = [i for i in mono_order if cand_langs[i] == q_lang]
        mono_kept_ids = [cand_ids[i] for i in mono_filtered[:5]]
        if len(mono_kept_ids) < 5:
            for id_ in cand_ids:
                if id_ not in mono_kept_ids:
                    mono_kept_ids.append(id_)
                if len(mono_kept_ids) >= 5:
                    break
        mono_rerank.append(ndcg_at_k(gold_ids, mono_kept_ids, 5))

        # 3) bilingual contrastive：完整 rerank
        out = scorer.rerank(q, cand_texts, threshold=0.0, keep_n=5)
        order = out["all_order"][:5]
        bi_kept_ids = [cand_ids[i] for i in order]
        bi_rerank.append(ndcg_at_k(gold_ids, bi_kept_ids, 5))

    def avg(xs): return float(np.mean(xs)) if xs else 0.0
    return {
        "无重排 (no_rerank)": avg(no_rerank),
        "单语重排 (mono_rerank)": avg(mono_rerank),
        "双语对比重排 (bilingual_contrastive)": avg(bi_rerank),
    }


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--eval", type=str, default=None)
    ap.add_argument("--out", type=str, default="reports/ablation_result.json")
    args = ap.parse_args()

    if args.eval:
        eval_set = json.loads(Path(args.eval).read_text(encoding="utf-8"))
    else:
        print("[ablation] 使用内置 MOCK eval 集（80 queries）")
        eval_set = _build_mock_eval()

    results = run_ablation(eval_set)
    print("\n=== 消融结果 (NDCG@5) ===")
    best = max(results.values())
    for name, v in results.items():
        delta = (v - best) / best * 100.0 if best > 0 else 0
        flag = "🟢" if name == "双语对比重排 (bilingual_contrastive)" else ("🔵" if name == "单语重排 (mono_rerank)" else "⚪")
        print(f"  {flag} {name:<32s}  NDCG@5 = {v:.4f}  (相对最佳 {delta:+.1f}%)")

    # 写入报告
    out_dir = Path(args.out).parent
    out_dir.mkdir(parents=True, exist_ok=True)
    report = {
        "n_queries": len(eval_set),
        "results": results,
        "delta_no_rerank_to_bilingual_pct": (
            (results["双语对比重排 (bilingual_contrastive)"] - results["无重排 (no_rerank)"]) /
            max(results["无重排 (no_rerank)"], 1e-9) * 100.0
        ),
        "mock": args.eval is None,
        "note": "Mock eval 集，真实实验需 P1 提供双语验证集后重跑。",
    }
    Path(args.out).write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n[ablation] 报告写入 {args.out}")


if __name__ == "__main__":
    main()

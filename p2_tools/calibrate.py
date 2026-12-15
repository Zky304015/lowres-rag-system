"""P2 阈值校准

策略（来自需求分析）：
- 高于高阈值（t_high）全部保留
- 低/高阈值之间（t_low <= s < t_high）最多保留 2 条
- 低于低阈值丢弃
- 最终保留 1～5 条

默认阈值选择：
- 准确率下降不超过 1 个百分点时，选择最小保留条数对应阈值

输出：
- data/processed/threshold_table.csv：各阈值点的准确率 / 保留率 / 保留条数
- data/processed/threshold_curve.png：保留率—准确率曲线
- data/processed/calibrate_report.json：最佳阈值 + 解释

真实验证集需 P1 提供。脚本内置 Mock eval 集仅用于演示。
"""

from __future__ import annotations

import argparse
import csv
import json
import os
import random
from collections import defaultdict
from pathlib import Path
from typing import Any, Dict, List, Tuple

import numpy as np

os.environ.setdefault("HF_ENDPOINT", "https://hf-mirror.com")
os.environ.setdefault("HF_HUB_DISABLE_SYMLINKS_WARNING", "1")

from scorer import ContrastiveScorer


THRESHOLD_POINTS = [0.30, 0.40, 0.50, 0.60, 0.70, 0.80, 0.90]
DEFAULT_DUAL = (0.45, 0.60)


def _build_mock_eval(n_queries: int = 60, seed: int = 20261130) -> List[Dict[str, Any]]:
    """每条 query: {q, gold_ids, candidates: [{id, text, is_gold}]}

    gold：query 相关的正样本段落；其余为噪声。
    我们用 hardneg 的 Mock_CORPUS 扩展；query 文本来自正样本标题/首句合成。
    """
    from hardneg import MOCK_CORPUS, MOCK_POS_PAIRS
    rng = random.Random(seed)
    corpus = MOCK_CORPUS

    # 合成 query 模板
    zh_queries = [
        "中国历史朝代的顺序是什么",
        "检索增强生成 RAG 的核心思想",
        "对比学习中 InfoNCE 的作用",
        "跨语言检索如何处理低资源语言",
        "牛顿万有引力公式是什么",
        "相对论的核心概念包括什么",
    ]
    bo_queries = [
        "བོད་ཡིག་ནི་བོད་རིགས་ཀྱི་སྐད་ཡིག་ཡིན།",
        "བརྗོད་གཞི་བསྐྱར་སྤྱོད་བསྟེགས་བཅོས་ནི་རྒྱ་གཞུང་རིག་གནས་ཀྱི་མཉམ་འདེན་ཡིན།",
    ]

    eval_set = []
    for _ in range(n_queries):
        lang = rng.choice(["zh", "bo"])
        q = rng.choice(zh_queries if lang == "zh" else bo_queries)
        # 选 1-2 条 gold pos
        gold_cands = [c for c in corpus if c["lang"] == lang]
        if not gold_cands:
            gold_cands = corpus
        n_gold = rng.randint(1, min(3, len(gold_cands)))
        golds = rng.sample(gold_cands, n_gold)

        # 选噪声（其他 doc 的段）
        noises = [c for c in corpus if c["seg_id"] not in {g["seg_id"] for g in golds}]
        n_noise = rng.randint(3, 8)
        noise_pick = rng.sample(noises, min(n_noise, len(noises)))

        cands = []
        for g in golds:
            cands.append({"id": g["seg_id"], "text": g["text"], "is_gold": 1})
        for nn in noise_pick:
            cands.append({"id": nn["seg_id"], "text": nn["text"], "is_gold": 0})
        rng.shuffle(cands)

        eval_set.append({"q": q, "gold_ids": [g["seg_id"] for g in golds], "candidates": cands})
    return eval_set


def _evaluate_single(scorer: ContrastiveScorer, query: str, cands: List[Dict[str, Any]], thr: Any, keep_n: int = 5) -> Dict[str, float]:
    gold_ids = {c["id"] for c in cands if c["is_gold"] == 1}
    out = scorer.rerank(
        query,
        cands,
        text_getter=lambda x: x["text"],
        threshold=thr,
        keep_n=keep_n,
        # 校准时必须关掉"补齐 keep_n"，否则每条 query 恒返回 keep_n 条，
        # 不同阈值的 precision/recall/保留率完全一样，整张校准表都没有意义
        fill=False,
    )
    kept_ids = [c["id"] for c in out["kept"]]
    total_gold = len(gold_ids)
    kept_gold = len([i for i in kept_ids if i in gold_ids])
    total_kept = len(kept_ids)

    precision = kept_gold / total_kept if total_kept > 0 else 0.0
    recall = kept_gold / total_gold if total_gold > 0 else 0.0
    return {
        "kept_n": total_kept,
        "kept_gold": kept_gold,
        "precision": precision,
        "recall": recall,
        "total_gold": total_gold,
        "total_cand": len(cands),
    }


def _aggregate(rows: List[Dict[str, float]]) -> Dict[str, float]:
    if not rows:
        return {"n": 0}
    n = len(rows)
    avg_prec = float(np.mean([r["precision"] for r in rows]))
    avg_recall = float(np.mean([r["recall"] for r in rows]))
    avg_kept = float(np.mean([r["kept_n"] for r in rows]))
    avg_retention = float(np.mean([r["kept_n"] / max(r["total_cand"], 1) for r in rows]))
    return {"n": n, "precision": avg_prec, "recall": avg_recall, "avg_kept": avg_kept, "retention": avg_retention}


def calibrate(
    scorer: ContrastiveScorer,
    eval_set: List[Dict[str, Any]],
    thresholds: List[float] = THRESHOLD_POINTS,
    dual_pairs: List[Tuple[float, float]] = None,
    keep_n: int = 5,
) -> Dict[str, Any]:
    rows_single = []
    for thr in thresholds:
        sub = [_evaluate_single(scorer, e["q"], e["candidates"], thr, keep_n) for e in eval_set]
        agg = _aggregate(sub)
        agg["threshold"] = thr
        agg["mode"] = "single"
        rows_single.append(agg)

    rows_dual = []
    if dual_pairs is None:
        dual_pairs = [(0.35, 0.6), (0.40, 0.6), (0.45, 0.6), (0.50, 0.7), (0.55, 0.7)]
    for t_lo, t_hi in dual_pairs:
        sub = [_evaluate_single(scorer, e["q"], e["candidates"], (t_lo, t_hi), keep_n) for e in eval_set]
        agg = _aggregate(sub)
        agg["threshold"] = f"({t_lo},{t_hi})"
        agg["mode"] = "dual"
        agg["t_low"] = t_lo
        agg["t_high"] = t_hi
        rows_dual.append(agg)

    # 选默认阈值：准确率下降 <= 1% 时，保留条数最小的
    baseline = rows_single[0]  # 最低阈值点（0.30）的准确率做基准
    best_single = None
    best_single_kept = float("inf")
    for r in rows_single:
        drop = baseline["precision"] - r["precision"]
        if drop <= 0.01 and r["avg_kept"] < best_single_kept:
            best_single = r
            best_single_kept = r["avg_kept"]

    best_dual = None
    best_dual_kept = float("inf")
    for r in rows_dual:
        drop = baseline["precision"] - r["precision"]
        if drop <= 0.01 and r["avg_kept"] < best_dual_kept:
            best_dual = r
            best_dual_kept = r["avg_kept"]

    return {
        "rows_single": rows_single,
        "rows_dual": rows_dual,
        "baseline_precision": baseline["precision"],
        "best_single": best_single,
        "best_dual": best_dual,
    }


def _save_csv(rows: List[Dict[str, Any]], path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    keys = ["mode", "threshold", "precision", "recall", "avg_kept", "retention", "n"]
    with path.open("w", encoding="utf-8", newline="") as f:
        w = csv.writer(f)
        w.writerow(keys)
        for r in rows:
            w.writerow([r.get(k, "") for k in keys])


def _save_curve(rows: List[Dict[str, Any]], path: Path) -> None:
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    xs = [r["retention"] for r in rows]
    ys = [r["precision"] for r in rows]
    labels = [r["threshold"] for r in rows]

    plt.figure(figsize=(7, 4))
    plt.plot(xs, ys, "o-")
    for x, y, lbl in zip(xs, ys, labels):
        plt.annotate(lbl, (x, y), textcoords="offset points", xytext=(4, 4), fontsize=9)
    plt.xlabel("Retention Ratio")
    plt.ylabel("Precision (of kept)")
    plt.title("Retention-Precision Curve")
    plt.grid(True, alpha=0.3)
    plt.tight_layout()
    plt.savefig(path, dpi=150)
    plt.close()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--eval", type=str, default=None, help="真实 eval JSON，缺省用 mock")
    ap.add_argument("--model", type=str, default="distiluse-base-multilingual-cased-v2")
    ap.add_argument("--out-dir", type=str, default="data/processed")
    ap.add_argument("--keep-n", type=int, default=5)
    args = ap.parse_args()

    if args.eval:
        print(f"[calibrate] 加载真实 eval 集 {args.eval}")
        eval_set = json.loads(Path(args.eval).read_text(encoding="utf-8"))
    else:
        print("[calibrate] 用内置 MOCK eval 集（60 queries）")
        eval_set = _build_mock_eval(60)

    scorer = ContrastiveScorer(model_name=args.model, threshold=0.45, keep_n=args.keep_n)
    report = calibrate(scorer, eval_set, keep_n=args.keep_n)

    out_dir = Path(args.out_dir)
    _save_csv(report["rows_single"], out_dir / "threshold_table_single.csv")
    _save_csv(report["rows_dual"], out_dir / "threshold_table_dual.csv")
    _save_curve(report["rows_single"], out_dir / "threshold_curve_single.png")
    _save_curve(report["rows_dual"], out_dir / "threshold_curve_dual.png")

    print("\n=== SINGLE THRESHOLD ===")
    for r in report["rows_single"]:
        print(f"  thr={r['threshold']:.2f}  precision={r['precision']:.3f}  recall={r['recall']:.3f}  avg_kept={r['avg_kept']:.2f}  retention={r['retention']:.3f}")

    print(f"\n=== DUAL THRESHOLD ===")
    for r in report["rows_dual"]:
        print(f"  thr={r['threshold']}  precision={r['precision']:.3f}  recall={r['recall']:.3f}  avg_kept={r['avg_kept']:.2f}")

    def fmt(best, label):
        if best is None:
            print(f"\n{label}: 未找到满足 '准确率下降<=1%' 的阈值")
        else:
            print(f"\n{label}: threshold={best['threshold']}  precision={best['precision']:.3f}  avg_kept={best['avg_kept']:.2f}")

    fmt(report["best_single"], "默认单阈值选择")
    fmt(report["best_dual"], "默认双阈值选择")

    json_report = {
        "model": args.model,
        "n_eval": len(eval_set),
        "baseline_precision": report["baseline_precision"],
        "best_single": report["best_single"],
        "best_dual": report["best_dual"],
        "rows_single": report["rows_single"],
        "rows_dual": report["rows_dual"],
        "mock": args.eval is None,
    }
    (out_dir / "calibrate_report.json").write_text(json.dumps(json_report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n[calibrate] 报告写入 {out_dir / 'calibrate_report.json'}")
    print(f"  threshold_table_single.csv  / threshold_table_dual.csv")
    print(f"  threshold_curve_single.png  / threshold_curve_dual.png")


if __name__ == "__main__":
    main()

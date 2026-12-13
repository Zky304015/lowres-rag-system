#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
metrics.py —— 七项指标的独立复算脚本（交叉校验用）。

为什么要有它：
    指标口径是老师最容易挑的地方。用 Java 算一遍、Python 再算一遍，
    两次结果一致，比一套实现自己宣称"我算对了"有力得多。
    本脚本只依赖 Python 标准库，不需要 pandas / numpy，任何机器直接能跑。

口径（必须与 MetricsCalculator.java 完全一致）：
    EM            完全匹配，只统计可答题；弃权计 0
    F1            字符级，多集重叠；只统计可答题；弃权计 0
    幻觉率          (矛盾断言 + 无据断言) / 全部断言；只统计已作答且有断言的题
    Recall@5       金标准段落在前 5 条证据中的比例；只统计可答题且有金标准段
    nDCG@5         二值相关性，按证据顺序折损；分母用理想排序
    误拒率         可答题中被判弃权的比例
    P95 延迟        全部题次的 95 分位，含异常题

用法：
    python scripts/metrics.py                        # 自动挑最新一次结果
    python scripts/metrics.py --csv reports/results_run-xxx.csv --metrics reports/metrics_run-xxx.json
    python scripts/metrics.py --list                 # 列出 reports/ 下所有结果文件
"""

import argparse
import csv
import glob
import json
import math
import os
import sys
import unicodedata

REPORTS_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "reports")
K = 5
METRICS = ["em", "f1", "hallucinationRate", "recallAt5", "ndcgAt5", "falseRejectRate", "p95LatencyMs"]
PREVIEW = {
    "em": "EM",
    "f1": "F1",
    "hallucinationRate": "幻觉率",
    "recallAt5": "Recall@5",
    "ndcgAt5": "nDCG@5",
    "falseRejectRate": "误拒率",
    "p95LatencyMs": "P95(ms)",
}


def _keep(ch):
    """
    与 Java 的 Character.isLetterOrDigit 严格对齐：字母类（L*）或十进制数字（Nd）。
    不能用 str.isalnum() —— 它把 ①②③ 这类编号也算作字母数字，
    而答案里的 ①②③ 是引用角标，必须去掉，否则 F1 会被系统性拉低。
    """
    category = unicodedata.category(ch)
    return category.startswith("L") or category == "Nd"


def normalize(text):
    """只保留字母、数字并转小写，与 Java 侧 normalize 一致。"""
    if text is None:
        return ""
    return "".join(ch.lower() for ch in text if _keep(ch))


def char_f1(answer, gold):
    """字符级多集重叠 F1。"""
    a = normalize(answer)
    g = normalize(gold)
    if not a or not g:
        return 0.0
    pool = {}
    for ch in g:
        pool[ch] = pool.get(ch, 0) + 1
    overlap = 0
    for ch in a:
        left = pool.get(ch, 0)
        if left > 0:
            overlap += 1
            pool[ch] = left - 1
    if overlap == 0:
        return 0.0
    precision = overlap / len(a)
    recall = overlap / len(g)
    return 2 * precision * recall / (precision + recall)


def recall_at_k(evidence, gold, k=K):
    if not gold:
        return 0.0
    top = set(evidence[:k])
    hit = sum(1 for seg in gold if seg in top)
    return hit / len(gold)


def ndcg_at_k(evidence, gold, k=K):
    if not gold:
        return 0.0
    gold_set = set(gold)
    dcg = 0.0
    for i, seg in enumerate(evidence[:k]):
        if seg in gold_set:
            dcg += 1.0 / (math.log(i + 2) / math.log(2))
    idcg = 0.0
    for i in range(min(k, len(gold))):
        idcg += 1.0 / (math.log(i + 2) / math.log(2))
    return 0.0 if idcg == 0 else min(1.0, dcg / idcg)


def p95(values):
    if not values:
        return 0.0
    ordered = sorted(values)
    index = math.ceil(0.95 * len(ordered)) - 1
    index = max(0, min(len(ordered) - 1, index))
    return float(ordered[index])


def split_ids(raw):
    if not raw:
        return []
    return [seg for seg in raw.split("|") if seg]


def to_bool(raw):
    return str(raw).strip().lower() in ("true", "1", "yes")


def load_rows(path):
    """读取 results_*.csv，返回按 system 分组的记录列表。"""
    grouped = {}
    with open(path, "r", encoding="utf-8", newline="") as handle:
        for row in csv.DictReader(handle):
            grouped.setdefault(row["system"], []).append(row)
    return grouped


def compute(rows):
    """对单个系统的记录算七项指标。"""
    answerable = [r for r in rows if to_bool(r["answerable"])]
    answered = [r for r in rows if not to_bool(r["abstained"])]

    def avg(seq, fn):
        return sum(fn(x) for x in seq) / len(seq) if seq else 0.0

    em = avg(answerable, lambda r: 0.0 if to_bool(r["abstained"])
             else (1.0 if normalize(r["answer"]) == normalize(r["goldAnswer"]) else 0.0))
    f1 = avg(answerable, lambda r: 0.0 if to_bool(r["abstained"])
             else char_f1(r["answer"], r["goldAnswer"]))

    halluc = [r for r in answered if int(r["claimsTotal"] or 0) > 0]
    halluc_rate = avg(halluc, lambda r: (
        int(r["claimsContradict"] or 0) + int(r["claimsUnsupported"] or 0)) / int(r["claimsTotal"]))

    recall_pool = [r for r in answerable if split_ids(r["goldSegIds"])]
    recall = avg(recall_pool, lambda r: recall_at_k(split_ids(r["evidenceSegIds"]), split_ids(r["goldSegIds"])))
    ndcg = avg(recall_pool, lambda r: ndcg_at_k(split_ids(r["evidenceSegIds"]), split_ids(r["goldSegIds"])))

    false_reject = (sum(1 for r in answerable if to_bool(r["abstained"])) / len(answerable)
                    if answerable else 0.0)

    p95_value = p95([float(r["latencyMs"]) for r in rows])

    return {
        "em": round(em, 4),
        "f1": round(f1, 4),
        "hallucinationRate": round(halluc_rate, 4),
        "recallAt5": round(recall, 4),
        "ndcgAt5": round(ndcg, 4),
        "falseRejectRate": round(false_reject, 4),
        "p95LatencyMs": round(p95_value, 1),
        "samples": len(rows),
    }


def compare(mine, reference, tol):
    """与 Java 侧的 metrics_*.json 逐项比对，返回差异列表。"""
    diffs = []
    for system, values in mine.items():
        expected = reference.get(system)
        if expected is None:
            diffs.append((system, "-", "Java 侧没有该系统", ""))
            continue
        for metric in METRICS:
            got = values[metric]
            want = float(expected[metric])
            if abs(got - want) > tol:
                diffs.append((system, metric, got, want))
    return diffs


def latest(pattern):
    files = sorted(glob.glob(os.path.join(REPORTS_DIR, pattern)), key=os.path.getmtime)
    return files[-1] if files else None


def print_table(results):
    header = f"{'系统':<14}" + "".join(f"{PREVIEW[m]:>12}" for m in METRICS) + f"{'题次':>8}"
    print(header)
    print("-" * len(header))
    for system, values in results.items():
        line = f"{system:<14}"
        for metric in METRICS:
            if metric == "p95LatencyMs":
                line += f"{values[metric]:>12.0f}"
            else:
                line += f"{values[metric] * 100:>11.1f}%"
        line += f"{values['samples']:>8}"
        print(line)


def main(argv=None):
    parser = argparse.ArgumentParser(description="七项指标独立复算，与 Java 结果交叉校验")
    parser.add_argument("--csv", help="results_*.csv 路径，默认取 reports/ 下最新一份")
    parser.add_argument("--metrics", help="metrics_*.json 路径，默认按 runId 自动匹配")
    parser.add_argument("--tol", type=float, default=0.001, help="允许误差，默认 0.001")
    parser.add_argument("--list", action="store_true", help="列出 reports/ 下的结果文件")
    args = parser.parse_args(argv)

    if args.list:
        for path in sorted(glob.glob(os.path.join(REPORTS_DIR, "results_*.csv"))):
            print(os.path.basename(path))
        return 0

    csv_path = args.csv or latest("results_*.csv")
    if not csv_path or not os.path.exists(csv_path):
        print(f"找不到结果文件，请先跑一次评测。查找目录：{REPORTS_DIR}", file=sys.stderr)
        return 2

    run_id = os.path.basename(csv_path)[len("results_"):-len(".csv")]
    reference_path = args.metrics or os.path.join(REPORTS_DIR, f"metrics_{run_id}.json")

    print(f"结果文件：{os.path.basename(csv_path)}")
    grouped = load_rows(csv_path)
    results = {system: compute(rows) for system, rows in grouped.items()}
    print()
    print_table(results)

    if not os.path.exists(reference_path):
        print()
        print(f"（未找到 {os.path.basename(reference_path)}，跳过交叉校验）")
        return 0

    with open(reference_path, "r", encoding="utf-8") as handle:
        reference = json.load(handle).get("metrics", {})
    diffs = compare(results, reference, args.tol)

    print()
    if not diffs:
        print(f"交叉校验通过：与 Java 侧 metrics_{run_id}.json 在 ±{args.tol} 内完全一致。")
        return 0

    print(f"交叉校验发现 {len(diffs)} 处差异：")
    print(f"{'系统':<14}{'指标':<20}{'Python':>12}{'Java':>12}")
    for system, metric, got, want in diffs:
        print(f"{system:<14}{metric:<20}{str(got):>12}{str(want):>12}")
    return 1


if __name__ == "__main__":
    sys.exit(main())
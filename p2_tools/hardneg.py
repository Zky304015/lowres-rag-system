"""P2 硬负样本生成器

实现 D1 四类负样本规范：
1. same_doc_diff_seg   : 同文档异段，abs(seg_id-pos_id) > 1
2. same_lang_diff_doc  : 同语种异文档
3. cross_lang_near     : 跨语言近邻，向量余弦 Top-N, sim>0.7
4. random              : 全库随机，seed=20261130

防泄漏：
- 负样本不得来自 eval30 / 验证集
- 与正样本 hash 不同
- 同文档 abs(seg_id-pos_id)>1

JSONL 字段（严格遵循）：
  neg_id, anchor_id, pos_id, neg_seg_id, neg_type,
  lang_pair, similarity, text_preview, note  （random 可带 seed）

用法：
  python p2_tools/hardneg.py             # 用内置 mock 语料（标注 mock）
  python p2_tools/hardneg.py --corpus PATH --splits PATH --out neg.jsonl

注：由于仓库 data/ 全空，真实语料需 P1 提供。内置 mock 仅用于程序流程演示。
mock 输出 note 字段统一带 "MOCK" 字样，严禁冒充真实实验。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import random
import sys
from collections import defaultdict
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

import numpy as np

# ---------------------------------------------------------------------------
# MOCK 语料：中文 + 藏文（低资源 L=bo）。真实语料由 P1 提供后通过 --corpus 接入。
# 藏文文本用真实 Unicode，确保编码器能正确编码。
# ---------------------------------------------------------------------------
MOCK_CORPUS = [
    # doc 0: 中国历史（中文）
    {"doc_id": "zh_001", "seg_id": "zh_001_01", "lang": "zh", "text": "夏朝是中国史书中记载的第一个世袭制朝代"},
    {"doc_id": "zh_001", "seg_id": "zh_001_02", "lang": "zh", "text": "商朝出现了甲骨文和青铜器，文明高度发展"},
    {"doc_id": "zh_001", "seg_id": "zh_001_03", "lang": "zh", "text": "周朝分西周和东周，礼乐制度影响深远"},
    {"doc_id": "zh_001", "seg_id": "zh_001_04", "lang": "zh", "text": "秦汉时期统一度量衡，修筑长城"},
    {"doc_id": "zh_001", "seg_id": "zh_001_05", "lang": "zh", "text": "唐朝是世界上最强大的国家之一"},
    # doc 1: 物理
    {"doc_id": "zh_002", "seg_id": "zh_002_01", "lang": "zh", "text": "牛顿万有引力定律描述物体间的相互吸引"},
    {"doc_id": "zh_002", "seg_id": "zh_002_02", "lang": "zh", "text": "爱因斯坦的相对论改变了我们对时空的认知"},
    {"doc_id": "zh_002", "seg_id": "zh_002_03", "lang": "zh", "text": "量子力学研究微观世界的行为"},
    {"doc_id": "zh_002", "seg_id": "zh_002_04", "lang": "zh", "text": "热力学三大定律揭示能量转化规律"},
    # doc 2: 计算机
    {"doc_id": "zh_003", "seg_id": "zh_003_01", "lang": "zh", "text": "检索增强生成系统通过检索知识辅助大模型回答"},
    {"doc_id": "zh_003", "seg_id": "zh_003_02", "lang": "zh", "text": "对比学习拉近正样本对，推开负样本对"},
    {"doc_id": "zh_003", "seg_id": "zh_003_03", "lang": "zh", "text": "InfoNCE 损失是对比学习的常用目标函数"},
    {"doc_id": "zh_003", "seg_id": "zh_003_04", "lang": "zh", "text": "低资源语言的跨语言对齐是研究热点"},
    # doc 3: 藏文 - 日常文化
    {"doc_id": "bo_001", "seg_id": "bo_001_01", "lang": "bo", "text": "བོད་ཡིག་ནི་བོད་རིགས་ཀྱི་སྐད་ཡིག་ཡིན།"},
    {"doc_id": "bo_001", "seg_id": "bo_001_02", "lang": "bo", "text": "བཀྲ་ཤིས་བདེ་ལེགས་ནི་བོད་སྐད་ཀྱི་བཟང་འཚམས་ཡིག་ཆ་ཡིན།"},
    {"doc_id": "bo_001", "seg_id": "bo_001_03", "lang": "bo", "text": "བོད་ཀྱི་རིག་གནས་ནི་ཧ་ཅང་ཕྱུག་ཅིང་། གཞུང་ལུགས་ཀྱི་ཤེས་རིག་དང་སྒྲ་རྩོམ། རོལ་མོ་སྟེ།"},
    {"doc_id": "bo_001", "seg_id": "bo_001_04", "lang": "bo", "text": "ལྷ་ས་ནི་བོད་ཀྱི་རྒྱལ་ས་ཡིན། པོ་ཏ་ལ་ནི་ཧ་ཅང་གྲགས་པའི་མཛེས་རྒྱུ་ཡིན།"},
    # doc 4: 藏文 - 科技
    {"doc_id": "bo_002", "seg_id": "bo_002_01", "lang": "bo", "text": "བརྗོད་གཞི་བསྐྱར་སྤྱོད་བསྟེགས་བཅོས་ནི་རྒྱ་གཞུང་རིག་གནས་ཀྱི་མཉམ་འདེན་ཡིན།"},
    {"doc_id": "bo_002", "seg_id": "bo_002_02", "lang": "bo", "text": "དུང་ཕྱུར་གྱི་སློབ་དཔོན་ནི་ཤེས་རིག་གི་གཞིར་བཞེངས་ཡོད།"},
    {"doc_id": "bo_002", "seg_id": "bo_002_03", "lang": "bo", "text": "གྲངས་ཀྱི་རིགས་ནི་ཤེས་རིག་གཞན་དགུ་ལ་ཁ་ཕྱེ་ཡོད།"},
    {"doc_id": "bo_002", "seg_id": "bo_002_04", "lang": "bo", "text": "གཞན་ཡང་འཕྲིན་སྲིད་དང་རོལ་ཆས། དྲ་རྒྱ་བཅས་ནི་དེང་གི་དུང་ཕྱུར་གྱི་དངོས་དོན་ཡིན།"},
    # doc 5: 藏文 - 地理（用来做干扰）
    {"doc_id": "bo_003", "seg_id": "bo_003_01", "lang": "bo", "text": "བོད་མཐོ་སྒང་ནི་འཛམ་གླིང་གི་མཐོ་སྒང་ཆེས་མཐོ་བ་ཡིན།"},
    {"doc_id": "bo_003", "seg_id": "bo_003_02", "lang": "bo", "text": "མཚོ་མོ་ནི་བོད་མཐོ་སྒང་གི་ཆུ་བོ་ཆེ་ཤོས་ཡིན།"},
    {"doc_id": "bo_003", "seg_id": "bo_003_03", "lang": "bo", "text": "གངས་རིའི་རྩེ་ནི་འཛམ་གླིང་གི་ཉི་ཤུ་རྩ་གཅིག་ཡིན།"},
]

# 正样本对：(anchor_id, pos_id) — 同文档不同段，或语义对应跨语种
MOCK_POS_PAIRS = [
    ("zh_001_01", "zh_001_02"),
    ("zh_001_03", "zh_001_04"),
    ("zh_002_01", "zh_002_03"),
    ("zh_003_01", "zh_003_02"),
    ("zh_003_03", "zh_003_04"),
    ("bo_001_01", "bo_001_02"),
    ("bo_002_01", "bo_002_02"),
    ("bo_003_01", "bo_003_02"),
    ("zh_003_01", "bo_002_01"),  # 跨语种正样本
    ("zh_003_03", "bo_002_02"),  # 跨语种正样本
]

SEED = 20261130
NEG_TYPES = ["same_doc_diff_seg", "same_lang_diff_doc", "cross_lang_near", "random"]


def _text_hash(s: str) -> str:
    return hashlib.md5(s.encode("utf-8")).hexdigest()


def _seg_idx(seg_id: str) -> int:
    try:
        return int(seg_id.split("_")[-1])
    except Exception:
        return 0


def _build_index(corpus: List[dict]) -> Dict[str, Any]:
    by_id = {c["seg_id"]: c for c in corpus}
    by_doc = defaultdict(list)
    by_lang = defaultdict(list)
    for c in corpus:
        by_doc[c["doc_id"]].append(c)
        by_lang[c["lang"]].append(c)
    for d in by_doc.values():
        d.sort(key=lambda x: _seg_idx(x["seg_id"]))
    return {"by_id": by_id, "by_doc": by_doc, "by_lang": by_lang, "all": corpus}


def _compute_cross_lang_sims(index: Dict[str, Any], sim_threshold: float = 0.7):
    """计算跨语种段落间余弦相似度，返回 (src_seg, tgt_seg, sim) 列表"""
    try:
        from encoder import BilingualEncoder
        enc = BilingualEncoder()
        all_segs = index["all"]
        texts = [c["text"] for c in all_segs]
        emb = enc.encode(texts)
    except Exception as e:
        print(f"[hardneg] cross-lang sim via encoder failed ({e}), skip cross_lang_near")
        return []

    segs_zh = [c for c in all_segs if c["lang"] == "zh"]
    segs_bo = [c for c in all_segs if c["lang"] != "zh"]

    if len(segs_zh) == 0 or len(segs_bo) == 0:
        return []

    zh_idx = {c["seg_id"]: i for i, c in enumerate(all_segs) if c["lang"] == "zh"}
    bo_idx = {c["seg_id"]: i for i, c in enumerate(all_segs) if c["lang"] != "zh"}

    out = []
    for z, zi in zh_idx.items():
        for b, bi in bo_idx.items():
            sim = float(np.dot(emb[zi], emb[bi]))
            if sim >= sim_threshold:
                out.append((z, b, sim))
    return out


def generate(
    corpus: List[dict],
    pos_pairs: List[Tuple[str, str]],
    eval_set_ids: Optional[set] = None,
    sim_threshold: float = 0.7,
    seed: int = SEED,
    mock_tag: str = "MOCK",
) -> List[dict]:
    rng = random.Random(seed)
    np_rng = np.random.default_rng(seed)

    index = _build_index(corpus)
    by_id = index["by_id"]
    by_doc = index["by_doc"]
    by_lang = index["by_lang"]

    eval_set_ids = eval_set_ids or set()
    if not pos_pairs:
        print("[hardneg] 无正样本对，直接返回空")
        return []

    anchor_to_pos = defaultdict(list)
    global_pos_seg_ids: set = set()
    for a, p in pos_pairs:
        anchor_to_pos[a].append(p)
        global_pos_seg_ids.add(a)
        global_pos_seg_ids.add(p)

    # cross-lang sims
    print("[hardneg] 计算跨语种相似度 ...")
    cross_sims = _compute_cross_lang_sims(index, sim_threshold=sim_threshold)
    cross_by_src = defaultdict(list)
    for s, t, sim in cross_sims:
        cross_by_src[s].append((t, sim))
    for v in cross_by_src.values():
        v.sort(key=lambda x: -x[1])

    neg_records: List[dict] = []
    # 四类均衡：每类对每个 anchor 造 1 条 neg（若 anchor 不够则补齐）
    for anchor_id, pos_ids in anchor_to_pos.items():
        anchor = by_id.get(anchor_id)
        if anchor is None:
            continue
        anchor_doc = anchor["doc_id"]
        anchor_lang = anchor["lang"]
        anchor_text = anchor["text"]
        anchor_hash = _text_hash(anchor_text)

        for pos_id in pos_ids:
            pos = by_id.get(pos_id)
            if pos is None:
                continue
            pos_doc = pos["doc_id"]
            pos_seg_idx = _seg_idx(pos_id)
            pos_hash = _text_hash(pos["text"])
            if pos_hash == anchor_hash:
                continue
            if pos_id in eval_set_ids:
                continue

            # ==== 1) same_doc_diff_seg ====
            same_doc_cands = [
                s for s in by_doc.get(pos_doc, [])
                if s["seg_id"] != pos_id
                and s["seg_id"] != anchor_id
                and s["seg_id"] not in global_pos_seg_ids
                and abs(_seg_idx(s["seg_id"]) - pos_seg_idx) > 1
                and _text_hash(s["text"]) != pos_hash
                and s["seg_id"] not in eval_set_ids
            ]
            if same_doc_cands:
                neg = rng.choice(same_doc_cands)
                neg_records.append(_mk(neg, "same_doc_diff_seg", anchor, pos, anchor_lang, pos["lang"], -1.0, f"{mock_tag} pos_doc_same"))

            # ==== 2) same_lang_diff_doc ====
            lang_cands = [
                s for s in by_lang.get(pos["lang"], [])
                if s["doc_id"] != pos_doc
                and s["seg_id"] != pos_id
                and s["seg_id"] != anchor_id
                and s["seg_id"] not in global_pos_seg_ids
                and _text_hash(s["text"]) != pos_hash
                and s["seg_id"] not in eval_set_ids
            ]
            if lang_cands:
                neg = rng.choice(lang_cands)
                neg_records.append(_mk(neg, "same_lang_diff_doc", anchor, pos, anchor_lang, pos["lang"], -1.0, f"{mock_tag} other_doc_same_lang"))

            # ==== 3) cross_lang_near ====
            other_lang = "bo" if pos["lang"] == "zh" else "zh"
            cl_cands = cross_by_src.get(pos_id, []) + cross_by_src.get(anchor_id, [])
            cl_cands = list({t: sim for t, sim in cl_cands}.items())
            cl_cands = [
                (t, sim) for t, sim in cl_cands
                if t != pos_id and t != anchor_id
                and t not in global_pos_seg_ids
                and _text_hash(by_id[t]["text"]) != pos_hash
                and by_id[t]["doc_id"] != pos_doc
                and t not in eval_set_ids
            ]
            if cl_cands:
                tgt, sim = cl_cands[0]
                neg_records.append(_mk(by_id[tgt], "cross_lang_near", anchor, pos, anchor_lang, pos["lang"], sim, f"{mock_tag} top1_cross"))

            # ==== 4) random ====
            all_cands = [
                s for s in index["all"]
                if s["seg_id"] != pos_id
                and s["seg_id"] != anchor_id
                and s["seg_id"] not in global_pos_seg_ids
                and _text_hash(s["text"]) != pos_hash
                and s["seg_id"] not in eval_set_ids
            ]
            if all_cands:
                neg = rng.choice(all_cands)
                rec = _mk(neg, "random", anchor, pos, anchor_lang, pos["lang"], -1.0, f"{mock_tag} global_random")
                rec["seed"] = seed
                neg_records.append(rec)

    # 去重（同一 neg_id 不要重复）
    seen_neg = set()
    deduped = []
    for rec in neg_records:
        key = (rec["neg_id"], rec["anchor_id"], rec["neg_type"])
        if key not in seen_neg:
            seen_neg.add(key)
            deduped.append(rec)
    return deduped


def _mk(neg_seg: dict, neg_type: str, anchor: dict, pos: dict, a_lang: str, p_lang: str, sim: float, note: str) -> dict:
    return {
        "neg_id": f"{neg_type[:3]}_{neg_seg['seg_id']}",
        "anchor_id": anchor["seg_id"],
        "pos_id": pos["seg_id"],
        "neg_seg_id": neg_seg["seg_id"],
        "neg_type": neg_type,
        "lang_pair": f"{a_lang}-{p_lang}",
        "similarity": round(sim, 4),
        "text_preview": (neg_seg["text"][:80] + ("…" if len(neg_seg["text"]) > 80 else "")),
        "note": note,
    }


def _write_jsonl(records: List[dict], path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8") as f:
        for r in records:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")


def _md5(p: Path) -> str:
    h = hashlib.md5()
    with p.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--corpus", type=str, default=None, help="真实语料 JSON/JSONL（每行 dict 或列表）")
    ap.add_argument("--pos-pairs", type=str, default=None, help="正样本对 JSONL (每行 {anchor_id, pos_id})")
    ap.add_argument("--eval-split", type=str, default=None, help="eval30 / val 的 seg_id 文件（json 列表）")
    ap.add_argument("--out", type=str, default="data/processed/neg.jsonl")
    ap.add_argument("--sim-threshold", type=float, default=0.7)
    ap.add_argument("--seed", type=int, default=SEED)
    args = ap.parse_args()

    if args.corpus is None:
        print("[hardneg] 使用内置 MOCK 语料（中文 zh + 藏文 bo），输出会统一标注 MOCK")
        corpus = MOCK_CORPUS
        pos_pairs = MOCK_POS_PAIRS
        mock_tag = "MOCK"
    else:
        print(f"[hardneg] 加载真实语料 {args.corpus}")
        raw = json.loads(Path(args.corpus).read_text(encoding="utf-8"))
        corpus = raw if isinstance(raw, list) else json.loads(raw)
        mock_tag = ""
        if args.pos_pairs:
            pos_pairs_raw = [json.loads(l) for l in Path(args.pos_pairs).read_text(encoding="utf-8").splitlines() if l.strip()]
            pos_pairs = [(r["anchor_id"], r["pos_id"]) for r in pos_pairs_raw]
        else:
            pos_pairs = []

    eval_ids = None
    if args.eval_split:
        eval_ids = set(json.loads(Path(args.eval_split).read_text(encoding="utf-8")))

    records = generate(corpus, pos_pairs, eval_ids, sim_threshold=args.sim_threshold, seed=args.seed, mock_tag=mock_tag)
    out_path = Path(args.out)
    _write_jsonl(records, out_path)

    # 类型分布
    dist = defaultdict(int)
    for r in records:
        dist[r["neg_type"]] += 1

    print(f"\n[hardneg] DONE. 共 {len(records)} 条负样本")
    for k in NEG_TYPES:
        print(f"  {k}: {dist[k]}")
    print(f"  输出: {out_path.resolve()}")
    print(f"  MD5:  {_md5(out_path)}")

    # 防泄漏自检
    seg_ids = [r["neg_seg_id"] for r in records]
    anchor_ids = [r["anchor_id"] for r in records]
    pos_ids = [r["pos_id"] for r in records]
    collision = set(seg_ids) & set(pos_ids) | set(seg_ids) & set(anchor_ids)
    print(f"  与正/anchor 同 seg 冲突: {len(collision)} (应为 0)")
    print(f"  重跑 MD5 一致验证命令: python -c \"import hashlib; print(hashlib.md5(open(r'{out_path}','rb').read()).hexdigest())\"")


if __name__ == "__main__":
    main()

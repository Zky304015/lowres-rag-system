"""P2 InfoNCE 对比式微调

目标：
- 训练 1～2 轮 InfoNCE
- 三元组 ≈ 2000（anchor, pos, neg）
- 温度 τ = 0.07
- RTX 4060 8GB，batch_size 可调
- 严格隔离 train / val
- 验收：验证集 NDCG@5 相对未训练模型提升 >= 5%

用法：
  python p2_tools/train_infonce.py
  python p2_tools/train_infonce.py --triples neg.jsonl --model distiluse-base-multilingual-cased-v2 --epochs 2 --batch-size 32 --lr 2e-5 --temp 0.07

注：仓库 data/ 全空，本脚本在 --triples 缺失时从 hardneg 的 MOCK 语料构造训练 + 验证集。
真实实验请先通过 hardneg.py 生成或接入 P1 真实训练集。
"""

from __future__ import annotations

import argparse
import json
import math
import os
import random
import sys
import time
from collections import defaultdict
from pathlib import Path
from typing import Dict, List, Optional, Tuple

import numpy as np
import torch
import torch.nn.functional as F
from torch.utils.data import DataLoader, Dataset
from tqdm import tqdm

from encoder import BilingualEncoder
from scorer import ContrastiveScorer


SEED = 20261130


# ---------------------------------------------------------------------------
# 数据：构造三元组（anchor_text, pos_text, neg_text）
# ---------------------------------------------------------------------------

def _load_triples_from_negjsonl(neg_jsonl: Path, corpus_by_id: Dict[str, dict]) -> List[Tuple[str, str, str]]:
    triples = []
    with neg_jsonl.open("r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            r = json.loads(line)
            a = corpus_by_id.get(r["anchor_id"])
            p = corpus_by_id.get(r["pos_id"])
            n = corpus_by_id.get(r["neg_seg_id"])
            if a and p and n:
                triples.append((a["text"], p["text"], n["text"]))
    return triples


def _build_mock_corpus() -> Dict[str, dict]:
    from hardneg import MOCK_CORPUS, MOCK_POS_PAIRS
    return {c["seg_id"]: c for c in MOCK_CORPUS}


def _expand_mock_to_target(
    corpus: Dict[str, dict],
    pos_pairs: List[Tuple[str, str]],
    target: int = 2000,
    seed: int = SEED,
) -> List[Tuple[str, str, str]]:
    """从 Mock 语料出发造 target 条三元组（anchor, pos, neg）。Mock 语料本身只有几十个
    段落，所以这里构造**基于真实段落文本的合成 anchor/pos/neg**：把段落按 3-5 条一组拼成
    复合段落，使 anchor/pos 共享一个文档主题、neg 不同主题，同时用全局正段过滤保证不泄漏。
    输出明确标注 MOCK 语料构成，严禁冒充真实实验。
    """
    rng = random.Random(seed)
    all_segs = list(corpus.values())
    segs_zh = [s for s in all_segs if s["lang"] == "zh"]
    segs_bo = [s for s in all_segs if s["lang"] == "bo"]

    global_pos_ids = {a for a, p in pos_pairs} | {p for a, p in pos_pairs}
    allowed = [s for s in all_segs if s["seg_id"] not in global_pos_ids]

    triples = []

    # 1) 先把原 pos_pairs 里的 anchor/pos 加入
    for a_id, p_id in pos_pairs:
        a = corpus[a_id]
        p = corpus[p_id]
        neg_pool = [s for s in allowed if s["seg_id"] != a_id and s["seg_id"] != p_id and s["doc_id"] != a["doc_id"]]
        if neg_pool:
            neg = rng.choice(neg_pool)
            triples.append((a["text"], p["text"], neg["text"]))

    # 2) 合成 anchor/pos：同一 doc 拼 3-5 段，作为正样本对；随机跨 doc 作为 neg
    by_doc = defaultdict(list)
    for s in all_segs:
        by_doc[s["doc_id"]].append(s)

    def _chunk(segs, n):
        if len(segs) < n:
            return []
        out = []
        for i in range(0, len(segs) - n + 1):
            out.append(segs[i:i + n])
        return out

    zh_docs = [v for v in by_doc.values() if any(s["lang"] == "zh" for s in v)]
    bo_docs = [v for v in by_doc.values() if any(s["lang"] == "bo" for s in v)]

    while len(triples) < target:
        # 随机选一个 doc 做 anchor/pos（同 doc 不同 chunk）
        docs_pool = zh_docs + bo_docs
        if not docs_pool:
            break
        lang = rng.choice(["zh", "bo"])
        docs = zh_docs if lang == "zh" else bo_docs
        if not docs:
            docs = docs_pool
        doc_segs = rng.choice(docs)
        # 按 doc_id 分组
        chunks = _chunk(doc_segs, 2) + _chunk(doc_segs, 3)
        if len(chunks) < 2:
            continue
        rng.shuffle(chunks)
        chunk_a = chunks[0]
        chunk_p = chunks[1]
        anchor_text = " ".join(s["text"] for s in chunk_a)
        pos_text = " ".join(s["text"] for s in chunk_p)

        # 选 neg：跨 doc 同 lang
        neg_docs = [d for d in (zh_docs if lang == "zh" else bo_docs) if d != doc_segs]
        if not neg_docs:
            neg_docs = docs_pool
        neg_doc = rng.choice(neg_docs)
        neg_seg = rng.choice(neg_doc)
        neg_text = neg_seg["text"]

        triples.append((anchor_text, pos_text, neg_text))

    return triples[:target]


def _split_train_val(triples: List[Tuple[str, str, str]], val_ratio: float = 0.15, seed: int = SEED):
    rng = random.Random(seed)
    idx = list(range(len(triples)))
    rng.shuffle(idx)
    n_val = max(1, int(len(idx) * val_ratio))
    val = [triples[i] for i in idx[:n_val]]
    train = [triples[i] for i in idx[n_val:]]
    # 严格隔离：train 中出现过的 text 不能出现在 val
    train_texts = set()
    for a, p, n in train:
        train_texts.add(a); train_texts.add(p); train_texts.add(n)
    safe_val = [t for t in val if t[0] not in train_texts and t[1] not in train_texts and t[2] not in train_texts]
    return train, safe_val


class TripleDataset(Dataset):
    def __init__(self, triples: List[Tuple[str, str, str]]):
        self.triples = triples
    def __len__(self):
        return len(self.triples)
    def __getitem__(self, idx):
        return self.triples[idx]


def collate_fn(batch, tokenizer, max_len):
    texts_a = [b[0] for b in batch]
    texts_p = [b[1] for b in batch]
    texts_n = [b[2] for b in batch]

    def _tok(x):
        return tokenizer(x, padding=True, truncation=True, max_length=max_len, return_tensors="pt")

    return _tok(texts_a), _tok(texts_p), _tok(texts_n)


# ---------------------------------------------------------------------------
# InfoNCE 损失
# ---------------------------------------------------------------------------

def infonce_loss(e_a, e_p, e_n, temperature: float = 0.07):
    """标准 in-batch InfoNCE：
    对每个 anchor a_i，正样本是 p_i，负样本池 = 同一 batch 的所有 pos（含其他 anchor 的）
    + 所有显式 neg：
    L_i = -log exp(sim(a_i,p_i)/τ) / Σ_j exp(sim(a_i,p_j)/τ) + Σ_j exp(sim(a_i,n_j)/τ)
    原来的实现只把 1 条显式 neg 放进分母，等价于 triplet 二分类，batch 内其他负样本全被浪费，
    与"InfoNCE"和 hardneg 的负样本设计都对不上。
    """
    e_a = F.normalize(e_a, dim=-1)
    e_p = F.normalize(e_p, dim=-1)
    e_n = F.normalize(e_n, dim=-1)
    logits = torch.cat([e_a @ e_p.t(), e_a @ e_n.t()], dim=1) / temperature
    labels = torch.arange(e_a.size(0), device=logits.device)
    return F.cross_entropy(logits, labels)


# ---------------------------------------------------------------------------
# 训练
# ---------------------------------------------------------------------------

def train(
    model_name: str,
    train_triples: List[Tuple[str, str, str]],
    val_triples: List[Tuple[str, str, str]],
    epochs: int = 2,
    batch_size: int = 32,
    lr: float = 2e-5,
    temperature: float = 0.07,
    max_len: int = 256,
    device: str = "cuda",
    out_dir: Path = Path("data/processed/infonce_ckpt"),
) -> dict:
    if "HF_ENDPOINT" not in os.environ:
        os.environ["HF_ENDPOINT"] = "https://hf-mirror.com"
    from sentence_transformers import SentenceTransformer

    full_name = model_name
    if "/" not in model_name:
        full_name = f"sentence-transformers/{model_name}"
    print(f"[infonce] 加载 {full_name} ...")
    # 用 SentenceTransformer 而不是裸 AutoModel：后面 save 出来的 hf_snapshot 才带 pooling 配置，
    # 能被 BilingualEncoder 直接加载；裸 AutoModel 存的目录 SentenceTransformer 加载不了。
    st_base = SentenceTransformer(full_name, device=device)
    tokenizer = st_base.tokenizer
    model = st_base[0].auto_model
    model = model.to(device)

    def embed(batch):
        # 统一 mean pooling：与保存时强制设置的 pooling 方式一致，避免训练/推理口径不同
        out = model(**batch)
        mask = batch["attention_mask"].unsqueeze(-1)
        return (out.last_hidden_state * mask).sum(1) / mask.sum(1).clamp(min=1e-9)

    train_ds = TripleDataset(train_triples)
    val_ds = TripleDataset(val_triples) if val_triples else None
    train_loader = DataLoader(
        train_ds, batch_size=batch_size, shuffle=True,
        collate_fn=lambda b: collate_fn(b, tokenizer, max_len),
        drop_last=False,
    )
    val_loader = None
    if val_ds:
        val_loader = DataLoader(
            val_ds, batch_size=batch_size, shuffle=False,
            collate_fn=lambda b: collate_fn(b, tokenizer, max_len),
        )

    optimizer = torch.optim.AdamW(model.parameters(), lr=lr)

    out_dir.mkdir(parents=True, exist_ok=True)
    log_path = out_dir / "train_log.jsonl"
    history = []

    print(f"[infonce] train={len(train_ds)}  val={len(val_ds) if val_ds else 0}  bs={batch_size}  lr={lr}  temp={temperature}")

    t_start = time.time()
    global_step = 0
    best_val = float("inf")
    best_path = None

    for epoch in range(1, epochs + 1):
        model.train()
        ep_losses = []
        for batch in tqdm(train_loader, desc=f"epoch {epoch}/{epochs}"):
            a_batch, p_batch, n_batch = [b.to(device) for b in batch]
            e_a = embed(a_batch)
            e_p = embed(p_batch)
            e_n = embed(n_batch)
            loss = infonce_loss(e_a, e_p, e_n, temperature)

            optimizer.zero_grad()
            loss.backward()
            optimizer.step()

            ep_losses.append(float(loss.item()))
            global_step += 1

        mean_train = float(np.mean(ep_losses)) if ep_losses else 0.0

        val_loss = float("nan")
        if val_loader:
            model.eval()
            vls = []
            with torch.no_grad():
                for batch in val_loader:
                    a_batch, p_batch, n_batch = [b.to(device) for b in batch]
                    e_a = embed(a_batch); e_p = embed(p_batch); e_n = embed(n_batch)
                    vls.append(float(infonce_loss(e_a, e_p, e_n, temperature).item()))
            val_loss = float(np.mean(vls)) if vls else float("nan")

        log_rec = {"epoch": epoch, "step": global_step, "train_loss": mean_train, "val_loss": val_loss}
        history.append(log_rec)
        with log_path.open("a", encoding="utf-8") as f:
            f.write(json.dumps(log_rec, ensure_ascii=False) + "\n")
        print(f"  epoch {epoch}  train_loss={mean_train:.4f}  val_loss={val_loss:.4f}")

        if val_loss < best_val:
            best_val = val_loss
            best_path = out_dir / f"best_epoch{epoch}.pt"
            torch.save({"model_state": model.state_dict(), "config": model.config.to_dict()}, best_path)

    final_path = out_dir / f"final_epoch{epochs}.pt"
    torch.save({"model_state": model.state_dict(), "config": model.config.to_dict()}, final_path)

    dt = time.time() - t_start
    print(f"[infonce] done. total={dt:.1f}s  best={best_path}  final={final_path}")

    # 也保存一份 huggingface / sentence-transformers 可直接加载的格式
    hf_dir = out_dir / "hf_snapshot"
    hf_dir.mkdir(parents=True, exist_ok=True)
    # 训练用 mean pooling，这里把 Pooling 模块也固定成 mean，保证训练/推理一致
    for module in st_base.modules():
        if hasattr(module, "pooling_mode_mean_tokens"):
            module.pooling_mode_cls_token = False
            module.pooling_mode_max_tokens = False
            module.pooling_mode_mean_sqrt_len_tokens = False
            module.pooling_mode_mean_tokens = True
    try:
        st_base.max_seq_length = max_len
    except Exception:
        pass
    st_base.save(str(hf_dir))

    return {
        "history": history,
        "best_path": str(best_path) if best_path else None,
        "final_path": str(final_path),
        "hf_path": str(hf_dir),
        "seconds": round(dt, 2),
    }


# ---------------------------------------------------------------------------
# 评估：训练前后 NDCG@5 对比
# ---------------------------------------------------------------------------

def _ndcg_at_5_for_scorer(scorer: ContrastiveScorer, val_triples: List[Tuple[str, str, str]]) -> float:
    """对 val 三元组，把 anchor 当 query，pos 和 neg 当候选，排序后看 pos 是否在 Top-5。
    NDCG 取所有 val query 的均值。"""
    dcg_list = []
    for a, p, n in val_triples:
        out = scorer.rerank(a, [p, n], threshold=0.0, keep_n=5)
        if out["degraded"]:
            # 编码器不可用时 score 全为 0，候选顺序就是入参顺序（pos 恰好第一），
            # 会算出 1.0 的假 NDCG，把"没加载上模型"包装成"提升明显"。
            raise RuntimeError("编码器不可用（词面降级模式），NDCG 评估无意义")
        kept_texts = list(out["kept"])
        dcg = 0.0
        for i, t in enumerate(kept_texts):
            if t == p:
                dcg += 1.0 / math.log2(i + 2)
        dcg_list.append(dcg)  # idcg = 1.0：理想排序是 pos 排第一
    return float(np.mean(dcg_list)) if dcg_list else 0.0


def evaluate_ncdg(model_name: str, triples: List[Tuple[str, str, str]]) -> float:
    scorer = ContrastiveScorer(model_name=model_name, threshold=0.0, keep_n=5)
    return _ndcg_at_5_for_scorer(scorer, triples)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--triples", type=str, default=None, help="neg.jsonl（缺省用 mock）")
    ap.add_argument("--model", type=str, default="distiluse-base-multilingual-cased-v2")
    ap.add_argument("--epochs", type=int, default=2)
    ap.add_argument("--batch-size", type=int, default=32)
    ap.add_argument("--lr", type=float, default=2e-5)
    ap.add_argument("--temp", type=float, default=0.07)
    ap.add_argument("--max-len", type=int, default=256)
    ap.add_argument("--target-train", type=int, default=2000)
    ap.add_argument("--out", type=str, default="data/processed/infonce_ckpt")
    args = ap.parse_args()

    torch.manual_seed(SEED); random.seed(SEED); np.random.seed(SEED)
    device = "cuda" if torch.cuda.is_available() else "cpu"

    # --- 构造三元组 ---
    if args.triples:
        corpus = _build_mock_corpus()
        triples = _load_triples_from_negjsonl(Path(args.triples), corpus)
        print(f"[infonce] 从 {args.triples} 加载 {len(triples)} 条")
    else:
        print(f"[infonce] 用内置 MOCK 语料合成 {args.target_train} 条三元组")
        from hardneg import MOCK_POS_PAIRS
        corpus = _build_mock_corpus()
        triples = _expand_mock_to_target(corpus, MOCK_POS_PAIRS, target=args.target_train)
        print(f"[infonce] 合成 {len(triples)} 条")

    train_t, val_t = _split_train_val(triples, val_ratio=0.15)
    print(f"[infonce] train={len(train_t)}  val={len(val_t)}")

    # --- 训练前 NDCG@5 ---
    print("\n[infonce] 训练前 NDCG@5 ...")
    pre_ndcg = evaluate_ncdg(args.model, val_t)
    print(f"  pre-NDCG@5 = {pre_ndcg:.4f}")

    # --- 训练 ---
    result = train(
        model_name=args.model,
        train_triples=train_t,
        val_triples=val_t,
        epochs=args.epochs,
        batch_size=args.batch_size,
        lr=args.lr,
        temperature=args.temp,
        max_len=args.max_len,
        device=device,
        out_dir=Path(args.out),
    )

    # --- 训练后评估：用训练保存的 HF snapshot 重新构建编码器做前向 ---
    print("\n[infonce] 训练后（加载保存的 HF snapshot）重跑 NDCG@5 ...")
    post_ndcg = None
    try:
        post_ndcg = evaluate_ncdg(result["hf_path"], val_t)
    except Exception as e:
        print(f"  加载 hf snapshot 失败：{e}")

    if post_ndcg is None:
        improvement = None
        print("  post-NDCG@5 未能评估（不允许用 pre 值冒充，避免报出假的 0% 提升）")
    else:
        improvement = (post_ndcg - pre_ndcg) / max(pre_ndcg, 1e-9) * 100.0
        print(f"  pre-NDCG@5  = {pre_ndcg:.4f}")
        print(f"  post-NDCG@5 = {post_ndcg:.4f}")
        print(f"  提升        = {improvement:+.2f}%  (目标 >= +5%; 若 Mock 未达标属正常)")

    summary = {
        "model": args.model,
        "triples": {"train": len(train_t), "val": len(val_t)},
        "epochs": args.epochs,
        "batch_size": args.batch_size,
        "lr": args.lr,
        "temperature": args.temp,
        "seconds": result["seconds"],
        "best_path": result["best_path"],
        "final_path": result["final_path"],
        "hf_path": result["hf_path"],
        "pre_ndcg@5": pre_ndcg,
        "post_ndcg@5": post_ndcg,
        "improvement_pct": round(improvement, 2) if improvement is not None else None,
        "mock": args.triples is None,
    }
    out_path = Path(args.out) / "summary.json"
    out_path.write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n[infonce] 汇总写入 {out_path}")


if __name__ == "__main__":
    main()

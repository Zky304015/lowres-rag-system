"""P2 双语编码器：distiluse-base-multilingual-cased-v2 (默认) / LaBSE / bge-m3

说明：
- 目标硬件：RTX 4060 8GB, CUDA 12.6, Python 3.12, torch 2.6+cu124
- 默认模型 distiluse-base-multilingual-cased-v2（512d, ~539MB），小、快、多语覆盖好
- 预留 LaBSE / bge-m3 切换开关
- 支持批量、L2 归一化、空输入处理、异常 fallback CPU
- 验收：1000 段编码 < 3 min
"""

from __future__ import annotations

import os
import sys
import time
import hashlib
import warnings
from pathlib import Path
from typing import Iterable, List, Optional, Union, Tuple

import numpy as np

warnings.filterwarnings("ignore", category=FutureWarning)


def detect_hardware() -> dict:
    info = {
        "python": sys.version.split()[0],
        "os": os.name,
        "device": "cpu",
        "gpu_name": None,
        "gpu_mem_gb": 0.0,
        "cuda_available": False,
        "cuda_version": None,
    }
    try:
        import torch
        info["torch"] = torch.__version__
        info["cuda_available"] = bool(torch.cuda.is_available())
        info["cuda_version"] = torch.version.cuda if info["cuda_available"] else None
        if info["cuda_available"]:
            info["device"] = "cuda"
            info["gpu_name"] = torch.cuda.get_device_name(0)
            info["gpu_mem_gb"] = round(torch.cuda.get_device_properties(0).total_memory / 1024**3, 2)
    except Exception as e:
        info["torch"] = f"unavailable ({e})"
    return info


_MODEL_REGISTRY = {
    "distiluse-base-multilingual-cased-v2": {
        "dim": 512,
        "desc": "Google USE 多语蒸馏版，覆盖 50+ 语言，体积小速度快",
        "source": "https://huggingface.co/sentence-transformers/distiluse-base-multilingual-cased-v2",
    },
    "sentence-transformers/LaBSE": {
        "dim": 768,
        "desc": "Facebook LaBSE，109 种语言，跨语种对齐更好，体积更大",
        "source": "https://huggingface.co/sentence-transformers/LaBSE",
    },
    "BAAI/bge-m3": {
        "dim": 1024,
        "desc": "BGE-M3，支持多语言 dense + sparse + colBERT 检索",
        "source": "https://huggingface.co/BAAI/bge-m3",
    },
}


class BilingualEncoder:
    """双语句子编码器

    Parameters
    ----------
    model_name : str
        支持 distiluse-base-multilingual-cased-v2 / sentence-transformers/LaBSE / BAAI/bge-m3
    device : str or None
        None 则自动选 cuda > cpu
    normalize : bool
        是否 L2 归一化
    batch_size : int
    max_length : int
        tokenize 最大长度
    """

    def __init__(
        self,
        model_name: str = "distiluse-base-multilingual-cased-v2",
        device: Optional[str] = None,
        normalize: bool = True,
        batch_size: int = 64,
        max_length: int = 512,
        use_hf_mirror: bool = True,
    ):
        if model_name not in _MODEL_REGISTRY:
            # 允许加载本地训练产物（train_infonce.py 存出的 hf_snapshot）。
            # 只认注册表里的名字时，训练后的 NDCG 评估加载 checkpoint 会抛 ValueError，
            # 被上层 except 吞掉后静默退回词面降级，评估数字完全不可信。
            if not Path(model_name).exists():
                raise ValueError(f"unknown model {model_name}, pick from {list(_MODEL_REGISTRY.keys())} or a local path")

        self.model_name = model_name
        self.normalize = normalize
        self.batch_size = batch_size
        self.max_length = max_length
        self.meta = dict(_MODEL_REGISTRY.get(
            model_name, {"dim": None, "desc": "local checkpoint", "source": model_name}))

        hw = detect_hardware()
        self.device = device or ("cuda" if hw["cuda_available"] else "cpu")

        if use_hf_mirror and not os.environ.get("HF_ENDPOINT"):
            os.environ["HF_ENDPOINT"] = "https://hf-mirror.com"

        self._model = self._load_model()

    # ---------- loading ----------
    def _load_model(self):
        from sentence_transformers import SentenceTransformer

        print(f"[encoder] loading {self.model_name} on {self.device} ...", flush=True)
        try:
            m = SentenceTransformer(self.model_name, device=self.device)
        except Exception as e:
            print(f"[encoder] CUDA load failed ({e}), fallback to cpu", flush=True)
            self.device = "cpu"
            try:
                m = SentenceTransformer(self.model_name, device="cpu")
            except Exception as e2:
                # 镜像不可达时 transformers 仍会去远端校验分词器元数据，报的是
                # "Unrecognized processing class"，其实本地缓存是完整的；
                # 只走在线加载会让语义编码器白白降级成词面匹配，这里用缓存离线重试一次。
                print(f"[encoder] 在线加载失败（{e2}），改用本地缓存离线加载", flush=True)
                m = SentenceTransformer(self.model_name, device="cpu", local_files_only=True)
        try:
            m.max_seq_length = self.max_length
        except Exception:
            pass
        try:
            self.meta["dim"] = int(m.get_sentence_embedding_dimension())
        except Exception:
            pass
        print(f"[encoder] dim={self.meta.get('dim')}, device={self.device}", flush=True)
        return m

    # ---------- API ----------
    def get_dim(self) -> int:
        if self.meta.get("dim"):
            return int(self.meta["dim"])
        return int(self._model.get_sentence_embedding_dimension())

    def encode(
        self,
        texts: Union[str, Iterable[str]],
        batch_size: Optional[int] = None,
        normalize: Optional[bool] = None,
        show_progress_bar: bool = False,
    ) -> np.ndarray:
        """批量编码，返回 (N, D) float32 numpy，L2 归一化后可直接点积得余弦相似度"""
        if isinstance(texts, str):
            texts = [texts]
        texts = [str(t) if t is not None else "" for t in texts]
        if len(texts) == 0:
            return np.zeros((0, self.get_dim()), dtype=np.float32)

        bs = batch_size or self.batch_size
        norm = self.normalize if normalize is None else normalize

        emb = self._model.encode(
            texts,
            batch_size=bs,
            convert_to_numpy=True,
            normalize_embeddings=norm,
            show_progress_bar=show_progress_bar,
        )
        if emb.ndim == 1:
            emb = emb.reshape(1, -1)
        return emb.astype(np.float32)

    def similarity(self, a: Union[str, Iterable[str]], b: Union[str, Iterable[str]]) -> np.ndarray:
        """批量余弦相似度矩阵 (|a|, |b|)；单条输入返回 (1, 1) 矩阵，不是标量"""
        ea = self.encode(a)
        eb = self.encode(b)
        sim = ea @ eb.T
        return sim

    # ---------- reproducibility ----------
    def fingerprint(self, texts: Iterable[str], bs: int = 128) -> str:
        emb = self.encode(list(texts), batch_size=bs)
        return hashlib.md5(emb.tobytes()).hexdigest()


def cli_1000_benchmark(model_name: str = "distiluse-base-multilingual-cased-v2") -> None:
    encoder = BilingualEncoder(model_name=model_name)
    rng = np.random.default_rng(42)
    corpus_en = [
        "the quick brown fox jumps over the lazy dog",
        "information retrieval is the process of obtaining relevant information",
        "contrastive learning pulls positive pairs closer and pushes negatives apart",
    ]
    corpus_zh = [
        "面向低资源语言的对比式语义约束检索增强生成系统",
        "通过 InfoNCE 损失训练双语编码器可以提升跨语言检索效果",
        "检索增强生成结合检索与生成两个阶段以减少幻觉",
    ]
    corpus_mix = corpus_en + corpus_zh
    texts = [corpus_mix[i % len(corpus_mix)] + f"_{i:05d}" for i in range(1000)]
    t0 = time.time()
    emb = encoder.encode(texts, batch_size=128)
    dt = time.time() - t0
    print(f"\nBENCHMARK model={model_name}")
    print(f"  N=1000  dim={emb.shape[1]}  device={encoder.device}  time={dt:.2f}s  <180s: {'PASS' if dt<180 else 'FAIL'}")
    print(f"  emb mean norm={np.linalg.norm(emb, axis=1).mean():.4f}  (L2 norm should be 1.0)")
    print(f"  fp1000={encoder.fingerprint(texts)}")
    return dt


if __name__ == "__main__":
    hw = detect_hardware()
    print("=== HARDWARE ===")
    for k, v in hw.items():
        print(f"  {k}: {v}")
    print()

    target = sys.argv[1] if len(sys.argv) > 1 else "distiluse-base-multilingual-cased-v2"
    cli_1000_benchmark(target)

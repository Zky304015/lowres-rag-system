"""P2 编码器常驻进程：逐行 JSON 协议，供 Java 网关复用同一个模型实例。

为什么需要它：单次 `python -c` 调用要花 ~25s 导入 torch/sentence-transformers、
再花 ~3s 加载 500MB 模型；每次请求都重来一遍，网关必然超时并降级成词面匹配。
常驻进程只在启动时付一次代价，之后每批编码 ~50ms。

协议（stdin 一行一个请求，stdout 一行一个响应）：
  请求  {"texts": ["...", "..."]}
  响应  {"ok": true, "emb": [[...], ...]} / {"ok": false, "error": "..."}
启动后先输出一行 {"ok": true, "ready": true, "dim": 512}。
"""

from __future__ import annotations

import json
import sys

from encoder import BilingualEncoder


def main() -> None:
    proto = sys.stdout
    # 模型加载期间 encoder.py 会往 stdout 打 "[encoder] loading ..."，
    # 这里临时把 stdout 指向 stderr，保证协议通道只有 JSON 行
    sys.stdout = sys.stderr
    enc = BilingualEncoder()
    sys.stdout = proto

    print(json.dumps({"ok": True, "ready": True, "dim": enc.get_dim()}), flush=True)

    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            req = json.loads(line)
            if req.get("op") == "ping":
                print(json.dumps({"ok": True, "dim": enc.get_dim()}), flush=True)
                continue
            texts = req.get("texts") or []
            emb = enc.encode(texts)
            print(json.dumps({"ok": True, "emb": emb.tolist()}), flush=True)
        except Exception as e:  # 单次失败不能拖垮常驻进程
            print(json.dumps({"ok": False, "error": f"{type(e).__name__}: {e}"}), flush=True)


if __name__ == "__main__":
    main()

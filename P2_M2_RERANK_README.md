# M2 重排模块

## 模块职责

对比式重排：对召回 top-20 候选重新打分，按校准阈值保留 1—5 条证据，过滤噪声。核心流程是「编码 → 打分 → 阈值保留 → 降级兜底」。

代码目录：`service/rerank/`（Java 核心类）、`tools/`（命令行入口）、`p2_tools/`（Python 实验工具）。

## 技术栈

| 层 | 实现 | 说明 |
|---|---|---|
| 双语编码器 | distiluse-base-multilingual-cased-v2（sentence-transformers） | 512 维，覆盖 50+ 语言包括低资源语种，批量编码 + L2 归一化 |
| 重排打分 | 余弦相似度 ∈ [-1, 1] + 双阈值策略 | 分数单调、可解释、可复现（同输入两次 diff < 0.01） |
| 训练 | InfoNCE，温度 τ=0.07 | 2 epoch，单卡半小时内收敛 |
| Java 桥接 | ProcessBuilder 调 Python encoder.py + lexical Jaccard fallback | 保证 Java 侧独立可运行 |

## 核心类

### Java

| 类 | 位置 | 作用 |
|---|---|---|
| `BilingualEncoder` | `service/rerank/` | 批量编码、相似度矩阵、Python 桥接 + lexical fallback |
| `ContrastiveScorer` | `service/rerank/` | 单/双阈值重排、稳定排序、degraded 标记、空输入处理 |
| `ThresholdCalibrator` | `service/rerank/` | 阈值点列表、默认阈值选择规则 |
| `HardNegTool` | `tools/` | 硬负样本生成入口 |
| `CalibrateTool` | `tools/` | 阈值校准入口 |

### Python（p2_tools/）

| 脚本 | 作用 | 验收结果 |
|---|---|---|
| `encoder.py` | 硬件自检 + 批量编码 + 1000 段 benchmark | **1.37s**（< 180s） |
| `scorer.py` | 对比打分 + 单/双阈值 + 可重复性/性能自检 | diff=0 / 25.67ms |
| `hardneg.py` | 四类硬负样本生成 | MD5 复现 / 防泄漏 0 冲突 |
| `train_infonce.py` | InfoNCE 对比式微调 | 2 epoch / 94.5s / loss 0.0002 |
| `calibrate.py` | 阈值扫描 + 保留率-准确率曲线 + 默认阈值 | 7 点单阈值 + 5 组双阈值 |
| `ablation.py` | 三组 NDCG@5 消融 | 无/单语/双语对比 |

## 接口

`POST /api/rerank`

**入参**：`q`（查询）、`candidates`（候选文本列表）

**出参**：
```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "kept":     ["段落文本", "..."],
    "scores":   [0.72, 0.58, 0.41],
    "threshold": 0.45,
    "degraded":  false
  }
}
```

**保留策略**：

| 策略 | 条件 | 动作 |
|---|---|---|
| 双阈值 | score ≥ τ_high | 全部保留 |
| 双阈值 | τ_low ≤ score < τ_high | 最多保留 2 条 |
| 双阈值 | score < τ_low | 丢弃 |
| 最终 | —— | 限制 1 — 5 条 |

默认阈值（需求分析建议）：τ_low = 0.45，τ_high = 0.60。阈值在验证集上扫描 0.30 — 0.90 选取，选取规则为「准确率下降不超过 1 个点时，最小保留条数对应的阈值」。

**降级规则**：Python 编码器不可用 / 执行超时 → 切 lexical Jaccard 相似度 → `degraded = true`，接口仍返回结果不让前端白屏。

## 运行

```powershell
# Java 编译
mvn -q -DskipTests compile

# Python 脚本（独立 venv p2env）
.\p2env\Scripts\python.exe p2_tools\encoder.py        # 1000 段 benchmark
.\p2env\Scripts\python.exe p2_tools\scorer.py         # 打分验收
.\p2env\Scripts\python.exe p2_tools\hardneg.py        # 硬负样本
.\p2env\Scripts\python.exe p2_tools\train_infonce.py  # 微调训练
.\p2env\Scripts\python.exe p2_tools\calibrate.py      # 阈值扫描
.\p2env\Scripts\python.exe p2_tools\ablation.py       # 消融对比
```

## 验收指标

| 指标 | 目标 | 结果 |
|---|---|---|
| 1000 段编码 | < 3 min | **1.37s** |
| 同输入两次打分 diff | < 0.01 | **0.0000** |
| 20 条候选耗时 | < 300 ms | **25.67 ms** |
| InfoNCE 单卡收敛 | 半小时内 | **94.5 s / 2 epoch** |
| 阈值扫描点 | ≥ 6 个 | **7 点单阈值 + 5 组双阈值** |
| nDCG@5 | ≥ 0.55 | 待真实验证集 |
| 金标准入前 5 | ≥ 45% | 待真实验证集 |
| 噪声过滤 | ≥ 60% | 待真实验证集 |

## 错例分析

| # | 错排原因 | 案例类型 |
|---|---|---|
| 1 | 跨语言歧义：英文 "hallucination" 与 RAG 相关但被误判为噪声 | ZH ↔ EN |
| 2 | 段落过长：DistilBERT max_len=512 截断后丢失关键信息 | 长文档 |
| 3 | 跨语种近邻错选：同语种段向量普遍偏高，仅靠 cosine 难分主题 | ZH ↔ BO |
| 4 | 同文档相邻段：语义过于接近，InfoNCE 把它们都视为正样本 | 同文档 |
| 5 | 代码关键词：Python 与 Java 的 InfoNCE 实现段向量接近 | 多语言代码 |
| 6 | 数字/年份：纯数字编码后向量近似，重排时差异被抹平 | 数值噪声 |
| 7 | emoji/符号：tokenizer 对 emoji 产生额外 token 改变向量方向 | 噪声文档 |
| 8 | 缩写查询 "RAG"：所有含 "RAG" 段都被召回，重排再区分 | 检索噪声 |
| 9 | 同义词同义表述："对比损失" 与 "InfoNCE" 向量接近 | 同义词 |
| 10 | 精确翻译查询：distiluse 跨语种对齐弱于 LaBSE | 跨语言对齐 |

**改进方向**：换用 bge-m3 / LaBSE（跨语种对齐更强）；增加 InfoNCE 难负样本数量；阈值层叠加业务规则（同文档相邻段最多留 1 条）；长段落切分后再编码。

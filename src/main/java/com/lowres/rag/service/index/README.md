# P1 数据与检索模块

## 数据与产物

真实数据采用 FLORES-200 Halh Mongolian（`khk_Cyrl`）—English（`eng_Latn`）专业翻译对齐语料，来源为 <https://github.com/facebookresearch/flores/tree/main/flores200>，许可为 CC-BY-SA-4.0。当前快照使用 dev 997 对、devtest 1012 对，共 2009 个对齐句对，展开为 4018 个语料段。

输入 JSONL 字段：`doc_id`、`seg_id`、`source_lang`、`source_text`、`target_lang`、`target_text`。处理产物：

- `data/processed/segs.jsonl`：清洗后的单语段，含 `doc_id`、`seg_id`、`pair_id`、`lang`、`text`。
- `data/processed/chunks.jsonl`：尽可能为 200—400 Unicode code point 的双语对齐 chunk；短尾段和不可再分段保留并告警，不为了凑长度拆散句对。
- `data/processed/cleaning-log.json`：行号告警、重复数、噪声数、重复率及切分告警。
- `data/snapshot/snapshot200.jsonl`、`data/snapshot/eval30.jsonl`：全组共用快照与带标准答案的跨语检索评测集。
- `data/processed/index/`：BM25 + 向量索引的可重建语料快照与版本元数据。

## 命令

```powershell
mvn compile exec:java '-Dexec.mainClass=com.lowres.rag.tools.IngestTool' '-Dexec.args=data/raw/flores200-khk-eng.jsonl data/processed data/snapshot'
mvn compile exec:java '-Dexec.mainClass=com.lowres.rag.tools.BuildIndexTool' '-Dexec.args=data/processed/chunks.jsonl data/processed/index data/snapshot/eval30.jsonl reports/m1-retrieval.json'
mvn compile exec:java '-Dexec.mainClass=com.lowres.rag.tools.BuildIndexTool' '-Dexec.args=--append data/processed/chunks.jsonl data/processed/index'
mvn compile exec:java '-Dexec.mainClass=com.lowres.rag.tools.BuildIndexTool' '-Dexec.args=--tune data/raw/flores200-khk-eng.jsonl reports/m1-tuning-work reports/m1-tuning.json'
mvn -Dtest=RetrieveServiceTest test
```

`BuildIndexTool` 默认重建索引，`--append` 执行幂等增量导入。每次写入先构建新索引并写临时版本，再原子切换 `CURRENT`；失败时删除新版本并保留旧版本和内存状态。`metadata.json` 记录版本、时间、段数及检索参数。

## 检索与服务边界

`HybridRetriever` 默认 BM25/向量权重为 0.4/0.6、top-k=20。每路按本次最高分归一化，融合结果保持在 0—1，并输出 `doc_id`、`seg_id`、`pair_id`、`text`、`lang`、`score`、`bm25_score`、`vector_score`。

默认 `HashingSentenceEncoder` 是固定 1024 维、归一化、确定性的本地可运行编码器，不冒充 LaBSE/bge-m3。双语对共享联合文本向量，因此任一语言查询均可召回对应译文。需要神经句向量时，通过 `SentenceEncoder` 接口替换实现。

`RetrievalService` 与 `KnowledgeBaseService` 是 P4 控制器应调用的 P1 服务边界，提供检索、导入、重建、进度、告警及版本查询。按仓库分工，P1 不修改 `api/controller` 或公共配置文件。

## 当前实测与调参

在 973 个 chunk（1946 个索引段）上实测：建库约 499 ms；30 题 Recall@5=1.00、MRR=0.50，跨语 Recall@5=1.00；30 次查询 P95 约 5.24 ms。重复追加 973 个 chunk 时 added=0、skipped=973，版本保持 1。

调参结果见 `reports/m1-tuning.json`：纯 BM25 跨语 Recall@5=0.1667；向量召回在本评测集上 Recall@5=1.00、MRR=1.00；默认混合权重 Recall@5=1.00、MRR=0.50。top-k=5/10/20/40 与 150—300、200—400、250—500 三档段落长度均有独立指标记录。该小评测集使用源文作为跨语检索查询，结果只代表当前检索任务，不等同于开放式问答效果。

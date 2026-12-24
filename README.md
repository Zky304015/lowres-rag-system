# 面向低资源语言的对比式语义约束检索增强生成系统

三周课程设计 · 五人小组 · 骨架先行，代码后填。

## 技术栈

- 后端：Java 17 + Spring Boot 3.3 + Maven，包名 `com.lowres.rag`
- 前端：Vue3 + Vite（`frontend/`）
- 检索：BM25 + 双语句向量（LaBSE 或 bge-m3），具体实现由成员1、成员2 定
- 数据：`data/` 原始与中间语料不入库；评测结果 `reports/` 入库留痕，便于复现报告数据

## 一眼看懂

- 一人一模块一包一分支，只改自己包，跨模块只经接口。
- 接口与字段口径见 `docs/接口契约.md`，分工与分支见 `docs/分工与分支.md`。

## 目录

```
src/main/java/com/lowres/rag/
  LowresRagApplication.java   启动类
  api/controller/             14 个 HTTP 接口（9 个 POST + 5 个 GET，成员4）
  api/dto/                    请求响应对象（成员4 维护，全员只读）
  api/error/                  统一错误码与异常处理（成员4）
  config/                     配置绑定与 Web 配置（成员4）
  service/data/               读取、清洗、切分（成员1）
  service/index/              BM25、向量索引、双路召回（成员1）
  service/rerank/             双语编码、对比打分、阈值校准（成员2）
  service/generate/           提示模板、模型调用、修正回路（成员3）
  service/check/              断言切分、三层校验、弃权（成员3）
  service/eval/               四系统编排、七项指标、导出（成员4）
  tools/                      五个命令行入口（入库、建索引、造负样本、校准、评测）
src/main/resources/
  application.yml             全组共用配置
  prompts/                    提示模板（成员3 维护）
src/test/java/com/lowres/rag/ 四个模块级测试
frontend/                     六个页面与组件（成员5）
docs/                         契约、分工
data/                         原始、处理后、快照
reports/                      评测结果导出
```

## 跑起来之前

1. JDK 17 或 21（本机若是更高版本，编译目标已锁 17）
2. 用 IDEA 打开本目录，等 Maven 依赖拉完；命令行执行 `mvn spring-boot:run`（需先装 Maven）
3. 前端 `cd frontend && npm install && npm run dev`

### 语义编码器（可选依赖）

重排的语义相似度由成员2 的双语编码器提供，它调用本机 Python 脚本 `p2_tools/encoder.py`：

- 需要 Python 3.9+ 与 `pip install -r p2_tools/requirements.txt`（numpy / torch / sentence-transformers）。
- 自检（缺哪个就报哪个，装了才会打印 ok）：
  `python -c "import numpy, torch, sentence_transformers; print('ok')"`
  再执行 `python -c "from p2_tools.encoder import BilingualEncoder; print('ok')"` 确认脚本本身可导入。
- 不可用时会<b>永久降级</b>为字面相似度（中文按二元组、拉丁按词），链路照常跑，但跨语言召回明显变弱。
  演示前务必先自检，别在答辩现场才发现退化。
- `p2_tools/*.py` 是成员2 的离线工具与参考实现，后端运行期只用其中的 `encoder.py`，其余脚本不参与主链路。

### 数据与评测集

- `data/raw/demo.jsonl`（本地生成，不入库）是 6 条中/斯瓦希里双语句料，用来演示导入链路。
- `data/eval/eval_set.jsonl` 是与之配套的 50 题评测集（43 题可答 + 7 题应弃权），
  `goldSegIds` 写的是索引块 id，与语料同版本；换语料必须同步换评测集，否则指标没有意义。
- `reports/` 入库，保存 E1 主对比、E2 消融、E3 噪声、E4 跨语言四组实验的指标 JSON、逐题明细 CSV、汇总 Markdown 与配置清单，
  论文中的数值可直接与这些文件对照；`data/processed/`、`data/snapshot/` 可由原始语料重建，不入库。

## 规矩

- `main` 只放能演示的版本，`dev` 集成，功能都在 `feature/*`。
- 每天至少提交一次可运行状态；合并前本模块测试要过。
- 接口字段增删当天同步，由成员4 更新 `docs/接口契约.md`。
- 依赖增删只由成员4 改 `pom.xml`，其他人提需求不改文件。
- `app.mock.enabled` 默认 `false`：默认走真实实现，端口缺失时接口返回 9001 而不是假数据。
  只有契约测试的隔离态或临时联调才把它置 `true`。
- `app.integration.enabled` 默认 `true`：五个适配器（`api/port/wiring/`）把 M1–M3 接到端口上；
  置 `false` 等于"强制只看 mock"，用于验证隔离态。

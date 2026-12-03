# 面向低资源语言的对比式语义约束检索增强生成系统

三周课程设计 · 五人小组 · 骨架先行，代码后填。

## 一眼看懂

- 后端 Python（FastAPI），前端 Vue3 + Vite，检索用 BM25 + 双语句向量。
- 一人一模块一目录一分支，只改自己目录，跨模块只经接口。
- 接口与字段口径见 `docs/接口契约.md`，分工与分支见 `docs/分工与分支.md`。

## 目录

```
app/api           网关与八个接口（成员4）
services/data     语料读取、清洗、切分（成员1）
services/index    倒排与向量索引、双路召回（成员1）
services/rerank   双语编码、对比式打分、阈值校准（成员2）
services/generate 提示模板、模型调用、修正回路（成员3）
services/check    断言切分、三层校验、弃权（成员3）
services/eval     四系统编排、七项指标、导出（成员4）
frontend          六个页面与组件（成员5）
scripts           入库、建索引、造负样本、校准、评测入口
data/             原始、处理后、快照（大文件不入库）
docs/             契约、分工、排期
reports/          评测结果导出（不入库）
```

## 跑起来之前

1. `pip install -r requirements.txt`
2. `uvicorn app.main:app --reload`（骨架阶段仅验证服务能起）
3. 前端 `cd frontend && npm install && npm run dev`

## 规矩

- `main` 只放能演示的版本，`dev` 集成，功能都在 `feature/*`。
- 每天至少提交一次可运行状态；合并前本模块测试要过。
- 接口字段增删当天同步，由成员4 更新 OpenAPI。

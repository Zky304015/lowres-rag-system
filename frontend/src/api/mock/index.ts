import type {
  ApiResponse,
  AppConfig,
  AskRequest,
  AskResponse,
  ClaimItem,
  CompareDataset,
  EvidenceItem,
  EvalProgress,
  HistoryItem,
  KBImportResult,
  MetricRow,
  QuestionDetail,
  ReindexResult,
  StatsItem,
  SystemKey
} from '../types'

function ok<T>(data: T): ApiResponse<T> {
  return { code: 0, msg: 'ok', data }
}

function delay<T>(data: T, ms = 450): Promise<T> {
  return new Promise(resolve => setTimeout(() => resolve(data), ms))
}

const evidence: EvidenceItem[] = [
  {
    segId: 'seg_001',
    docId: 'doc_wiki_01',
    lang: 'ug',
    text: 'تۇرپان ناھايىتى ئىسسىق، شەرقتىكى ئالدىنقى ئورۇندا تۇرىدۇ.',
    translation: '吐鲁番非常炎热，在东部地区排名靠前。',
    score: 0.92,
    rank: 1
  },
  {
    segId: 'seg_002',
    docId: 'doc_wiki_02',
    lang: 'ug',
    text: 'تۇرپاندا كۆبىنە قىزىل كۆكۈس ئېتىلگەنلىكى ئادەتتە كۆرۈلىدۇ.',
    translation: '吐鲁番常见的水果是葡萄，尤以无核白葡萄闻名。',
    score: 0.81,
    rank: 2
  },
  {
    segId: 'seg_003',
    docId: 'doc_travel_03',
    lang: 'ug',
    text: 'يازدا تۇرپاننىڭ ئوچۇق ھاۋا تېمپېراتۇرىسى 40 گرادۇستىن ئاشىدۇ.',
    translation: '夏季吐鲁番白天气温常超过 40 摄氏度。',
    score: 0.74,
    rank: 3
  }
]

const claims: ClaimItem[] = [
  {
    text: '吐鲁番夏季气温很高。',
    label: 'support',
    span: { segId: 'seg_001', start: 0, end: 16 },
    score: 0.95,
    reason: '与证据 seg_001 语义一致'
  },
  {
    text: '吐鲁番最出名的水果是苹果。',
    label: 'contradict',
    span: { segId: 'seg_002', start: 6, end: 20 },
    score: 0.88,
    reason: '证据说明当地常见的是葡萄，而非苹果'
  },
  {
    text: '游客需要提前预约才能进入吐鲁番。',
    label: 'unsupported',
    span: { segId: 'seg_003', start: 0, end: 4 },
    score: 0.35,
    reason: '证据只提到气温，没有预约信息'
  }
]

const metrics = (): MetricRow[] => [
  { system: 'B0', metric: 'EM', value: 0.21 },
  { system: 'B0', metric: 'F1', value: 0.36 },
  { system: 'B0', metric: '幻觉率', value: 0.41 },
  { system: 'B0', metric: 'Recall@5', value: 0.58 },
  { system: 'B0', metric: 'NDCG@5', value: 0.53 },
  { system: 'B0', metric: '误拒率', value: 0.08 },
  { system: 'B0', metric: 'P95延迟', value: 8600 },
  { system: 'B1', metric: 'EM', value: 0.33 },
  { system: 'B1', metric: 'F1', value: 0.49 },
  { system: 'B1', metric: '幻觉率', value: 0.27 },
  { system: 'B1', metric: 'Recall@5', value: 0.71 },
  { system: 'B1', metric: 'NDCG@5', value: 0.64 },
  { system: 'B1', metric: '误拒率', value: 0.12 },
  { system: 'B1', metric: 'P95延迟', value: 7100 },
  { system: 'B2', metric: 'EM', value: 0.41 },
  { system: 'B2', metric: 'F1', value: 0.57 },
  { system: 'B2', metric: '幻觉率', value: 0.18 },
  { system: 'B2', metric: 'Recall@5', value: 0.79 },
  { system: 'B2', metric: 'NDCG@5', value: 0.73 },
  { system: 'B2', metric: '误拒率', value: 0.1 },
  { system: 'B2', metric: 'P95延迟', value: 7600 },
  { system: 'ours', metric: 'EM', value: 0.52 },
  { system: 'ours', metric: 'F1', value: 0.68 },
  { system: 'ours', metric: '幻觉率', value: 0.09 },
  { system: 'ours', metric: 'Recall@5', value: 0.86 },
  { system: 'ours', metric: 'NDCG@5', value: 0.82 },
  { system: 'ours', metric: '误拒率', value: 0.07 },
  { system: 'ours', metric: 'P95延迟', value: 6500 }
]

function buildAnswer(): string {
  return [
    '吐鲁番的主要气候特点是夏季非常炎热，白天气温常超过 40 摄氏度。[{1}]',
    '当地最具代表性的农产品是葡萄，尤其以无核白葡萄闻名。[{2}]',
    '至于是否需要提前预约入园，现有证据没有明确说明，建议进一步核实。[{3}]'
  ].join(' ')
}

function askMock(req: AskRequest): ApiResponse<AskResponse> {
  const abstained = req.q.includes('预约') && req.system === 'B0'
  return ok({
    answer: abstained ? '现有证据不足以可靠回答该问题，系统选择弃权。' : buildAnswer(),
    citations: ['①', '②', '③'],
    evidence,
    claims: abstained ? [] : claims,
    confidence: abstained ? 0.32 : 0.87,
    abstained,
    degraded: false,
    latencyMs: 3120,
    progress: {
      stage: 'done',
      percent: 100,
      stages: [
        { key: 'retrieve', label: '检索', status: 'done' },
        { key: 'rerank', label: '重排', status: 'done' },
        { key: 'generate', label: '生成', status: 'done' },
        { key: 'check', label: '校验', status: 'done' }
      ]
    }
  })
}

const configMock: AppConfig = {
  topK: 20,
  bm25Weight: 0.4,
  vectorWeight: 0.6,
  rerankThreshold: 0.45,
  keepN: 5,
  model: 'low-res-demo',
  maxTokens: 512,
  temperature: 0.3,
  supportRatioMin: 0.5,
  confidenceMin: 0.45,
  maxRepairRounds: 2,
  checkEnabled: true
}

const statsMock: StatsItem = {
  segmentCount: 1268,
  questionCount: 120,
  avgLatencyMs: 3240,
  abstainRate: 0.06
}

function compareMock(setId: string): ApiResponse<CompareDataset> {
  const systems: SystemKey[] = ['B1', 'ours']
  const questions: QuestionDetail[] = [
    {
      qid: 'q001',
      question: '吐鲁番的气候有什么特点？',
      system: 'ours',
      answer: buildAnswer(),
      evidence,
      claims,
      metrics: metrics(),
      abstained: false,
      latencyMs: 3010
    },
    {
      qid: 'q002',
      question: '吐鲁番有什么特色农产品？',
      system: 'ours',
      answer: '吐鲁番最具代表性的农产品是葡萄，尤其以无核白葡萄闻名。',
      evidence: evidence.slice(1, 3),
      claims: claims.slice(0, 2),
      metrics: metrics(),
      abstained: false,
      latencyMs: 2680
    }
  ]
  const expanded = questions.flatMap(question => [
    { ...question, system: 'ours' as SystemKey },
    { ...question, system: 'B1' as SystemKey, answer: '吐鲁番夏天很热，当地水果也比较多。', claims: claims.slice(0, 1), metrics: metrics(), latencyMs: 2400 }
  ])
  return ok({ setId, questionCount: expanded.length, metrics: metrics(), questions: expanded })
}

const historyMock: HistoryItem[] = [
  {
    id: 'h001',
    q: '吐鲁番的气候有什么特点？',
    lang: 'zh',
    system: 'ours',
    answer: buildAnswer(),
    confidence: 0.87,
    abstained: false,
    ts: '2026-12-06 10:20',
    latencyMs: 3120,
    evidence,
    claims
  },
  {
    id: 'h002',
    q: '游客进入吐鲁番是否需要提前预约？',
    lang: 'zh',
    system: 'B0',
    answer: '现有证据不足以可靠回答该问题，系统选择弃权。',
    confidence: 0.32,
    abstained: true,
    ts: '2026-12-06 09:58',
    latencyMs: 1400,
    evidence,
    claims: []
  }
]

export const mockApi = {
  ask: (req: AskRequest) => delay(askMock(req), 900),
  getConfig: () => delay(ok(configMock)),
  updateConfig: (config: AppConfig) => delay(ok(config)),
  getStats: () => delay(ok(statsMock)),
  importKB: () => delay(ok<KBImportResult>({ added: 128, skipped: 3, file: 'turpan_corpus.jsonl', warnings: [{ line: 24, message: '目标语字段为空，已跳过' }, { line: 88, message: '重复段落 hash，已跳过' }] }), 1200),
  reindex: () => delay(ok<ReindexResult>({ status: 'completed', segmentCount: 1268, durationMs: 1840 }), 1200),
  startEval: (setId: string) => delay(ok<EvalProgress>({ runId: `run_${Date.now()}`, setId, progress: 100, metrics: metrics() }), 800),
  getEvalProgress: (runId: string) => delay(ok<EvalProgress>({ runId, setId: 'eval30', progress: 100, metrics: metrics() }), 300),
  getCompare: (setId: string) => delay(compareMock(setId)),
  getHistory: () => delay(ok(historyMock))
}

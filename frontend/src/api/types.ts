export interface ApiResponse<T> {
  code: number
  msg: string
  data: T
}

export type ClaimLabel = 'support' | 'contradict' | 'unsupported' | 'pending'
export type SystemKey = 'B0' | 'B1' | 'B2' | 'ours'

export interface ProgressStage {
  key: string
  label: string
  status: 'pending' | 'running' | 'done' | 'degraded'
}

export interface EvidenceItem {
  segId: string
  docId: string
  lang: string
  text: string
  translation: string
  score: number
  rank: number
}

export interface ClaimSpan {
  segId: string
  start: number
  end: number
}

export interface ClaimItem {
  id?: string
  text: string
  label: ClaimLabel
  span: ClaimSpan
  score: number
  reason?: string | null
}

export interface AppConfig {
  topK: number
  bm25Weight: number
  vectorWeight: number
  rerankThreshold: number
  keepN: number
  model: string
  maxTokens: number
  temperature: number
  supportRatioMin: number
  confidenceMin: number
  maxRepairRounds: number
  checkEnabled: boolean
  rerankEnabled: boolean
  timeoutSeconds: number
  supportThreshold?: number
  contradictSimilarity?: number
  weightChar?: number
  weightSemantic?: number
  weightAnchor?: number
  maxClaimLength?: number
  evidenceTopK?: number
  targetSupportRatio?: number
}

export interface StatsItem {
  segmentCount: number
  documents: number
  questionCount: number
  avgLatencyMs: number
  abstainRate: number
  recent24hQuestions: number
  lastIndexTime: string
  mockMode: boolean
}

export interface AskRequest {
  q: string
  lang: string
  system: SystemKey
  config?: Partial<AppConfig>
}

export interface AskProgress {
  stage: string
  percent: number
  stages: ProgressStage[]
}

export interface AskResponse {
  answer: string
  citations: string[]
  evidence: EvidenceItem[]
  claims: ClaimItem[]
  confidence: number
  abstained: boolean
  degraded?: boolean
  latencyMs?: number
  abstainReason?: string | null
  progress?: AskProgress
}

export interface KBWarning {
  line: number
  message: string
}

export interface KBImportResult {
  added: number
  skipped: number
  // 段落数与块数：看板按段落统计，导入提示按块统计，两者分开显示避免数字打架
  segments?: number
  chunks?: number
  warnings: KBWarning[]
  file?: string
}

export interface ReindexResult {
  status: string
  segmentCount: number
  durationMs: number
}

export interface MetricRow {
  system: SystemKey
  metric: string
  value: number
}

export interface EvalProgress {
  runId: string
  setId: string
  progress: number
  metrics: MetricRow[]
  status: 'running' | 'done' | 'failed'
  stage: string
  done: number
  total: number
  error: string
}

export interface QuestionDetail {
  qid: string
  question: string
  system: SystemKey
  answer: string
  evidence: EvidenceItem[]
  claims: ClaimItem[]
  metrics: MetricRow[]
  abstained: boolean
  latencyMs: number
}

export interface CompareDataset {
  setId: string
  questionCount: number
  metrics: MetricRow[]
  questions: QuestionDetail[]
}

export interface HistoryItem {
  id: string
  q: string
  lang: string
  system: SystemKey
  answer: string
  confidence: number
  abstained: boolean
  ts: string
  latencyMs: number
  evidence: EvidenceItem[]
  claims: ClaimItem[]
}

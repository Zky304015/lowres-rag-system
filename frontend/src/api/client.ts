import axios, { type AxiosRequestConfig } from 'axios'
import { mockApi } from './mock'
import type {
  ApiResponse,
  AppConfig,
  AskRequest,
  AskResponse,
  CompareDataset,
  EvalProgress,
  HistoryItem,
  KBImportResult,
  ReindexResult,
  StatsItem,
  SystemKey
} from './types'

export const useMock = import.meta.env.VITE_USE_MOCK === 'true'

const baseURL = import.meta.env.VITE_API_BASE_URL || ''
const http = axios.create({ baseURL, timeout: 65000 })

http.interceptors.response.use(
  response => {
    const body = response.data as ApiResponse<unknown>
    if (!body || body.code !== 0) {
      throw new ApiError(body?.code ?? 9999, body?.msg || '接口返回异常')
    }
    return body.data
  },
  error => {
    if (error?.name === 'CanceledError' || error?.code === 'ERR_CANCELED') throw error
    const body = error?.response?.data as ApiResponse<unknown> | undefined
    throw new ApiError(body?.code ?? 9999, body?.msg || error?.message || '网络请求失败，请检查网关是否启动')
  }
)

export class ApiError extends Error {
  constructor(
    public code: number,
    message: string
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

async function request<T>(config: AxiosRequestConfig, fallback: () => Promise<ApiResponse<T>>): Promise<T> {
  if (useMock) {
    const body = await fallback()
    if (body.code !== 0) throw new ApiError(body.code, body.msg)
    return body.data
  }
  return http.request<unknown, T>(config)
}

export function getErrorMessage(error: unknown, fallback = '操作失败，请稍后重试。'): string {
  if (error instanceof ApiError) return `${error.message}（错误码 ${error.code}）`
  if (error instanceof Error && error.message) return error.message
  return fallback
}

export const api = {
  ask(req: AskRequest, signal?: AbortSignal) {
    return request<AskResponse>({ method: 'POST', url: '/api/ask', data: req, signal }, () => mockApi.ask(req))
  },
  getConfig() {
    return request<AppConfig>({ method: 'GET', url: '/api/config' }, mockApi.getConfig)
  },
  updateConfig(config: AppConfig) {
    return request<AppConfig>({ method: 'PUT', url: '/api/config', data: config }, () => mockApi.updateConfig(config))
  },
  resetConfig() {
    return request<AppConfig>({ method: 'POST', url: '/api/config/reset' }, mockApi.resetConfig)
  },
  getStats() {
    return request<StatsItem>({ method: 'GET', url: '/api/stats' }, mockApi.getStats)
  },
  importKB(file: File, lang: string, onProgress?: (percent: number) => void) {
    const form = new FormData()
    form.append('file', file)
    return request<KBImportResult>({
      method: 'POST',
      url: `/api/kb/import?lang=${encodeURIComponent(lang)}`,
      data: form,
      onUploadProgress: event => {
        if (event.total) onProgress?.(Math.round((event.loaded / event.total) * 100))
      }
    }, async () => {
      onProgress?.(20)
      const result = await mockApi.importKB(file)
      onProgress?.(100)
      return result
    })
  },
  reindexKB() {
    return request<ReindexResult>({ method: 'POST', url: '/api/kb/reindex' }, mockApi.reindex)
  },
  startEval(setId: string, systems: SystemKey[]) {
    return request<EvalProgress>({ method: 'POST', url: '/api/eval', data: { setId, systems } }, () => mockApi.startEval(setId, systems))
  },
  getEvalProgress(runId: string) {
    return request<EvalProgress>({ method: 'GET', url: `/api/eval/${runId}` }, () => mockApi.getEvalProgress(runId))
  },
  getCompare(setId: string) {
    return request<CompareDataset>({ method: 'GET', url: `/api/compare?setId=${encodeURIComponent(setId)}` }, () => mockApi.getCompare(setId))
  },
  getHistory(limit = 50) {
    return request<HistoryItem[]>({ method: 'GET', url: `/api/history?limit=${limit}` }, () => mockApi.getHistory(limit))
  }
}

export function formatPercent(value: number): string {
  if (!Number.isFinite(value)) return '-'
  if (value <= 1) return `${(value * 100).toFixed(1)}%`
  return `${value.toFixed(1)}%`
}

export function formatMetric(value: number, metric: string): string {
  return metric === 'P95延迟' ? `${Math.round(value)} ms` : formatPercent(value)
}

export function systemLabel(system: SystemKey): string {
  return { B0: 'B0 原生 LLM', B1: 'B1 单语 RAG', B2: 'B2 普通双语 RAG', ours: 'Ours 对比约束' }[system]
}

<script setup lang="ts">
import * as echarts from 'echarts/core'
import { BarChart, RadarChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { api, formatMetric, getErrorMessage, systemLabel, useMock } from '../api/client'
import type { ClaimItem, ClaimLabel, CompareDataset, EvalProgress, QuestionDetail, SystemKey } from '../api/types'
import ClaimTag from '../components/ClaimTag.vue'
import EvidencePanel from '../components/EvidencePanel.vue'
import EvalRunnerPanel from '../components/EvalRunnerPanel.vue'

echarts.use([BarChart, RadarChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

const allSystems: SystemKey[] = ['B0', 'B1', 'B2', 'ours']
const setId = ref('default')
const systems = ref<SystemKey[]>([...allSystems])
const leftSystem = ref<SystemKey>('B1')
const rightSystem = ref<SystemKey>('ours')
const dataset = ref<CompareDataset | null>(null)
const progress = ref<EvalProgress | null>(null)
const pageLoading = ref(false)
const evalLoading = ref(false)
const error = ref('')
const selectedQid = ref('')
const activeSegId = ref('')
const selectedMetric = ref('幻觉率')
const resultFilter = ref('')
const resultSystem = ref<'all' | SystemKey>('all')
const resultLabel = ref<'all' | ClaimLabel>('all')
const sortAscending = ref(true)

const metricNames = ['EM', 'F1', '要点覆盖率', '幻觉率', 'Recall@5', 'NDCG@5', '误拒率', 'P95延迟']
const headlineNames = ['EM', '幻觉率', 'Recall@5', '误拒率']
const barRef = ref<HTMLElement | null>(null)
const radarRef = ref<HTMLElement | null>(null)
const leftAnswerRef = ref<HTMLElement | null>(null)
const rightAnswerRef = ref<HTMLElement | null>(null)
let barChart: echarts.ECharts | null = null
let radarChart: echarts.ECharts | null = null
let pollTimer: number | undefined
let disposed = false
let syncingScroll = false

const systemColors: Record<SystemKey, string> = {
  B0: '#64748b',
  B1: '#2563eb',
  B2: '#b45309',
  ours: '#16803a'
}

const tableRows = computed(() =>
  metricNames.map(metric => ({
    metric,
    values: systems.value.map(system => ({
      system,
      value: metricValue(system, metric)
    }))
  }))
)

const headlineMetrics = computed(() => headlineNames.map(metric => ({
  metric,
  value: metricValue('ours', metric)
})))

const questionOptions = computed(() => {
  const questions = new Map<string, { qid: string; question: string }>()
  dataset.value?.questions.forEach(item => {
    if (!questions.has(item.qid)) questions.set(item.qid, { qid: item.qid, question: item.question })
  })
  return [...questions.values()]
})

const filteredQuestionRows = computed(() => {
  const keyword = resultFilter.value.trim().toLowerCase()
  return [...(dataset.value?.questions || [])]
    .filter(item => !keyword || `${item.qid} ${item.question}`.toLowerCase().includes(keyword))
    .filter(item => resultSystem.value === 'all' || item.system === resultSystem.value)
    .filter(item => resultLabel.value === 'all' || item.claims.some(claim => claim.label === resultLabel.value))
    .sort((a, b) => {
      const result = a.qid.localeCompare(b.qid) || a.system.localeCompare(b.system)
      return sortAscending.value ? result : -result
    })
})

function metricValue(system: SystemKey, metric: string): number {
  return dataset.value?.metrics.find(item => item.system === system && item.metric === metric)?.value ?? 0
}

function questionFor(system: SystemKey): QuestionDetail | undefined {
  return dataset.value?.questions.find(item => item.qid === selectedQid.value && item.system === system)
}

function otherSystem(system: SystemKey): SystemKey {
  return system === leftSystem.value ? rightSystem.value : leftSystem.value
}

function answerSentences(system: SystemKey): string[] {
  return questionFor(system)?.answer.match(/[^。！？!?]+[。！？!?]?/g) || []
}

function isDifferentSentence(sentence: string, system: SystemKey): boolean {
  const otherAnswer = questionFor(otherSystem(system))?.answer || ''
  return Boolean(otherAnswer && !otherAnswer.includes(sentence.trim()))
}

function isDifferentClaim(claim: ClaimItem, system: SystemKey): boolean {
  const otherClaims = questionFor(otherSystem(system))?.claims || []
  return otherClaims.find(item => item.text === claim.text)?.label !== claim.label
}

function resizeCharts() {
  barChart?.resize()
  radarChart?.resize()
}

async function drawCharts() {
  await nextTick()
  if (!dataset.value || !barRef.value || !radarRef.value) return
  if (barChart?.getDom() !== barRef.value) {
    barChart?.dispose()
    barChart = echarts.init(barRef.value)
  }
  if (radarChart?.getDom() !== radarRef.value) {
    radarChart?.dispose()
    radarChart = echarts.init(radarRef.value)
  }
  const isLatency = selectedMetric.value === 'P95延迟'
  barChart.setOption({
    tooltip: {
      trigger: 'axis',
      formatter: (params: Array<{ name: string; value: number }>) => {
        const item = params[0]
        return item ? `${item.name}<br/>${formatMetric(item.value, selectedMetric.value)}` : ''
      }
    },
    grid: { left: 58, right: 20, bottom: 70, top: 30 },
    xAxis: { type: 'category', data: systems.value.map(systemLabel), axisLabel: { interval: 0, rotate: 18 } },
    yAxis: {
      type: 'value',
      min: 0,
      max: isLatency ? undefined : 1,
      axisLabel: { formatter: (value: number) => isLatency ? `${value}ms` : `${value * 100}%` }
    },
    series: [{
      name: selectedMetric.value,
      type: 'bar',
      barMaxWidth: 54,
      data: systems.value.map(system => ({ value: metricValue(system, selectedMetric.value), itemStyle: { color: systemColors[system] } }))
    }]
  }, true)

  const radarIndicators = metricNames.map(metric => {
    const values = systems.value.map(system => metricValue(system, metric))
    return { name: metric, max: metric === 'P95延迟' ? Math.max(...values, 1) * 1.1 : 1 }
  })
  radarChart.setOption({
    tooltip: {},
    legend: { top: 0 },
    radar: { indicator: radarIndicators, radius: '62%', center: ['50%', '56%'] },
    series: [{
      type: 'radar',
      data: systems.value.map(system => ({
        name: systemLabel(system),
        value: metricNames.map(metric => metricValue(system, metric)),
        areaStyle: { opacity: 0.1 },
        lineStyle: { color: systemColors[system] },
        itemStyle: { color: systemColors[system] }
      }))
    }]
  }, true)
}

async function loadData() {
  pageLoading.value = true
  error.value = ''
  try {
    dataset.value = await api.getCompare(setId.value)
    if (!questionOptions.value.some(item => item.qid === selectedQid.value)) {
      selectedQid.value = questionOptions.value[0]?.qid || ''
    }
    await drawCharts()
  } catch (err) {
    dataset.value = null
    error.value = getErrorMessage(err, '对比结果加载失败。')
  } finally {
    pageLoading.value = false
  }
}

async function pollEval(runId: string) {
  if (disposed) return
  try {
    progress.value = await api.getEvalProgress(runId)
    if (disposed) return
    if (progress.value.status === 'done') {
      await loadData()
      evalLoading.value = false
    } else if (progress.value.status === 'failed') {
      error.value = progress.value.error || '评测失败，请重试。'
      evalLoading.value = false
    } else {
      pollTimer = window.setTimeout(() => void pollEval(runId), 600)
    }
  } catch (err) {
    error.value = getErrorMessage(err, '评测进度获取失败。')
    evalLoading.value = false
  }
}

async function startEval() {
  if (evalLoading.value || !systems.value.length) return
  window.clearTimeout(pollTimer)
  evalLoading.value = true
  error.value = ''
  progress.value = null
  try {
    progress.value = await api.startEval(setId.value, systems.value)
    if (progress.value.status === 'done') {
      await loadData()
      evalLoading.value = false
    } else if (progress.value.status === 'failed') {
      error.value = progress.value.error || '评测启动失败。'
      evalLoading.value = false
    } else {
      pollTimer = window.setTimeout(() => void pollEval(progress.value!.runId), 400)
    }
  } catch (err) {
    error.value = getErrorMessage(err, '评测启动失败。')
    evalLoading.value = false
  }
}

function syncScroll(source: 'left' | 'right') {
  if (syncingScroll) return
  const sourceElement = source === 'left' ? leftAnswerRef.value : rightAnswerRef.value
  const targetElement = source === 'left' ? rightAnswerRef.value : leftAnswerRef.value
  if (!sourceElement || !targetElement) return
  syncingScroll = true
  const sourceRange = Math.max(1, sourceElement.scrollHeight - sourceElement.clientHeight)
  const targetRange = Math.max(0, targetElement.scrollHeight - targetElement.clientHeight)
  targetElement.scrollTop = (sourceElement.scrollTop / sourceRange) * targetRange
  requestAnimationFrame(() => { syncingScroll = false })
}

function focusClaim(claim: ClaimItem) {
  if (claim.span.segId) activeSegId.value = claim.span.segId
}

function timestamp(): string {
  return new Date().toISOString().replace(/[:.]/g, '-')
}

function downloadUrl(url: string, filename: string) {
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
}

function csvCell(value: string | number | boolean): string {
  return `"${String(value).replace(/"/g, '""')}"`
}

function exportCsv() {
  if (!dataset.value) return
  const header = ['类型', '评测集', '题号', '问题', '系统', '指标', '数值', '答案', '是否弃权', '耗时(ms)', '断言标签']
  const metricRows = dataset.value.metrics.map(row => ['指标', dataset.value!.setId, '', '', row.system, row.metric, row.value, '', '', '', ''])
  const questionRows = dataset.value.questions.map(item => [
    '逐题', dataset.value!.setId, item.qid, item.question, item.system, '', '', item.answer, item.abstained, item.latencyMs,
    item.claims.map(claim => `${claim.text}[${claim.label}]`).join(' | ')
  ])
  const csv = '\ufeff' + [header, ...metricRows, ...questionRows].map(row => row.map(csvCell).join(',')).join('\r\n')
  const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8' }))
  downloadUrl(url, `compare-${dataset.value.setId}-${timestamp()}.csv`)
  URL.revokeObjectURL(url)
}

function exportChartPng(kind: 'bar' | 'radar') {
  const chart = kind === 'bar' ? barChart : radarChart
  if (!chart || !dataset.value) return
  const url = chart.getDataURL({ type: 'png', pixelRatio: 2, backgroundColor: '#fff' })
  downloadUrl(url, `compare-${kind}-${dataset.value.setId}-${timestamp()}.png`)
}

watch([dataset, systems, selectedMetric, pageLoading], () => void drawCharts(), { deep: true })
watch(setId, () => {
  if (!evalLoading.value) void loadData()
})
watch([selectedQid, rightSystem], () => { activeSegId.value = '' })

onMounted(async () => {
  await loadData()
  window.addEventListener('resize', resizeCharts)
})
onBeforeUnmount(() => {
  disposed = true
  window.clearTimeout(pollTimer)
  window.removeEventListener('resize', resizeCharts)
  barChart?.dispose()
  radarChart?.dispose()
})
</script>

<template>
  <section>
    <h2 class="page-title">对比视图</h2>
    <p v-if="useMock" class="demo-banner">当前使用前端 mock，评测与导出可直接演示。</p>
    <EvalRunnerPanel
      v-model:set-id="setId"
      v-model:systems="systems"
      :loading="evalLoading"
      :progress="progress"
      @start="startEval"
    />

    <div v-if="error" class="card error-card" role="alert">
      <p>{{ error }}</p>
      <button class="btn" @click="loadData">重新加载</button>
    </div>
    <div v-if="pageLoading" class="card">正在加载对比结果…</div>
    <div v-else-if="dataset && !dataset.metrics.length" class="card">
      <h3>暂无已完成评测</h3>
      <p class="muted">请选择数据集与系统并发起评测，完成后结果会自动刷新。</p>
    </div>

    <template v-else-if="dataset">
      <div class="card export-actions">
        <strong>结果导出</strong>
        <button class="btn" @click="exportCsv">导出 CSV</button>
        <button class="btn" @click="exportChartPng('bar')">导出柱状图 PNG</button>
        <button class="btn" @click="exportChartPng('radar')">导出雷达图 PNG</button>
      </div>

      <div class="grid metric-cards">
        <div v-for="item in headlineMetrics" :key="item.metric" class="card metric-card">
          <span>Ours · {{ item.metric }}</span>
          <strong>{{ formatMetric(item.value, item.metric) }}</strong>
        </div>
      </div>

      <div class="grid chart-grid">
        <div class="card">
          <div class="chart-head">
            <h3>四系统单指标对比</h3>
            <select v-model="selectedMetric" class="select metric-select" aria-label="选择柱状图指标">
              <option v-for="metric in metricNames" :key="metric" :value="metric">{{ metric }}</option>
            </select>
          </div>
          <div ref="barRef" class="chart"></div>
        </div>
        <div class="card"><h3>八指标雷达</h3><div ref="radarRef" class="chart"></div></div>
      </div>

      <div class="card">
        <div class="compare-head">
          <h3>同题双系统对比</h3>
          <div class="system-selectors">
            <label>左侧系统<select v-model="leftSystem" class="select"><option v-for="system in allSystems" :key="system" :value="system">{{ systemLabel(system) }}</option></select></label>
            <label>右侧系统<select v-model="rightSystem" class="select"><option v-for="system in allSystems" :key="system" :value="system">{{ systemLabel(system) }}</option></select></label>
          </div>
        </div>
        <div class="question-tabs">
          <button
            v-for="question in questionOptions"
            :key="question.qid"
            class="btn"
            :class="{ active: question.qid === selectedQid }"
            @click="selectedQid = question.qid"
          >
            {{ question.qid }}：{{ question.question }}
          </button>
        </div>
        <div class="grid compare-columns">
          <div v-for="system in [leftSystem, rightSystem]" :key="system" class="answer-column">
            <h4>{{ systemLabel(system) }}</h4>
            <p v-if="questionFor(system)?.abstained" class="abstain-label">本题已弃权</p>
            <div
              :ref="element => { if (system === leftSystem) leftAnswerRef = element as HTMLElement; else rightAnswerRef = element as HTMLElement }"
              class="answer-scroll"
              @scroll="syncScroll(system === leftSystem ? 'left' : 'right')"
            >
              <p v-if="questionFor(system)">
                <span
                  v-for="(sentence, index) in answerSentences(system)"
                  :key="index"
                  :class="{ 'different-sentence': isDifferentSentence(sentence, system) }"
                >{{ sentence }}</span>
              </p>
              <p v-else class="muted">暂无该系统的逐题结果。</p>
            </div>
            <p v-if="questionFor(system)" class="muted">耗时 {{ questionFor(system)!.latencyMs }} ms</p>
            <div v-if="questionFor(system)" class="claim-list">
              <button
                v-for="claim in questionFor(system)!.claims"
                :key="claim.id || claim.text"
                class="compare-claim"
                :class="{ 'different-claim': isDifferentClaim(claim, system) }"
                @click="focusClaim(claim)"
              >
                <ClaimTag :label="claim.label" :score="claim.score" />
                <span>{{ claim.text }}</span>
              </button>
            </div>
          </div>
        </div>
        <EvidencePanel
          v-if="questionFor(rightSystem)"
          :evidence="questionFor(rightSystem)!.evidence"
          :active-seg-id="activeSegId"
          @select="activeSegId = $event"
        />
      </div>

      <div class="card">
        <h3>逐题结果筛选</h3>
        <div class="form-row result-filters">
          <input v-model="resultFilter" class="input grow" placeholder="按题号或问题搜索" aria-label="按题号或问题搜索" />
          <select v-model="resultSystem" class="select" aria-label="按系统筛选"><option value="all">全部系统</option><option v-for="system in allSystems" :key="system" :value="system">{{ systemLabel(system) }}</option></select>
          <select v-model="resultLabel" class="select" aria-label="按标签筛选"><option value="all">全部标签</option><option value="support">有据</option><option value="contradict">冲突</option><option value="unsupported">无据</option><option value="pending">待校验</option></select>
          <button class="btn" @click="sortAscending = !sortAscending">{{ sortAscending ? '题号升序' : '题号降序' }}</button>
        </div>
        <div class="table-scroll">
          <table class="metric-table">
            <thead><tr><th>题号</th><th>问题</th><th>系统</th><th>答案</th><th>标签</th><th>耗时</th></tr></thead>
            <tbody>
              <tr v-for="item in filteredQuestionRows" :key="`${item.qid}-${item.system}`">
                <td><button class="link-button" @click="selectedQid = item.qid">{{ item.qid }}</button></td>
                <td>{{ item.question }}</td><td>{{ systemLabel(item.system) }}</td><td class="answer-cell">{{ item.answer }}</td>
                <td><ClaimTag v-for="claim in item.claims" :key="claim.id || claim.text" :label="claim.label" /></td>
                <td>{{ item.latencyMs }} ms</td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="!filteredQuestionRows.length" class="muted">没有符合筛选条件的逐题结果。</p>
      </div>

      <div class="card">
        <h3>四系统 × 八指标汇总表</h3>
        <div class="table-scroll">
          <table class="metric-table">
            <thead><tr><th>指标</th><th v-for="system in systems" :key="system">{{ systemLabel(system) }}</th></tr></thead>
            <tbody>
              <tr v-for="row in tableRows" :key="row.metric">
                <td>{{ row.metric }}</td>
                <td v-for="cell in row.values" :key="cell.system">{{ formatMetric(cell.value, row.metric) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.demo-banner { padding: 10px 12px; border-radius: 8px; background: var(--color-primary-soft); }
.error-card { border-color: var(--color-contradict); margin-top: 12px; }
.export-actions { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin-top: 16px; }
.metric-cards { grid-template-columns: repeat(4, 1fr); margin-top: 16px; }
.metric-card { display: flex; flex-direction: column; gap: 8px; }
.metric-card strong { font-size: 24px; }
.chart-grid { grid-template-columns: 1.25fr 1fr; margin-top: 16px; }
.chart-head, .compare-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.chart { width: 100%; height: 320px; }
.metric-select { max-width: 160px; }
.compare-head { margin-bottom: 12px; }
.system-selectors { display: flex; gap: 10px; flex-wrap: wrap; }
.system-selectors label { display: flex; align-items: center; gap: 6px; }
.question-tabs { display: flex; gap: 8px; flex-wrap: wrap; margin: 12px 0; }
.question-tabs .active { background: var(--color-primary); border-color: var(--color-primary); color: #fff; }
.compare-columns { grid-template-columns: 1fr 1fr; }
.answer-column { min-width: 0; }
.answer-scroll { max-height: 260px; overflow: auto; border: 1px solid var(--color-border); border-radius: 8px; padding: 12px; line-height: 1.8; }
.different-sentence { text-decoration: underline; text-decoration-color: var(--color-primary); text-decoration-thickness: 2px; text-underline-offset: 3px; }
.claim-list { display: flex; flex-direction: column; gap: 6px; margin-top: 10px; }
.compare-claim { display: flex; align-items: flex-start; gap: 8px; flex-wrap: wrap; border: 1px solid transparent; border-radius: 8px; background: transparent; padding: 6px; text-align: left; }
.different-claim { background: var(--color-primary-soft); border-color: var(--color-primary); }
.abstain-label { color: var(--color-unsupported-on); background: var(--color-abstain); padding: 6px 8px; border-radius: 6px; }
.result-filters { margin-bottom: 12px; }
.result-filters .grow { flex: 1; min-width: 220px; }
.table-scroll { overflow-x: auto; }
.metric-table { width: 100%; border-collapse: collapse; }
.metric-table th, .metric-table td { border: 1px solid var(--color-border); padding: 8px; text-align: left; vertical-align: top; }
.answer-cell { max-width: 320px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.link-button { border: 0; background: transparent; color: var(--color-primary); padding: 0; text-decoration: underline; }
@media (max-width: 1280px) { .chart-grid, .compare-columns { grid-template-columns: 1fr; } .metric-cards { grid-template-columns: repeat(2, 1fr); } }
@media (max-width: 700px) { .metric-cards { grid-template-columns: 1fr; } }
</style>

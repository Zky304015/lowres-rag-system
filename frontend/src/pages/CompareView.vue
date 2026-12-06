<script setup lang="ts">
import * as echarts from 'echarts'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { api, formatPercent, systemLabel } from '../api/client'
import type { CompareDataset, EvalProgress, QuestionDetail, SystemKey } from '../api/types'
import ClaimTag from '../components/ClaimTag.vue'
import EvidencePanel from '../components/EvidencePanel.vue'
import EvalRunnerPanel from '../components/EvalRunnerPanel.vue'

const setId = ref('eval30')
const systems = ref<SystemKey[]>(['B0', 'B1', 'B2', 'ours'])
const leftSystem = ref<SystemKey>('B1')
const rightSystem = ref<SystemKey>('ours')
const dataset = ref<CompareDataset | null>(null)
const progress = ref<EvalProgress | null>(null)
const loading = ref(false)
const selectedQid = ref('')
const activeSegId = ref('')

const metricNames = ['EM', 'F1', '幻觉率', 'Recall@5', 'NDCG@5', '误拒率']
const barRef = ref<HTMLElement | null>(null)
const radarRef = ref<HTMLElement | null>(null)
let barChart: echarts.ECharts | null = null
let radarChart: echarts.ECharts | null = null

const systemColors: Record<SystemKey, string> = {
  B0: '#94a3b8',
  B1: '#60a5fa',
  B2: '#f59e0b',
  ours: '#16a34a'
}

const tableRows = computed(() =>
  metricNames.map(metric => ({
    metric,
    values: systems.value.map(system => ({
      system,
      value: dataset.value?.metrics.find(item => item.system === system && item.metric === metric)?.value ?? 0
    }))
  }))
)

function questionFor(system: SystemKey): QuestionDetail | undefined {
  return dataset.value?.questions.find(item => item.qid === selectedQid.value && item.system === system)
}

function resizeCharts() {
  barChart?.resize()
  radarChart?.resize()
}

function drawCharts() {
  if (!dataset.value || !barRef.value || !radarRef.value) return
  barChart = barChart || echarts.init(barRef.value)
  radarChart = radarChart || echarts.init(radarRef.value)
  const series = systems.value.map(system => ({
    name: systemLabel(system),
    type: 'bar',
    itemStyle: { color: systemColors[system] },
    data: metricNames.map(metric => dataset.value!.metrics.find(item => item.system === system && item.metric === metric)?.value ?? 0)
  }))
  barChart.setOption({
    tooltip: { trigger: 'axis' },
    legend: { top: 0 },
    grid: { left: 40, right: 20, bottom: 40, top: 50 },
    xAxis: { type: 'category', data: metricNames },
    yAxis: { type: 'value' },
    series
  })
  radarChart.setOption({
    tooltip: {},
    legend: { top: 0 },
    radar: { indicator: metricNames.map(name => ({ name, max: 1 })) },
    series: [
      {
        type: 'radar',
        data: systems.value.map(system => ({
          name: systemLabel(system),
          value: metricNames.map(metric => dataset.value!.metrics.find(item => item.system === system && item.metric === metric)?.value ?? 0),
          areaStyle: { opacity: 0.15 },
          lineStyle: { color: systemColors[system] }
        }))
      }
    ]
  })
}

async function loadData() {
  dataset.value = await api.getCompare(setId.value)
  selectedQid.value = dataset.value.questions[0]?.qid || ''
}

async function startEval() {
  loading.value = true
  progress.value = await api.startEval(setId.value, systems.value)
  await loadData()
  loading.value = false
}

watch(dataset, drawCharts)
onMounted(async () => {
  await loadData()
  window.addEventListener('resize', resizeCharts)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeCharts)
  barChart?.dispose()
  radarChart?.dispose()
})
</script>

<template>
  <section>
    <h2 class="page-title">对比视图</h2>
    <EvalRunnerPanel
      v-model:set-id="setId"
      v-model:systems="systems"
      :loading="loading"
      :progress="progress"
      @start="startEval"
    />

    <div class="grid chart-grid">
      <div class="card"><h3>四系统 × 六项指标</h3><div ref="barRef" class="chart"></div></div>
      <div class="card"><h3>指标雷达</h3><div ref="radarRef" class="chart"></div></div>
    </div>

    <div class="card">
      <h3>逐题对比</h3>
      <div class="question-tabs">
        <button
          v-for="question in dataset?.questions.filter(q => q.system === rightSystem) || []"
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
          <p v-if="questionFor(system)">{{ questionFor(system)!.answer }}</p>
          <p v-else class="muted">暂无该系统的逐题结果。</p>
          <div v-if="questionFor(system)" class="claim-list">
            <ClaimTag v-for="claim in questionFor(system)!.claims" :key="claim.text + system" :label="claim.label" :score="claim.score" />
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
      <h3>指标汇总表</h3>
      <table class="metric-table">
        <thead>
          <tr>
            <th>指标</th>
            <th v-for="system in systems" :key="system">{{ systemLabel(system) }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in tableRows" :key="row.metric">
            <td>{{ row.metric }}</td>
            <td v-for="cell in row.values" :key="cell.system">{{ formatPercent(cell.value) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>

<style scoped>
.chart-grid {
  grid-template-columns: 1.4fr 1fr;
  margin-top: 16px;
}
.chart {
  width: 100%;
  height: 300px;
}
.question-tabs {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin: 12px 0;
}
.question-tabs .active {
  background: var(--color-primary);
  border-color: var(--color-primary);
  color: #fff;
}
.compare-columns {
  grid-template-columns: 1fr 1fr;
}
.claim-list {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.metric-table {
  width: 100%;
  border-collapse: collapse;
}
.metric-table th,
.metric-table td {
  border: 1px solid var(--color-border);
  padding: 8px;
  text-align: left;
}
@media (max-width: 1280px) {
  .chart-grid,
  .compare-columns {
    grid-template-columns: 1fr;
  }
}
</style>

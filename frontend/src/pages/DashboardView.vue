<script setup lang="ts">
import * as echarts from 'echarts'
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { api, formatPercent, systemLabel } from '../api/client'
import type { CompareDataset, StatsItem } from '../api/types'

const stats = ref<StatsItem | null>(null)
const dataset = ref<CompareDataset | null>(null)
const chartRef = ref<HTMLElement | null>(null)
let chart: echarts.ECharts | null = null

function resize() {
  chart?.resize()
}

function drawChart() {
  if (!dataset.value || !chartRef.value) return
  chart = chart || echarts.init(chartRef.value)
  const systems = ['B0', 'B1', 'B2', 'ours'] as const
  chart.setOption({
    tooltip: { trigger: 'axis' },
    legend: { top: 0 },
    grid: { left: 50, right: 20, bottom: 40, top: 50 },
    xAxis: { type: 'category', data: systems.map(systemLabel) },
    yAxis: { type: 'value' },
    series: [
      {
        name: '幻觉率',
        type: 'bar',
        data: systems.map(system => dataset.value!.metrics.find(item => item.system === system && item.metric === '幻觉率')?.value ?? 0)
      },
      {
        name: '误拒率',
        type: 'bar',
        data: systems.map(system => dataset.value!.metrics.find(item => item.system === system && item.metric === '误拒率')?.value ?? 0)
      }
    ]
  })
}

async function load() {
  stats.value = await api.getStats()
  dataset.value = await api.getCompare('eval120')
  drawChart()
}

onMounted(() => {
  load()
  window.addEventListener('resize', resize)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', resize)
  chart?.dispose()
})
</script>

<template>
  <section>
    <h2 class="page-title">运行看板</h2>
    <div class="grid stat-grid">
      <div class="card"><strong>段落数</strong><div>{{ stats?.segmentCount ?? '-' }}</div></div>
      <div class="card"><strong>题数</strong><div>{{ stats?.questionCount ?? '-' }}</div></div>
      <div class="card"><strong>平均延迟</strong><div>{{ stats?.avgLatencyMs ?? '-' }} ms</div></div>
      <div class="card"><strong>弃权率</strong><div>{{ formatPercent(stats?.abstainRate ?? 0) }}</div></div>
    </div>
    <div class="card">
      <h3>各系统幻觉率与误拒率</h3>
      <div ref="chartRef" class="chart"></div>
    </div>
  </section>
</template>

<style scoped>
.stat-grid {
  grid-template-columns: repeat(4, 1fr);
  margin-bottom: 16px;
}
.stat-grid div {
  font-size: 24px;
  margin-top: 8px;
}
.chart {
  width: 100%;
  height: 320px;
}
@media (max-width: 1280px) {
  .stat-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>

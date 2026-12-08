<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, formatPercent, getErrorMessage } from '../api/client'
import type { StatsItem } from '../api/types'

const stats = ref<StatsItem | null>(null)
const loading = ref(false)
const error = ref('')

function formatTime(value?: string): string {
  if (!value) return '尚未建索引'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    stats.value = await api.getStats()
  } catch (err) {
    error.value = getErrorMessage(err, '运行状态加载失败。')
  } finally {
    loading.value = false
  }
}

onMounted(() => void load())
</script>

<template>
  <section>
    <div class="page-head"><h2 class="page-title">运行看板</h2><button class="btn" :disabled="loading" @click="load">{{ loading ? '刷新中…' : '刷新' }}</button></div>
    <p class="muted">本页只展示网关运行态；四系统实验效果请在“对比视图”查看。</p>
    <div v-if="error" class="card error-card" role="alert"><p>{{ error }}</p><button class="btn" @click="load">重试</button></div>
    <div class="grid stat-grid">
      <div class="card"><span>知识库段落数</span><strong>{{ stats?.segmentCount ?? '-' }}</strong></div>
      <div class="card"><span>文档数</span><strong>{{ stats?.documents ?? '-' }}</strong></div>
      <div class="card"><span>评测集题数</span><strong>{{ stats?.questionCount ?? '-' }}</strong></div>
      <div class="card"><span>近 24 小时问答</span><strong>{{ stats?.recent24hQuestions ?? '-' }}</strong></div>
      <div class="card"><span>平均延迟</span><strong>{{ stats ? `${stats.avgLatencyMs} ms` : '-' }}</strong></div>
      <div class="card"><span>弃权率</span><strong>{{ stats ? formatPercent(stats.abstainRate) : '-' }}</strong></div>
      <div class="card wide-card"><span>最近索引时间</span><strong class="time-value">{{ formatTime(stats?.lastIndexTime) }}</strong></div>
      <div class="card wide-card"><span>网关数据模式</span><strong class="time-value">{{ stats ? (stats.mockMode ? '后端 mock / 兜底数据' : '真实模块') : '-' }}</strong></div>
    </div>
    <div v-if="!loading && !stats && !error" class="card empty-state">暂无运行状态。</div>
  </section>
</template>

<style scoped>
.page-head { display: flex; align-items: center; justify-content: space-between; }
.stat-grid { grid-template-columns: repeat(4, 1fr); margin-top: 16px; }
.stat-grid .card { display: flex; flex-direction: column; gap: 10px; }
.stat-grid strong { font-size: 26px; }
.stat-grid .time-value { font-size: 16px; overflow-wrap: anywhere; }
.wide-card { grid-column: span 2; }
.error-card { border-color: var(--color-contradict); }
.empty-state { margin-top: 16px; }
@media (max-width: 1280px) { .stat-grid { grid-template-columns: repeat(2, 1fr); } .wide-card { grid-column: span 1; } }
@media (max-width: 700px) { .stat-grid { grid-template-columns: 1fr; } }
</style>

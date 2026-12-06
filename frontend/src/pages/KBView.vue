<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, formatPercent } from '../api/client'
import type { KBImportResult, ReindexResult, StatsItem } from '../api/types'

const file = ref<File | null>(null)
const lang = ref('ug')
const importLoading = ref(false)
const reindexLoading = ref(false)
const importResult = ref<KBImportResult | null>(null)
const reindexResult = ref<ReindexResult | null>(null)
const stats = ref<StatsItem | null>(null)

async function loadStats() {
  stats.value = await api.getStats()
}

async function onFileChange(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0] || null
}

async function importFile() {
  if (!file.value) return
  importLoading.value = true
  try {
    importResult.value = await api.importKB(file.value, lang.value)
    await loadStats()
  } finally {
    importLoading.value = false
  }
}

async function reindex() {
  reindexLoading.value = true
  try {
    reindexResult.value = await api.reindexKB()
    await loadStats()
  } finally {
    reindexLoading.value = false
  }
}

onMounted(loadStats)
</script>

<template>
  <section>
    <h2 class="page-title">知识库管理</h2>
    <div class="grid stat-grid">
      <div class="card"><strong>段落数</strong><div>{{ stats?.segmentCount ?? '-' }}</div></div>
      <div class="card"><strong>评测题数</strong><div>{{ stats?.questionCount ?? '-' }}</div></div>
      <div class="card"><strong>平均延迟</strong><div>{{ stats?.avgLatencyMs ?? '-' }} ms</div></div>
      <div class="card"><strong>弃权率</strong><div>{{ formatPercent(stats?.abstainRate ?? 0) }}</div></div>
    </div>

    <div class="card">
      <h3>导入语料</h3>
      <div class="form-row">
        <input class="input grow" type="file" @change="onFileChange" />
        <select class="select" v-model="lang">
          <option value="ug">维吾尔语</option>
          <option value="zh">中文</option>
        </select>
        <button class="btn btn-primary" :disabled="importLoading || !file" @click="importFile">
          {{ importLoading ? '导入中...' : '导入' }}
        </button>
      </div>
      <p v-if="importResult" class="muted">文件 {{ importResult.file }}：新增 {{ importResult.added }}，跳过 {{ importResult.skipped }}</p>
      <ul v-if="importResult?.warnings?.length">
        <li v-for="warning in importResult.warnings" :key="warning.line">第 {{ warning.line }} 行：{{ warning.message }}</li>
      </ul>
    </div>

    <div class="card">
      <h3>重建索引</h3>
      <button class="btn" :disabled="reindexLoading" @click="reindex">{{ reindexLoading ? '重建中...' : '重建索引' }}</button>
      <p v-if="reindexResult" class="muted">
        {{ reindexResult.status }} · 段落 {{ reindexResult.segmentCount }} · 耗时 {{ reindexResult.durationMs }} ms
      </p>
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
.grow {
  flex: 1;
}
@media (max-width: 1280px) {
  .stat-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>

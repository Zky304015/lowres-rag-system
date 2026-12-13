<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, formatPercent, getErrorMessage } from '../api/client'
import type { KBImportResult, ReindexResult, StatsItem } from '../api/types'

const file = ref<File | null>(null)
const lang = ref('sw')
const importLoading = ref(false)
const reindexLoading = ref(false)
const statsLoading = ref(false)
const uploadProgress = ref(0)
const importResult = ref<KBImportResult | null>(null)
const reindexResult = ref<ReindexResult | null>(null)
const stats = ref<StatsItem | null>(null)
const error = ref('')
const message = ref('')

async function loadStats() {
  statsLoading.value = true
  try {
    stats.value = await api.getStats()
  } catch (err) {
    error.value = getErrorMessage(err, '统计信息加载失败。')
  } finally {
    statsLoading.value = false
  }
}

function onFileChange(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0] || null
  importResult.value = null
  uploadProgress.value = 0
}

async function importFile() {
  if (!file.value || importLoading.value) return
  importLoading.value = true
  uploadProgress.value = 0
  error.value = ''
  message.value = ''
  try {
    importResult.value = await api.importKB(file.value, lang.value, percent => { uploadProgress.value = percent })
    message.value = '语料导入完成。'
    await loadStats()
  } catch (err) {
    error.value = getErrorMessage(err, '语料导入失败，请检查文件格式后重试。')
  } finally {
    importLoading.value = false
  }
}

async function reindex() {
  if (reindexLoading.value) return
  reindexLoading.value = true
  error.value = ''
  message.value = ''
  try {
    reindexResult.value = await api.reindexKB()
    message.value = '索引重建完成。'
    await loadStats()
  } catch (err) {
    error.value = getErrorMessage(err, '索引重建失败，请稍后重试。')
  } finally {
    reindexLoading.value = false
  }
}

onMounted(() => void loadStats())
</script>

<template>
  <section>
    <div class="page-head"><h2 class="page-title">知识库管理</h2><button class="btn" :disabled="statsLoading" @click="loadStats">刷新统计</button></div>
    <div v-if="error" class="card error-card" role="alert">{{ error }}</div>
    <p v-if="message" class="success-message" aria-live="polite">{{ message }}</p>
    <div class="grid stat-grid">
      <div class="card"><strong>段落数</strong><div>{{ stats?.segmentCount ?? '-' }}</div></div>
      <div class="card"><strong>文档数</strong><div>{{ stats?.documents ?? '-' }}</div></div>
      <div class="card"><strong>评测题数</strong><div>{{ stats?.questionCount ?? '-' }}</div></div>
      <div class="card"><strong>弃权率</strong><div>{{ stats ? formatPercent(stats.abstainRate) : '-' }}</div></div>
    </div>

    <div class="card">
      <h3>导入语料</h3>
      <div class="form-row">
        <input class="input grow" type="file" accept=".jsonl,.json,.csv,.txt" @change="onFileChange" />
        <select class="select lang-select" v-model="lang" aria-label="语料语言">
          <option value="sw">斯瓦希里语</option>
          <option value="am">阿姆哈拉语</option>
          <option value="ug">维吾尔语</option>
          <option value="zh">中文</option>
        </select>
        <button class="btn btn-primary" :disabled="importLoading || !file" @click="importFile">
          {{ importLoading ? '导入中...' : '导入' }}
        </button>
      </div>
      <div v-if="importLoading" class="import-progress" aria-live="polite">
        <div class="progress-bar" role="progressbar" :aria-valuenow="uploadProgress" aria-valuemin="0" aria-valuemax="100"><span :style="{ width: `${uploadProgress}%` }"></span></div>
        <p class="muted">{{ uploadProgress < 100 ? `文件上传中 ${uploadProgress}%` : '文件已上传，服务端正在清洗、去重并入库…' }}</p>
      </div>
      <template v-if="importResult">
        <p class="muted">文件 {{ importResult.file }}：新增索引块 {{ importResult.added }}，跳过 {{ importResult.skipped }}，当前段落 {{ importResult.segments || '—' }}</p>
        <ul v-if="importResult.warnings.length" class="warning-list">
          <li v-for="warning in importResult.warnings" :key="`${warning.line}-${warning.message}`">
            {{ warning.line > 0 ? `第 ${warning.line} 行` : '行号未知' }}：{{ warning.message }}
          </li>
        </ul>
        <p v-else class="muted">无失败行或重复告警。</p>
      </template>
    </div>

    <div class="card reindex-card">
      <h3>重建索引</h3>
      <button class="btn" :disabled="reindexLoading" @click="reindex">{{ reindexLoading ? '重建中...' : '重建索引' }}</button>
      <p v-if="reindexLoading" class="muted">正在重建，完成后会自动刷新统计。</p>
      <p v-if="reindexResult" class="muted">{{ reindexResult.status }} · 段落 {{ reindexResult.segmentCount }} · 耗时 {{ reindexResult.durationMs }} ms</p>
    </div>
    <p class="muted scope-note">按本期成员 5 任务表，本页交付导入、上传进度、重建与统计；段落列表、语言分布和删除需后端补充对应接口，当前不提供伪操作。</p>
  </section>
</template>

<style scoped>
.page-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.stat-grid { grid-template-columns: repeat(4, 1fr); margin-bottom: 16px; }
.stat-grid div div { font-size: 24px; margin-top: 8px; }
.grow { flex: 1; min-width: 220px; }
.lang-select { max-width: 180px; }
.import-progress { margin-top: 14px; }
.warning-list { color: var(--color-unsupported-on); background: var(--color-abstain); border-radius: 8px; padding: 12px 12px 12px 30px; }
.reindex-card, .error-card { margin-top: 16px; }
.error-card { border-color: var(--color-contradict); margin-bottom: 16px; }
.success-message { color: var(--color-support); }
.scope-note { margin-top: 16px; line-height: 1.6; }
@media (max-width: 1280px) { .stat-grid { grid-template-columns: repeat(2, 1fr); } }
@media (max-width: 700px) { .stat-grid { grid-template-columns: 1fr; } }
</style>

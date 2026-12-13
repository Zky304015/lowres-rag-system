<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { api, getErrorMessage } from '../api/client'
import type { AppConfig, AskResponse } from '../api/types'

const defaultConfig: AppConfig = {
  topK: 20,
  bm25Weight: 0.4,
  vectorWeight: 0.6,
  rerankThreshold: 0.45,
  keepN: 5,
  model: '',
  maxTokens: 512,
  temperature: 0.3,
  supportRatioMin: 0.5,
  confidenceMin: 0.45,
  maxRepairRounds: 2,
  checkEnabled: true,
  rerankEnabled: true,
  timeoutSeconds: 10
}

const config = reactive<AppConfig>({ ...defaultConfig })
const message = ref('')
const isError = ref(false)
const loading = ref(false)
const saving = ref(false)
const resetting = ref(false)
const trying = ref(false)
const trialResult = ref<AskResponse | null>(null)

const numericRules: Array<{ key: keyof AppConfig; label: string; min: number; max: number; integer?: boolean }> = [
  { key: 'timeoutSeconds', label: '总超时', min: 1, max: 60, integer: true },
  { key: 'topK', label: 'top-k', min: 5, max: 50, integer: true },
  { key: 'bm25Weight', label: 'BM25 权重', min: 0, max: 1 },
  { key: 'vectorWeight', label: '向量权重', min: 0, max: 1 },
  { key: 'rerankThreshold', label: '重排阈值', min: 0.3, max: 0.9 },
  { key: 'keepN', label: '保留条数', min: 1, max: 5, integer: true },
  { key: 'maxTokens', label: '最大长度', min: 64, max: 4096, integer: true },
  { key: 'temperature', label: '温度', min: 0, max: 1 },
  { key: 'supportRatioMin', label: '最低支持占比', min: 0, max: 1 },
  { key: 'confidenceMin', label: '最低置信度', min: 0, max: 1 },
  { key: 'maxRepairRounds', label: '最大修正轮数', min: 0, max: 3, integer: true }
]

function validate(): string {
  for (const rule of numericRules) {
    const value = config[rule.key]
    if (typeof value !== 'number' || !Number.isFinite(value) || value < rule.min || value > rule.max || (rule.integer && !Number.isInteger(value))) {
      const integerHint = rule.integer ? '整数，' : ''
      return `${rule.label}必须是 ${rule.min}—${rule.max} 范围内的${integerHint}数值。`
    }
  }
  return ''
}

async function load() {
  loading.value = true
  isError.value = false
  try {
    Object.assign(config, await api.getConfig())
    message.value = '已读取当前配置。'
  } catch (error) {
    isError.value = true
    message.value = getErrorMessage(error, '配置读取失败。')
  } finally {
    loading.value = false
  }
}

async function save() {
  const validationError = validate()
  if (validationError) {
    isError.value = true
    message.value = validationError
    return
  }
  saving.value = true
  isError.value = false
  try {
    Object.assign(config, await api.updateConfig({ ...config }))
    message.value = '配置已保存并生效。'
  } catch (error) {
    isError.value = true
    message.value = getErrorMessage(error, '保存失败。')
  } finally {
    saving.value = false
  }
}

async function restore() {
  resetting.value = true
  isError.value = false
  try {
    Object.assign(config, await api.resetConfig())
    message.value = '已恢复后端默认配置。'
  } catch (error) {
    isError.value = true
    message.value = getErrorMessage(error, '恢复默认失败。')
  } finally {
    resetting.value = false
  }
}

async function tryRun() {
  const validationError = validate()
  if (validationError) {
    isError.value = true
    message.value = validationError
    return
  }
  trying.value = true
  isError.value = false
  trialResult.value = null
  try {
    trialResult.value = await api.ask({ q: '请根据现有资料介绍一个低资源语言事实。', lang: 'zh', system: 'ours', config: { ...config } })
    message.value = trialResult.value.abstained ? '试跑完成，系统选择弃权。' : '试跑完成，以下结果仅使用本次临时配置。'
  } catch (error) {
    isError.value = true
    message.value = getErrorMessage(error, '试跑失败。')
  } finally {
    trying.value = false
  }
}

onMounted(() => void load())
</script>

<template>
  <section>
    <div class="page-head"><h2 class="page-title">参数设置</h2><button class="btn" :disabled="loading" @click="load">重新读取</button></div>
    <div class="card form-grid">
      <label><span>总超时（秒，1—60）</span><input class="input" type="number" min="1" max="60" step="1" v-model.number="config.timeoutSeconds" /></label>
      <label><span>top-k（5—50）</span><input class="input" type="number" min="5" max="50" step="1" v-model.number="config.topK" /></label>
      <label><span>BM25 权重（0—1）</span><input class="input" type="number" min="0" max="1" step="0.05" v-model.number="config.bm25Weight" /></label>
      <label><span>向量权重（0—1）</span><input class="input" type="number" min="0" max="1" step="0.05" v-model.number="config.vectorWeight" /></label>
      <label><span>重排阈值（0.30—0.90）</span><input class="input" type="number" min="0.3" max="0.9" step="0.05" v-model.number="config.rerankThreshold" /></label>
      <label><span>保留条数（1—5）</span><input class="input" type="number" min="1" max="5" step="1" v-model.number="config.keepN" /></label>
      <label><span>模型名</span><input class="input" v-model="config.model" placeholder="留空时使用后端默认模型" /></label>
      <label><span>最大长度（64—4096）</span><input class="input" type="number" min="64" max="4096" step="1" v-model.number="config.maxTokens" /></label>
      <label><span>温度（0—1）</span><input class="input" type="number" min="0" max="1" step="0.1" v-model.number="config.temperature" /></label>
      <label><span>最低支持占比（0—1）</span><input class="input" type="number" min="0" max="1" step="0.05" v-model.number="config.supportRatioMin" /></label>
      <label><span>最低置信度（0—1）</span><input class="input" type="number" min="0" max="1" step="0.05" v-model.number="config.confidenceMin" /></label>
      <label><span>最大修正轮数（0—3）</span><input class="input" type="number" min="0" max="3" step="1" v-model.number="config.maxRepairRounds" /></label>
      <label class="switch"><input type="checkbox" v-model="config.rerankEnabled" /> 开启对比重排</label>
      <label class="switch"><input type="checkbox" v-model="config.checkEnabled" /> 开启断言校验</label>
    </div>
    <div class="actions card">
      <button class="btn btn-primary" :disabled="saving || loading" @click="save">{{ saving ? '保存中...' : '保存配置' }}</button>
      <button class="btn" :disabled="resetting" @click="restore">{{ resetting ? '恢复中...' : '恢复默认' }}</button>
      <button class="btn" :disabled="trying" @click="tryRun">{{ trying ? '试跑中...' : '试跑一题' }}</button>
      <span :class="isError ? 'error-text' : 'muted'" aria-live="polite">{{ message }}</span>
    </div>
    <div v-if="trialResult" class="card trial-result">
      <h3>试跑结果</h3>
      <p>{{ trialResult.answer }}</p>
      <p class="muted">置信度 {{ trialResult.confidence }} · 耗时 {{ trialResult.latencyMs ?? '-' }} ms · {{ trialResult.abstained ? '已弃权' : '已回答' }}</p>
    </div>
  </section>
</template>

<style scoped>
.page-head { display: flex; align-items: center; justify-content: space-between; }
.form-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 14px; }
label { display: flex; flex-direction: column; gap: 6px; }
.switch { flex-direction: row; align-items: center; gap: 8px; }
.actions { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin-top: 16px; }
.trial-result { margin-top: 16px; }
.error-text { color: var(--color-contradict); }
@media (max-width: 1280px) { .form-grid { grid-template-columns: repeat(2, 1fr); } }
@media (max-width: 700px) { .form-grid { grid-template-columns: 1fr; } }
</style>

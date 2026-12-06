<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { api, ApiError } from '../api/client'
import type { AppConfig } from '../api/types'

const defaultConfig: AppConfig = {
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

const config = reactive<AppConfig>({ ...defaultConfig })
const message = ref('')
const saving = ref(false)
const trying = ref(false)

async function load() {
  Object.assign(config, await api.getConfig())
}

async function save() {
  saving.value = true
  try {
    Object.assign(config, await api.updateConfig({ ...config }))
    message.value = '配置已保存。'
  } catch (error) {
    message.value = error instanceof ApiError ? `保存失败：${error.message}` : '保存失败。'
  } finally {
    saving.value = false
  }
}

function restore() {
  Object.assign(config, defaultConfig)
  message.value = '已恢复默认值，保存后生效。'
}

async function tryRun() {
  trying.value = true
  try {
    await api.ask({ q: '配置试跑：请回答一个低资源语言事实问题。', lang: 'zh', system: 'ours', config: { ...config } })
    message.value = '试跑完成。'
  } catch (error) {
    message.value = error instanceof ApiError ? `试跑失败：${error.message}` : '试跑失败。'
  } finally {
    trying.value = false
  }
}

onMounted(load)
</script>

<template>
  <section>
    <h2 class="page-title">参数设置</h2>
    <div class="card form-grid">
      <label><span>top-k</span><input class="input" type="number" v-model.number="config.topK" /></label>
      <label><span>BM25 权重</span><input class="input" type="number" step="0.05" v-model.number="config.bm25Weight" /></label>
      <label><span>向量权重</span><input class="input" type="number" step="0.05" v-model.number="config.vectorWeight" /></label>
      <label><span>重排阈值</span><input class="input" type="number" step="0.05" v-model.number="config.rerankThreshold" /></label>
      <label><span>保留条数</span><input class="input" type="number" v-model.number="config.keepN" /></label>
      <label><span>模型名</span><input class="input" v-model="config.model" /></label>
      <label><span>最大长度</span><input class="input" type="number" v-model.number="config.maxTokens" /></label>
      <label><span>温度</span><input class="input" type="number" step="0.1" v-model.number="config.temperature" /></label>
      <label><span>最低支持占比</span><input class="input" type="number" step="0.05" v-model.number="config.supportRatioMin" /></label>
      <label><span>最低置信度</span><input class="input" type="number" step="0.05" v-model.number="config.confidenceMin" /></label>
      <label><span>最大修正轮数</span><input class="input" type="number" v-model.number="config.maxRepairRounds" /></label>
      <label class="switch"><input type="checkbox" v-model="config.checkEnabled" /> 开启断言校验</label>
    </div>
    <div class="actions card">
      <button class="btn btn-primary" :disabled="saving" @click="save">{{ saving ? '保存中...' : '保存配置' }}</button>
      <button class="btn" @click="restore">恢复默认</button>
      <button class="btn" :disabled="trying" @click="tryRun">{{ trying ? '试跑中...' : '试跑一题' }}</button>
      <span class="muted">{{ message }}</span>
    </div>
  </section>
</template>

<style scoped>
.form-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 14px;
}
label {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.switch {
  flex-direction: row;
  align-items: center;
  gap: 8px;
}
.actions {
  display: flex;
  gap: 10px;
  align-items: center;
  margin-top: 16px;
}
@media (max-width: 1280px) {
  .form-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}
@media (max-width: 700px) {
  .form-grid {
    grid-template-columns: 1fr;
  }
}
</style>

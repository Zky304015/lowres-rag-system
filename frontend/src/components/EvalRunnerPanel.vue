<script setup lang="ts">
import { computed } from 'vue'
import type { EvalProgress, SystemKey } from '../api/types'
import { systemLabel } from '../api/client'

const props = defineProps<{
  setId: string
  systems: SystemKey[]
  loading: boolean
  progress?: EvalProgress | null
}>()

const emit = defineEmits<{
  (e: 'start'): void
  (e: 'update:setId', value: string): void
  (e: 'update:systems', value: SystemKey[]): void
}>()

const allSystems: SystemKey[] = ['B0', 'B1', 'B2', 'ours']
const percent = computed(() => props.progress?.progress ?? 0)
const stageNames: Record<string, string> = {
  idle: '等待启动',
  running: '逐题运行',
  metrics: '计算指标',
  export: '导出结果',
  done: '已完成',
  failed: '失败'
}

function toggleSystem(system: SystemKey) {
  const next = props.systems.includes(system) ? props.systems.filter(item => item !== system) : [...props.systems, system]
  emit('update:systems', next)
}
</script>

<template>
  <div class="card eval-panel">
    <div class="eval-head">
      <h3>评测启动器</h3>
      <button class="btn btn-primary" :disabled="loading || !systems.length" @click="emit('start')">
        {{ loading ? '评测中...' : '发起评测' }}
      </button>
    </div>
    <div class="form-row">
      <label class="field">
        <span>数据集</span>
        <select class="select" :value="setId" :disabled="loading" @change="emit('update:setId', ($event.target as HTMLSelectElement).value)">
          <option value="eval30">eval30 小评测集</option>
          <option value="eval120">eval120 全量评测集</option>
          <option value="default">default 内置评测集</option>
        </select>
      </label>
      <fieldset class="field grow system-field" :disabled="loading">
        <legend>参与系统</legend>
        <div class="checkbox-row">
          <label v-for="system in allSystems" :key="system" class="checkbox">
            <input type="checkbox" :checked="systems.includes(system)" @change="toggleSystem(system)" />
            {{ systemLabel(system) }}
          </label>
        </div>
      </fieldset>
    </div>
    <div class="progress-bar" role="progressbar" :aria-valuenow="percent" aria-valuemin="0" aria-valuemax="100">
      <span :style="{ width: `${percent}%` }"></span>
    </div>
    <p v-if="progress" class="muted progress-text" aria-live="polite">
      {{ progress.runId }} · {{ stageNames[progress.stage] || progress.stage }} · {{ progress.done }}/{{ progress.total }} · {{ progress.progress }}%
    </p>
    <p v-if="progress?.status === 'failed'" class="error-text" role="alert">{{ progress.error || '评测失败，请重试。' }}</p>
  </div>
</template>

<style scoped>
.eval-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.field { display: flex; flex-direction: column; gap: 6px; }
.field.grow { flex: 1; }
.system-field { border: 0; padding: 0; margin: 0; min-width: 0; }
.system-field legend { padding: 0; margin-bottom: 6px; }
.checkbox-row { display: flex; gap: 14px; flex-wrap: wrap; }
.checkbox { display: inline-flex; align-items: center; gap: 4px; }
.progress-text { margin: 8px 0 0; overflow-wrap: anywhere; }
.error-text { color: var(--color-contradict); }
</style>

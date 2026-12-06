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
        <select class="select" :value="setId" @change="emit('update:setId', ($event.target as HTMLSelectElement).value)">
          <option value="eval30">eval30 小评测集</option>
          <option value="eval120">eval120 全量评测集</option>
        </select>
      </label>
      <div class="field grow">
        <span>参与系统</span>
        <div class="checkbox-row">
          <label v-for="system in allSystems" :key="system" class="checkbox">
            <input type="checkbox" :checked="systems.includes(system)" @change="toggleSystem(system)" />
            {{ systemLabel(system) }}
          </label>
        </div>
      </div>
    </div>
    <div class="progress-bar" aria-hidden="true"><span :style="{ width: `${percent}%` }"></span></div>
    <p v-if="progress" class="muted progress-text">run_id: {{ progress.runId }} · 进度 {{ progress.progress }}%</p>
  </div>
</template>

<style scoped>
.eval-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.field.grow {
  flex: 1;
}
.checkbox-row {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
}
.checkbox {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.progress-text {
  margin: 8px 0 0;
}
</style>

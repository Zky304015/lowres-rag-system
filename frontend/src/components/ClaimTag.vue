<script setup lang="ts">
import { computed } from 'vue'
import type { ClaimLabel } from '../api/types'
import { formatPercent } from '../api/client'

const props = defineProps<{ label: ClaimLabel; score?: number }>()

const meta = computed(() => {
  switch (props.label) {
    case 'support':
      return { icon: '✓', text: '有据', className: 'claim-support' }
    case 'contradict':
      return { icon: '✕', text: '与证据冲突', className: 'claim-contradict' }
    case 'unsupported':
      return { icon: '!', text: '证据未覆盖', className: 'claim-unsupported' }
    default:
      return { icon: '…', text: '未校验', className: 'claim-pending' }
  }
})
</script>

<template>
  <span class="claim-tag" :class="meta.className">
    <span class="icon">{{ meta.icon }}</span>
    <span>{{ meta.text }}</span>
    <span v-if="typeof score === 'number'" class="score">{{ formatPercent(score) }}</span>
  </span>
</template>

<style scoped>
.claim-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border-radius: 999px;
  padding: 3px 10px;
  font-size: 12px;
  font-weight: 600;
  border: 2px solid transparent;
}
.claim-support { background: var(--color-support); color: var(--color-support-on); }
.claim-contradict { background: var(--color-contradict); color: var(--color-contradict-on); }
.claim-unsupported { background: var(--color-unsupported); color: var(--color-unsupported-on); }
.claim-pending { background: var(--color-pending); color: var(--color-pending-on); }
.icon { font-weight: 700; }
.score { opacity: 0.85; }
</style>

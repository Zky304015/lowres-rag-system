<script setup lang="ts">
import { computed } from 'vue'
import type { ClaimItem, EvidenceItem } from '../api/types'
import { formatPercent } from '../api/client'

const props = defineProps<{ evidence: EvidenceItem[]; activeSegId?: string; focusedClaim?: ClaimItem | null }>()
const emit = defineEmits<{ (e: 'select', segId: string): void }>()

function spanHighlight(evidence: EvidenceItem): string {
  const claim = props.focusedClaim
  if (!claim || claim.span.segId !== evidence.segId) return evidence.translation
  const start = Math.max(0, claim.span.start)
  const end = Math.min(evidence.translation.length, claim.span.end)
  return (
    evidence.translation.slice(0, start) +
    `<mark>${evidence.translation.slice(start, end)}</mark>` +
    evidence.translation.slice(end)
  )
}

const sorted = computed(() => [...props.evidence].sort((a, b) => a.rank - b.rank))
</script>

<template>
  <div class="card">
    <h3>证据面板</h3>
    <p v-if="!evidence.length" class="muted">暂无证据。</p>
    <button
      v-for="item in sorted"
      :key="item.segId"
      type="button"
      class="evidence-item"
      :class="{ active: item.segId === activeSegId }"
      @click="emit('select', item.segId)"
    >
      <div class="evidence-head">
        <strong>[{{ item.rank }}] {{ item.segId }}</strong>
        <span class="muted">分数 {{ formatPercent(item.score) }} · {{ item.lang }}</span>
      </div>
      <p class="evidence-original">{{ item.text }}</p>
      <p class="evidence-translation" v-html="spanHighlight(item)"></p>
    </button>
  </div>
</template>

<style scoped>
.evidence-item {
  display: block;
  width: 100%;
  text-align: left;
  background: #fff;
  border: 1px solid var(--color-border);
  border-radius: 10px;
  padding: 10px;
  margin-top: 10px;
}
.evidence-item.active {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
}
.evidence-head {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
}
.evidence-original {
  font-size: 13px;
  color: var(--color-muted);
  margin: 6px 0;
}
.evidence-translation {
  margin: 0;
  line-height: 1.6;
}
mark {
  background: var(--color-highlight);
  border-radius: 3px;
  padding: 0 2px;
}
</style>

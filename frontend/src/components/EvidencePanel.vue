<script setup lang="ts">
import { computed, nextTick, watch } from 'vue'
import type { ClaimItem, EvidenceItem } from '../api/types'
import { formatPercent } from '../api/client'

const props = defineProps<{ evidence: EvidenceItem[]; activeSegId?: string; focusedClaim?: ClaimItem | null }>()
const emit = defineEmits<{ (e: 'select', segId: string): void }>()

const evidenceElements = new Map<string, HTMLElement>()
const sorted = computed(() => [...props.evidence].sort((a, b) => a.rank - b.rank))

function setEvidenceRef(element: Element | null, segId: string) {
  if (element instanceof HTMLElement) evidenceElements.set(segId, element)
  else evidenceElements.delete(segId)
}

function highlightParts(evidence: EvidenceItem): Array<{ text: string; highlighted: boolean }> {
  const claim = props.focusedClaim
  if (!claim || claim.span.segId !== evidence.segId || claim.span.start < 0 || claim.span.end <= claim.span.start) {
    return [{ text: evidence.translation, highlighted: false }]
  }
  const start = Math.min(evidence.translation.length, claim.span.start)
  const end = Math.min(evidence.translation.length, claim.span.end)
  return [
    { text: evidence.translation.slice(0, start), highlighted: false },
    { text: evidence.translation.slice(start, end), highlighted: true },
    { text: evidence.translation.slice(end), highlighted: false }
  ].filter(part => part.text)
}

watch(() => props.activeSegId, async segId => {
  if (!segId) return
  await nextTick()
  evidenceElements.get(segId)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
})
</script>

<template>
  <div class="card evidence-panel">
    <h3>证据面板</h3>
    <p v-if="!evidence.length" class="muted">暂无证据。</p>
    <button
      v-for="item in sorted"
      :key="`${item.segId}-${item.rank}`"
      :ref="element => setEvidenceRef(element as Element | null, item.segId)"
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
      <p class="evidence-translation">
        <template v-for="(part, index) in highlightParts(item)" :key="index">
          <mark v-if="part.highlighted">{{ part.text }}</mark>
          <span v-else>{{ part.text }}</span>
        </template>
      </p>
    </button>
  </div>
</template>

<style scoped>
.evidence-panel { min-width: 0; }
.evidence-item { display: block; width: 100%; text-align: left; background: #fff; border: 1px solid var(--color-border); border-radius: 10px; padding: 10px; margin-top: 10px; }
.evidence-item.active { border-color: var(--color-primary); background: var(--color-primary-soft); box-shadow: 0 0 0 2px rgba(37, 99, 235, 0.14); }
.evidence-head { display: flex; justify-content: space-between; gap: 8px; font-size: 13px; flex-wrap: wrap; }
.evidence-original { font-size: 13px; color: var(--color-muted); margin: 6px 0; overflow-wrap: anywhere; }
.evidence-translation { margin: 0; line-height: 1.6; overflow-wrap: anywhere; }
mark { background: var(--color-highlight); border-radius: 3px; padding: 0 2px; }
</style>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, systemLabel } from '../api/client'
import type { HistoryItem } from '../api/types'
import ClaimTag from '../components/ClaimTag.vue'
import EvidencePanel from '../components/EvidencePanel.vue'

const history = ref<HistoryItem[]>([])
const selectedId = ref('')
const activeSegId = ref('')
const selected = ref<HistoryItem | null>(null)

async function load() {
  history.value = await api.getHistory()
  selectedId.value = history.value[0]?.id || ''
  updateSelected()
}

function updateSelected() {
  selected.value = history.value.find(item => item.id === selectedId.value) || null
  activeSegId.value = selected.value?.evidence[0]?.segId || ''
}

onMounted(load)
</script>

<template>
  <section>
    <h2 class="page-title">历史记录</h2>
    <div class="grid history-grid">
      <div class="card">
        <h3>会话列表</h3>
        <button
          v-for="item in history"
          :key="item.id"
          type="button"
          class="history-item"
          :class="{ active: item.id === selectedId }"
          @click="selectedId = item.id; updateSelected()"
        >
          <div class="history-title">{{ item.q }}</div>
          <div class="muted">{{ item.ts }} · {{ systemLabel(item.system) }} · {{ item.latencyMs }} ms</div>
        </button>
      </div>
      <div v-if="selected" class="card">
        <h3>{{ selected.q }}</h3>
        <p>{{ selected.answer }}</p>
        <p class="muted">置信度 {{ selected.confidence }} · {{ selected.abstained ? '已弃权' : '已回答' }}</p>
        <div class="claim-list">
          <ClaimTag v-for="claim in selected.claims" :key="claim.text" :label="claim.label" :score="claim.score" />
        </div>
        <EvidencePanel :evidence="selected.evidence" :active-seg-id="activeSegId" @select="activeSegId = $event" />
      </div>
    </div>
  </section>
</template>

<style scoped>
.history-grid {
  grid-template-columns: 320px 1fr;
}
.history-item {
  display: block;
  width: 100%;
  text-align: left;
  border: 1px solid var(--color-border);
  border-radius: 8px;
  padding: 10px;
  background: #fff;
  margin-bottom: 8px;
}
.history-item.active {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
}
.history-title {
  font-weight: 600;
  margin-bottom: 4px;
}
.claim-list {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin: 10px 0;
}
@media (max-width: 1024px) {
  .history-grid {
    grid-template-columns: 1fr;
  }
}
</style>

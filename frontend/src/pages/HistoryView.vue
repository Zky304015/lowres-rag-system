<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, getErrorMessage, systemLabel } from '../api/client'
import type { ClaimItem, HistoryItem } from '../api/types'
import ClaimTag from '../components/ClaimTag.vue'
import EvidencePanel from '../components/EvidencePanel.vue'

const router = useRouter()
const history = ref<HistoryItem[]>([])
const selectedId = ref('')
const activeSegId = ref('')
const selected = ref<HistoryItem | null>(null)
const focusedClaim = ref<ClaimItem | null>(null)
const keyword = ref('')
const loading = ref(false)
const error = ref('')

const filteredHistory = computed(() => {
  const query = keyword.value.trim().toLowerCase()
  if (!query) return history.value
  return history.value.filter(item => `${item.q} ${item.answer}`.toLowerCase().includes(query))
})

function formatTime(value: string): string {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    history.value = await api.getHistory()
    selectedId.value = history.value[0]?.id || ''
    updateSelected()
  } catch (err) {
    error.value = getErrorMessage(err, '历史记录加载失败。')
  } finally {
    loading.value = false
  }
}

function updateSelected() {
  selected.value = history.value.find(item => item.id === selectedId.value) || null
  activeSegId.value = selected.value?.evidence[0]?.segId || ''
  focusedClaim.value = null
}

function focusClaim(claim: ClaimItem) {
  focusedClaim.value = claim
  activeSegId.value = claim.span.segId
}

function replay(item: HistoryItem) {
  void router.push({ path: '/ask', query: { q: item.q, lang: item.lang, system: item.system } })
}

onMounted(() => void load())
</script>

<template>
  <section>
    <div class="page-head"><h2 class="page-title">历史记录</h2><button class="btn" :disabled="loading" @click="load">{{ loading ? '刷新中…' : '刷新' }}</button></div>
    <div v-if="error" class="card error-card" role="alert">{{ error }}</div>
    <div class="grid history-grid">
      <div class="card">
        <h3>会话列表</h3>
        <input v-model="keyword" class="input history-search" placeholder="搜索问题或答案" aria-label="搜索历史记录" />
        <p class="muted">显示 {{ filteredHistory.length }} / {{ history.length }} 条</p>
        <button
          v-for="item in filteredHistory"
          :key="item.id"
          type="button"
          class="history-item"
          :class="{ active: item.id === selectedId }"
          @click="selectedId = item.id; updateSelected()"
        >
          <div class="history-title">{{ item.q }}</div>
          <div class="muted">{{ formatTime(item.ts) }} · {{ systemLabel(item.system) }} · {{ item.latencyMs }} ms</div>
        </button>
        <p v-if="!loading && !filteredHistory.length" class="muted">暂无匹配的历史记录。</p>
      </div>
      <div v-if="selected" class="card history-detail">
        <div class="detail-head"><h3>{{ selected.q }}</h3><button class="btn" @click="replay(selected)">回放此问题</button></div>
        <p class="history-answer">{{ selected.answer }}</p>
        <p class="muted">置信度 {{ selected.confidence }} · {{ selected.abstained ? '已弃权' : '已回答' }} · 耗时 {{ selected.latencyMs }} ms</p>
        <h4>全部断言标签</h4>
        <p v-if="!selected.claims.length" class="muted">本题没有断言记录。</p>
        <div class="claim-list">
          <button v-for="claim in selected.claims" :key="claim.id || claim.text" class="history-claim" @click="focusClaim(claim)">
            <ClaimTag :label="claim.label" :score="claim.score" />
            <span>{{ claim.text }}</span>
            <small v-if="claim.reason">{{ claim.reason }}</small>
          </button>
        </div>
        <EvidencePanel :evidence="selected.evidence" :active-seg-id="activeSegId" :focused-claim="focusedClaim" @select="activeSegId = $event" />
      </div>
      <div v-else-if="!loading" class="card"><p class="muted">选择一条记录后可回看完整答案、证据和断言。</p></div>
    </div>
    <p class="muted scope-note">历史由网关进程内保存，重启后清空；删除功能需后端补充接口，本期按任务表交付搜索、完整回看与回放。</p>
  </section>
</template>

<style scoped>
.page-head, .detail-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.history-grid { grid-template-columns: 320px minmax(0, 1fr); }
.history-search { margin-bottom: 10px; }
.history-item { display: block; width: 100%; text-align: left; border: 1px solid var(--color-border); border-radius: 8px; padding: 10px; background: #fff; margin-bottom: 8px; }
.history-item.active { border-color: var(--color-primary); background: var(--color-primary-soft); }
.history-title { font-weight: 600; margin-bottom: 4px; }
.history-detail { min-width: 0; }
.history-answer { line-height: 1.8; overflow-wrap: anywhere; }
.claim-list { display: flex; flex-direction: column; gap: 8px; margin: 10px 0 16px; }
.history-claim { display: flex; align-items: flex-start; gap: 8px; flex-wrap: wrap; border: 1px solid var(--color-border); border-radius: 8px; background: #fff; padding: 8px; text-align: left; }
.history-claim small { width: 100%; color: var(--color-muted); }
.error-card { border-color: var(--color-contradict); margin-bottom: 16px; }
.scope-note { margin-top: 16px; }
@media (max-width: 1024px) { .history-grid { grid-template-columns: 1fr; } }
@media (max-width: 700px) { .detail-head { align-items: flex-start; flex-direction: column; } }
</style>

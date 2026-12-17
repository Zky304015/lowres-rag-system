<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { api, getErrorMessage, useMock } from '../api/client'
import type { AppConfig, AskResponse, ClaimItem, SystemKey } from '../api/types'
import ClaimTag from '../components/ClaimTag.vue'
import EvidencePanel from '../components/EvidencePanel.vue'

const route = useRoute()
const question = ref('吐鲁番的气候和特色农产品有什么特点？')
const lang = ref('zh')
const system = ref<SystemKey>('ours')
const response = ref<AskResponse | null>(null)
const error = ref('')
const loading = ref(false)
const activeSegId = ref('')
const focusedClaim = ref<ClaimItem | null>(null)
const copyMessage = ref('')
const currentStage = ref(0)

const stages = [
  { key: 'retrieve', label: '检索' },
  { key: 'rerank', label: '重排' },
  { key: 'generate', label: '生成' },
  { key: 'check', label: '校验' }
]
const stagePercents = [15, 38, 65, 88]
const progressPercent = computed(() => stagePercents[currentStage.value])
const examples = [
  '吐鲁番的气候有什么特点？',
  '吐鲁番有什么特色农产品？',
  '游客进入吐鲁番是否需要提前预约？'
]
const circledNumbers = '①②③④⑤⑥⑦⑧⑨⑩'

let abortController: AbortController | null = null
let stageTimer: number | undefined

const answerParts = computed(() => {
  const answer = response.value?.answer || ''
  const parts: Array<{ text: string; citation?: number }> = []
  const regex = /\[\{(\d+)\}\]|\[(\d+)\]|[①②③④⑤⑥⑦⑧⑨⑩]/g
  let last = 0
  let match: RegExpExecArray | null
  while ((match = regex.exec(answer)) !== null) {
    if (match.index > last) parts.push({ text: answer.slice(last, match.index) })
    const citation = Number(match[1] || match[2]) || circledNumbers.indexOf(match[0]) + 1
    parts.push({ text: match[0], citation })
    last = regex.lastIndex
  }
  if (last < answer.length) parts.push({ text: answer.slice(last) })
  return parts
})

function stageStatus(index: number): string {
  if (!loading.value) return 'pending'
  if (index < currentStage.value) return 'done'
  if (index === currentStage.value) return 'running'
  return 'pending'
}

function startStageTimer() {
  currentStage.value = 0
  window.clearInterval(stageTimer)
  stageTimer = window.setInterval(() => {
    if (currentStage.value < stages.length - 1) currentStage.value += 1
  }, 900)
}

function stopStageTimer() {
  window.clearInterval(stageTimer)
  stageTimer = undefined
}

function segIdByCitation(index: number): string {
  return response.value?.evidence.find(item => item.rank === index)?.segId || ''
}

function citationText(index: number): string {
  return response.value?.citations[index - 1] || circledNumbers[index - 1] || String(index)
}

async function copyAnswer() {
  if (!response.value || response.value.abstained) return
  try {
    await navigator.clipboard.writeText(response.value.answer)
    copyMessage.value = '答案已复制。'
  } catch {
    copyMessage.value = '浏览器未允许复制，请手动选择答案复制。'
  }
}

function selectEvidence(index: number) {
  const segId = segIdByCitation(index)
  if (segId) activeSegId.value = segId
}

function focusClaim(claim: ClaimItem) {
  focusedClaim.value = claim
  activeSegId.value = claim.span.segId
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && loading.value) abortController?.abort()
}
window.addEventListener('keydown', onKeydown)

async function submit(overrides: Partial<AppConfig> = {}) {
  if (loading.value) return
  if (!question.value.trim()) {
    error.value = '请先输入问题。'
    return
  }
  loading.value = true
  error.value = ''
  response.value = null
  activeSegId.value = ''
  focusedClaim.value = null
  copyMessage.value = ''
  const controller = new AbortController()
  abortController = controller
  startStageTimer()
  try {
    response.value = await api.ask({
      q: question.value.trim(),
      lang: lang.value,
      system: system.value,
      config: Object.keys(overrides).length ? overrides : undefined
    }, controller.signal)
    activeSegId.value = response.value.evidence[0]?.segId || ''
  } catch (err) {
    if (controller.signal.aborted) {
      error.value = '已取消请求。可以修改问题后重新提交。'
    } else {
      error.value = getErrorMessage(err, '接口调用失败，请检查网关后重试。')
    }
  } finally {
    stopStageTimer()
    loading.value = false
    if (abortController === controller) abortController = null
  }
}

function supplementSearch() {
  void submit({ topK: 50, keepN: 5 })
}

function abstainNow() {
  if (!response.value) return
  response.value = {
    ...response.value,
    answer: '现有资料不足以回答该问题。',
    abstained: true
  }
}

onMounted(() => {
  const replayQuestion = typeof route.query.q === 'string' ? route.query.q : ''
  if (replayQuestion) {
    question.value = replayQuestion
    if (typeof route.query.lang === 'string') lang.value = route.query.lang
    if (['B0', 'B1', 'B2', 'ours'].includes(String(route.query.system))) {
      system.value = route.query.system as SystemKey
    }
    void submit()
  }
})

onBeforeUnmount(() => {
  stopStageTimer()
  abortController?.abort()
  window.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <section>
    <h2 class="page-title">问答主界面</h2>
    <p v-if="useMock" class="demo-banner">当前使用前端 mock。输入“失败”可验证失败态；选择 B0 并询问“预约”可验证弃权态。</p>
    <div class="card ask-form">
      <div class="form-row">
        <label class="field grow">
          <span>问题</span>
          <textarea
            class="textarea"
            rows="3"
            v-model="question"
            placeholder="输入问题，回车提交，Shift+回车换行"
            @keydown.enter.exact.prevent="submit()"
          ></textarea>
        </label>
        <label class="field">
          <span>语言</span>
          <select class="select" v-model="lang">
            <option value="zh">中文</option>
            <option value="ug">维吾尔语</option>
            <option value="sw">斯瓦希里语</option>
            <option value="am">阿姆哈拉语</option>
          </select>
        </label>
        <label class="field">
          <span>系统</span>
          <select class="select" v-model="system">
            <option value="B0">B0</option>
            <option value="B1">B1</option>
            <option value="B2">B2</option>
            <option value="ours">Ours</option>
          </select>
        </label>
        <button class="btn btn-primary" :disabled="loading" @click="submit()">{{ loading ? '处理中' : '提交' }}</button>
        <button v-if="loading" class="btn" @click="abortController?.abort()">取消</button>
      </div>
    </div>

    <div v-if="loading" class="card" aria-live="polite">
      <h3>处理进度</h3>
      <div class="stage-list" aria-label="问答处理阶段">
        <div v-for="(stage, index) in stages" :key="stage.key" class="stage-item" :class="stageStatus(index)">
          <span class="stage-dot">{{ stageStatus(index) === 'done' ? '✓' : index + 1 }}</span>
          {{ stage.label }}
        </div>
      </div>
      <div class="progress-bar" role="progressbar" :aria-valuenow="progressPercent" aria-valuemin="0" aria-valuemax="100">
        <span :style="{ width: `${progressPercent}%` }"></span>
      </div>
      <p class="muted">{{ stages[currentStage].label }}进行中，按 Esc 可取消。</p>
      <div class="grid three-columns skeleton-grid" aria-hidden="true">
        <div v-for="index in 3" :key="index" class="skeleton-card"><span></span><span></span><span></span></div>
      </div>
    </div>

    <div v-else-if="error" class="card error-card" role="alert">
      <h3>请求未完成</h3>
      <p>{{ error }}</p>
      <button class="btn btn-primary" @click="submit()">重试</button>
    </div>

    <div v-else-if="!response" class="card">
      <h3>待输入</h3>
      <p class="muted">提交后可同时查看答案、证据与断言标签。</p>
      <div class="example-list">
        <button v-for="example in examples" :key="example" class="btn" @click="question = example">{{ example }}</button>
      </div>
    </div>

    <div v-else-if="response.abstained" class="card abstain-card">
      <h3>系统弃权</h3>
      <p v-if="response.degraded" class="degraded-note">部分环节超时，以下为已获得的降级结果。</p>
      <p>{{ response.answer }}</p>
      <p v-if="response.abstainReason" class="abstain-reason">弃权原因：{{ response.abstainReason }}</p>
      <p class="muted">置信度 {{ response.confidence }}，证据不足以可靠作答，已禁用答案复制。</p>
      <EvidencePanel :evidence="response.evidence" :active-seg-id="activeSegId" @select="activeSegId = $event" />
    </div>

    <template v-else>
      <div v-if="response.degraded" class="card degraded-note">部分环节超时，当前结果可用但不完整，可重试获取完整结果。</div>
      <div class="grid three-columns answer-grid">
        <div class="card">
          <h3>答案</h3>
          <p class="answer-text">
            <template v-for="(part, idx) in answerParts" :key="idx">
              <span v-if="!part.citation">{{ part.text }}</span>
              <button v-else type="button" class="citation" :aria-label="`定位证据 ${part.citation}`" @click="selectEvidence(part.citation)">
                {{ citationText(part.citation) }}
              </button>
            </template>
          </p>
          <p class="muted">置信度 {{ response.confidence }} · 耗时 {{ response.latencyMs ?? '-' }} ms</p>
          <button class="btn" @click="copyAnswer">复制答案</button>
          <span class="muted copy-message" aria-live="polite">{{ copyMessage }}</span>
          <p class="compliance-note">模型生成，需人工核对。</p>
        </div>
        <EvidencePanel :evidence="response.evidence" :active-seg-id="activeSegId" :focused-claim="focusedClaim" @select="activeSegId = $event" />
        <div class="card">
          <h3>断言标签</h3>
          <p v-if="!response.claims.length" class="muted">暂无断言，可能关闭了校验或系统弃权。</p>
          <div v-for="claim in response.claims" :key="claim.id || claim.text" class="claim-row">
            <button type="button" class="claim-main" :title="claim.reason || '点击定位对应证据'" @click="focusClaim(claim)">
              <ClaimTag :label="claim.label" :score="claim.score" />
              <span>{{ claim.text }}</span>
            </button>
            <p v-if="claim.reason" class="muted claim-reason">{{ claim.reason }}</p>
            <p v-if="claim.label === 'contradict'" class="claim-advice">建议删除该句后重新生成。</p>
            <div v-if="claim.label === 'unsupported'" class="claim-actions">
              <button class="btn" @click="supplementSearch">补充检索</button>
              <button class="btn" @click="abstainNow">整体弃权</button>
            </div>
            <p v-if="claim.label === 'pending'" class="claim-advice">可前往<RouterLink to="/settings">参数设置</RouterLink>开启断言校验。</p>
          </div>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.ask-form .field { display: flex; flex-direction: column; gap: 6px; }
.field.grow { flex: 1; }
.answer-text { line-height: 1.8; font-size: 15px; }
.citation { display: inline-flex; align-items: center; justify-content: center; min-width: 20px; height: 20px; border-radius: 999px; border: none; background: var(--color-primary); color: #fff; font-size: 12px; padding: 0 6px; margin: 0 2px; }
.stage-list { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; margin-bottom: 14px; }
.stage-item { display: flex; align-items: center; gap: 6px; color: var(--color-muted); }
.stage-item.running { color: var(--color-primary); font-weight: 600; }
.stage-item.done { color: var(--color-support); }
.stage-dot { display: inline-flex; align-items: center; justify-content: center; width: 24px; height: 24px; border: 1px solid currentColor; border-radius: 50%; }
.skeleton-grid { margin-top: 16px; }
.skeleton-card { min-height: 120px; border-radius: 10px; background: #f1f5f9; padding: 16px; }
.skeleton-card span { display: block; height: 12px; margin-bottom: 12px; border-radius: 6px; background: #dbe4ef; animation: pulse 1.2s ease-in-out infinite alternate; }
.skeleton-card span:nth-child(2) { width: 82%; }
.skeleton-card span:nth-child(3) { width: 62%; }
@keyframes pulse { to { opacity: 0.45; } }
.example-list { display: flex; flex-wrap: wrap; gap: 8px; }
.claim-row { width: 100%; padding: 10px; border-radius: 8px; border: 1px solid var(--color-border); background: #fff; margin-bottom: 8px; }
.claim-main { display: flex; flex-direction: column; align-items: flex-start; gap: 6px; width: 100%; padding: 0; border: 0; background: transparent; text-align: left; }
.claim-reason, .claim-advice { margin: 8px 0 0; font-size: 13px; }
.claim-actions { display: flex; gap: 8px; margin-top: 8px; }
.abstain-card { border-color: var(--color-abstain-border); background: var(--color-abstain); }
.abstain-reason { margin: 8px 0 0; font-size: 13px; color: var(--color-contradict); }
.error-card { border-color: var(--color-contradict); }
.degraded-note { border-color: var(--color-abstain-border); background: var(--color-abstain); padding: 10px 12px; margin-bottom: 12px; }
.copy-message { margin-left: 8px; }
.compliance-note { color: var(--color-muted); font-size: 12px; margin-top: 16px; }
.demo-banner { padding: 10px 12px; border-radius: 8px; background: var(--color-primary-soft); color: var(--color-text); }
@media (max-width: 700px) { .stage-list { grid-template-columns: repeat(2, 1fr); } }
</style>

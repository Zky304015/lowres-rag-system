<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { api, ApiError } from '../api/client'
import type { AskResponse, ClaimItem, SystemKey } from '../api/types'
import ClaimTag from '../components/ClaimTag.vue'
import EvidencePanel from '../components/EvidencePanel.vue'

const question = ref('吐鲁番的气候和特色农产品有什么特点？')
const lang = ref('zh')
const system = ref<SystemKey>('ours')
const response = ref<AskResponse | null>(null)
const error = ref('')
const loading = ref(false)
const activeSegId = ref('')
const focusedClaim = ref<ClaimItem | null>(null)

let abortController: AbortController | null = null

const answerParts = computed(() => {
  const answer = response.value?.answer || ''
  const parts: Array<{ text: string; citation?: number }> = []
  const regex = /\[\{(\d+)\}\]/g
  let last = 0
  let match: RegExpExecArray | null
  while ((match = regex.exec(answer)) !== null) {
    parts.push({ text: answer.slice(last, match.index) })
    parts.push({ text: match[1], citation: Number(match[1]) })
    last = regex.lastIndex
  }
  parts.push({ text: answer.slice(last) })
  return parts
})

function segIdByCitation(index: number): string {
  return response.value?.evidence[index - 1]?.segId || ''
}

function citationText(index: number): string {
  return response.value?.citations[index - 1] || String(index)
}

function copyAnswer() {
  if (response.value) navigator.clipboard?.writeText(response.value.answer)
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
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))

async function submit() {
  if (!question.value.trim()) {
    error.value = '请先输入问题。'
    return
  }
  loading.value = true
  error.value = ''
  response.value = null
  activeSegId.value = ''
  focusedClaim.value = null
  abortController = new AbortController()
  try {
    response.value = await api.ask({ q: question.value, lang: lang.value, system: system.value }, abortController.signal)
    activeSegId.value = response.value.evidence[0]?.segId || ''
  } catch (err) {
    if ((err as Error).name === 'CanceledError' || abortController.signal.aborted) {
      error.value = '已取消请求。'
    } else {
      error.value = err instanceof ApiError ? `请求失败：${err.message}` : '接口调用失败，请稍后重试。'
    }
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <section>
    <h2 class="page-title">问答主界面</h2>
    <div class="card ask-form">
      <div class="form-row">
        <label class="field grow">
          <span>问题</span>
          <textarea class="textarea" rows="3" v-model="question" placeholder="输入问题，回车提交，Shift+回车换行"></textarea>
        </label>
        <label class="field">
          <span>语言</span>
          <select class="select" v-model="lang">
            <option value="zh">中文</option>
            <option value="ug">维吾尔语</option>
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
        <button class="btn btn-primary" :disabled="loading" @click="submit">{{ loading ? '处理中' : '提交' }}</button>
        <button v-if="loading" class="btn" @click="abortController?.abort()">取消</button>
      </div>
    </div>

    <div v-if="loading" class="card">
      <h3>处理进度</h3>
      <div class="progress-bar"><span style="width: 30%"></span></div>
      <p class="muted">检索、重排、生成、校验进行中，按 Esc 可取消。</p>
    </div>

    <div v-else-if="error" class="card error-card">
      <h3>请求失败</h3>
      <p>{{ error }}</p>
      <button class="btn btn-primary" @click="submit">重试</button>
    </div>

    <div v-else-if="!response" class="card">
      <h3>待输入</h3>
      <p class="muted">点击提交后，页面会展示答案、证据与断言标签三者的对应关系。</p>
      <ul>
        <li>示例一：吐鲁番的气候有什么特点？</li>
        <li>示例二：低资源语言检索时如何降低幻觉？</li>
      </ul>
    </div>

    <div v-else-if="response.abstained" class="card abstain-card">
      <h3>系统弃权</h3>
      <p>{{ response.answer }}</p>
      <p class="muted">置信度 {{ response.confidence }}，证据不足以可靠作答，已禁用答案复制。</p>
      <EvidencePanel :evidence="response.evidence" :active-seg-id="activeSegId" @select="activeSegId = $event" />
    </div>

    <div v-else class="grid three-columns answer-grid">
      <div class="card">
        <h3>答案</h3>
        <p class="answer-text">
          <template v-for="(part, idx) in answerParts" :key="idx">
            <span>{{ part.text }}</span>
            <button v-if="part.citation" type="button" class="citation" @click="selectEvidence(part.citation!)">
              {{ citationText(part.citation) }}
            </button>
          </template>
        </p>
        <p class="muted">置信度 {{ response.confidence }} · 耗时 {{ response.latencyMs }} ms</p>
        <button class="btn" @click="copyAnswer">复制答案</button>
      </div>
      <EvidencePanel :evidence="response.evidence" :active-seg-id="activeSegId" :focused-claim="focusedClaim" @select="activeSegId = $event" />
      <div class="card">
        <h3>断言标签</h3>
        <p v-if="!response.claims.length" class="muted">暂无断言，可能关闭了校验或系统弃权。</p>
        <button v-for="claim in response.claims" :key="claim.text" type="button" class="claim-row" @click="focusClaim(claim)">
          <ClaimTag :label="claim.label" :score="claim.score" />
          <span>{{ claim.text }}</span>
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.ask-form .field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.field.grow {
  flex: 1;
}
.answer-text {
  line-height: 1.8;
  font-size: 15px;
}
.citation {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 20px;
  border-radius: 999px;
  border: none;
  background: var(--color-primary);
  color: #fff;
  font-size: 12px;
  padding: 0 6px;
  margin: 0 2px;
}
.claim-row {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  width: 100%;
  padding: 10px;
  border-radius: 8px;
  border: 1px solid var(--color-border);
  background: #fff;
  margin-bottom: 8px;
  text-align: left;
}
.abstain-card {
  border-color: var(--color-abstain-border);
  background: var(--color-abstain);
}
.error-card {
  border-color: var(--color-contradict);
}
</style>

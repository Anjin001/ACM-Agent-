<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { Check, CheckCircle2, Sparkles, RotateCcw, ScanSearch } from 'lucide-vue-next'
import { api, ApiError } from '../api'
import { modelUpdate, notifyTrace, pendingWrites, traceUpdate, traceUrl, type Diagnosis } from '../utils/diagnosis'

const props = defineProps<{
  problemId: string
  username: string
  taskId?: string
  refreshKey?: number | string
  aiConfigured?: boolean
  compact?: boolean
}>()
const emit = defineEmits<{ changed: []; status: [status: string] }>()
const card = ref<Diagnosis>()
const issue = ref('')
const warning = ref('')
const busy = ref('')
const loading = ref(false)
const confirmed = computed(() => card.value?.status === 'confirmed')
const scope = computed(() => ({ problemId: props.problemId, taskId: props.taskId, username: props.username }))
const address = computed(() => traceUrl(scope.value))
const hint = computed(() => card.value?.status === 'insufficient')
let generation = 0
let alive = true
let queued = false
let poll: ReturnType<typeof setTimeout> | undefined
let polls = 0
const analyzing = computed(() => card.value?.status === 'analyzing')
const byModel = computed(() => card.value?.proposal?.engine === 'model')
function onModelUpdate() {
  polls = 0
  void refresh()
}

function render(result?: Diagnosis) {
  clearTimeout(poll)
  card.value = result
  if (result?.status === 'analyzing') {
    poll = setTimeout(() => void refresh(), ++polls < 4 ? 900 : 2000)
  } else polls = 0
  emit('status', result?.status ?? '')
}

async function refresh() {
  if (!alive || !props.problemId) return
  if (busy.value) { queued = true; return }
  const request = ++generation
  clearTimeout(poll)
  loading.value = true
  issue.value = ''
  try {
    await pendingWrites(scope.value)
    if (request !== generation) return
    const data = await api<Diagnosis>(traceUrl(scope.value, '/analyze'), 'POST')
    if (request === generation) render(data)
  } catch {
    if (request === generation) {
      render()
      issue.value = '暂时读不到调试记录，练习可以继续。'
    }
  } finally { if (request === generation) loading.value = false }
}

function onTrace(e: Event) {
  const detail = (e as CustomEvent).detail
  if (detail?.key !== address.value) return
  warning.value = detail.error ? '刚才的调试摘要未能保存，下面只依据已收到的记录。' : ''
  if (!detail.error) void refresh()
}
onMounted(() => {
  window.addEventListener(traceUpdate, onTrace)
  window.addEventListener(modelUpdate, onModelUpdate)
})
onUnmounted(() => {
  alive = false
  clearTimeout(poll)
  window.removeEventListener(modelUpdate, onModelUpdate)
  generation++
  window.removeEventListener(traceUpdate, onTrace)
})
watch(address, () => {
  busy.value = ''
  warning.value = ''
  queued = false
  render()
  void refresh()
}, { immediate: true })
watch(() => [props.refreshKey, props.aiConfigured], () => { void refresh() })

async function decide(action: 'confirm' | 'dismiss' | 'undo' | 'restore') {
  if (busy.value || loading.value || !card.value) return
  const request = ++generation
  const target = scope.value
  const token = card.value.token
  busy.value = action
  issue.value = ''
  try {
    await pendingWrites(target)
    if (request !== generation) return
    const next = await api<Diagnosis>(traceUrl(target, '/decision'), 'POST', { token, action })
    notifyTrace(target)
    if (request !== generation) return
    // Our own update has already returned the authoritative view, including any AI fallback.
    queued = false
    render(next)
    if (['confirm', 'undo'].includes(action)) emit('changed')
  } catch (error) {
    if (request !== generation) return
    if (error instanceof ApiError && error.status === 409) {
      warning.value = '记录已更新，请核对最新建议。本次操作没有保存。'
      queued = true
    } else {
      issue.value = (error instanceof Error && error.message) || '暂时无法保存，请重试。'
    }
  } finally {
    if (request === generation) {
      busy.value = ''
      if (queued) { queued = false; void refresh() }
    }
  }
}
</script>

<template>
  <section v-if="card || warning || issue" class="diagnosis" aria-label="教练自动分析"
    :class="{ quiet: !card?.proposal, done: confirmed }" :aria-busy="!!busy || loading || analyzing">
    <div v-if="issue || warning" class="attention" role="alert">
      {{ issue || warning }} <button v-if="issue" type="button" @click="refresh">重试</button>
    </div>
    <template v-if="card?.proposal">
      <div class="diagnosis-label">
        <strong v-if="confirmed"><CheckCircle2 :size="16" />已加入长期记忆</strong>
        <strong v-else-if="byModel"><Sparkles :size="16" />{{ card.provider || 'AI' }} 自动分析 · 待确认</strong>
        <strong v-else><ScanSearch :size="16" />教练推测 · 待确认</strong>
        <span>{{ card.proposal.strength }}</span>
        <span v-if="confirmed && byModel">{{ card.provider || 'AI' }} 自动分析</span>
        <span v-else-if="!byModel">{{ card.provider ? '本机分析 · 模型未完成' : '本机分析' }}</span>
      </div>
      <h3>{{ card.proposal.summary }}</h3>
      <div class="proof">
        <div v-for="(item, i) in card.evidence" :key="i">
          <b>{{ item.kind }}</b><span>{{ item.text }}</span>
        </div>
      </div>
      <p v-if="card.proposal.reason" class="reason"><b>判断依据</b>{{ card.proposal.reason }}</p>
      <p class="reminder"><b>{{ confirmed ? '下次提醒' : '确认后提醒' }}</b>{{ card.proposal.check }}</p>
      <p v-if="card.message && !confirmed" class="attention" role="status">{{ card.message }}有新线索或重新保存模型配置后会再分析。</p>
      <div class="decisions">
        <template v-if="!confirmed">
          <button type="button" class="remember" :disabled="!!busy || loading" @click="decide('confirm')">
            <Check :size="15" />{{ busy === 'confirm' ? '正在保存…' : '确认并记住' }}
          </button>
          <button type="button" :disabled="!!busy || loading" @click="decide('dismiss')">忽略</button>
        </template>
        <span class="subject">{{ [card.proposal.topic,card.proposal.category].filter(Boolean).join(' · ') }}</span>
        <button v-if="confirmed" type="button" :disabled="!!busy || loading" @click="decide('undo')">
          <RotateCcw :size="13" />撤销本次记忆
        </button>
      </div>
    </template>
    <div v-else-if="analyzing && card" class="brief working" role="status">
      <Sparkles :size="16" /><strong>{{ card.message }}</strong>
      <span>可以继续写代码，分析完成后会在这里显示。</span>
    </div>
    <div v-else-if="card" class="brief">
      <ScanSearch :size="16" />
      <span>{{ hint && !card.evidence.length && !card.provider && aiConfigured
        ? '有可用的代码改动或测试差异后，AI 会自动分析。'
        : compact && hint && !card.evidence.length ? '改完代码或跑过测试后，我会自动核对错因。' : card.message }}</span>
      <button v-if="card.status === 'dismissed'" type="button" :disabled="!!busy || loading" @click="decide('restore')">重新查看</button>
      <button v-if="card.status === 'muted'" type="button" :disabled="!!busy || loading" @click="decide('undo')">撤销本次记忆</button>
      <details v-if="hint && card.evidence.length">
        <summary>查看已有线索</summary>
        <p v-for="(item,i) in card.evidence" :key="i">{{ item.kind }} · {{ item.text }}</p>
      </details>
    </div>
  </section>
</template>

<style scoped>
.diagnosis {
  --diag-accent: #116657; --diag-fill: #f1faf7; --diag-line: #b7dfd2; --diag-warn: #94400c;
  display: grid; gap: 10px; padding: 16px 18px; min-width: 0;
  border: 1px solid var(--diag-line); background: var(--diag-fill); border-radius: 14px;
  font-size: 13px; line-height: 1.6; color: var(--ink-soft); overflow-wrap: anywhere;
}
:global(:root[data-theme=dark] .diagnosis) {
  --diag-accent: #82dfc6; --diag-fill: #112c2d; --diag-line: #2b554e; --diag-warn: #ffc283;
}
.diagnosis.quiet { background: var(--surface); padding: 10px 12px; border: 1px dashed var(--border); }
.diagnosis :is(h3,p) { margin: 0; line-height: 1.6; }
.diagnosis h3 { font-size: 16px; color: var(--ink); font-weight: 700; }
.diagnosis-label,.diagnosis-label strong,.decisions,.brief,.diagnosis button {
  display: flex; flex-wrap: wrap; gap: 6px 12px; align-items: center;
}
.diagnosis-label strong,.diagnosis button { color: var(--diag-accent); gap: 6px; font-weight: 650; }
.diagnosis-label span,.subject { font-size: 12px; }
.diagnosis-label span { background: var(--surface); border-radius: 6px; padding: 2px 7px; }
.diagnosis button {
  font-size: 13px; line-height: 1.5; padding: 5px 3px; margin: 0; border: 0;
  background: transparent; cursor: pointer; border-radius: 8px;
}
.diagnosis button:disabled { cursor: wait; opacity: .68; }
.diagnosis button:hover:not(:disabled) { text-decoration: underline; }
.diagnosis button:focus-visible, .diagnosis summary:focus-visible { outline: 2px solid var(--diag-accent); outline-offset: 3px; }
.diagnosis .remember { background: #096653; color: #fff; padding: 9px 16px; }
.diagnosis .remember:hover:not(:disabled) { background: #064f42; text-decoration: none; }
.proof { display: grid; gap: 5px; }
.proof div { display: grid; grid-template-columns: 5em minmax(0,1fr); gap: 8px; }
.proof b { font-weight: 500; }
.reason,.proof span { color: var(--ink); }
.reminder { border-top: 1px solid var(--diag-line); padding-top: 10px; }
.working strong,.working svg { color: var(--diag-accent); }
.reason b,.reminder b { color: var(--diag-accent); margin-right: 12px; }
.subject { margin-left: auto; }
.done .subject { margin-left: 0; margin-right: auto; }
.brief span { flex: 1 1 170px; }
.brief details { width: 100%; }
.brief summary { color: var(--diag-accent); cursor: pointer; }
.attention { color: var(--diag-warn); }
.attention button { display: inline; }
@media (max-width: 540px) {
  .diagnosis { padding: 13px; }
  .diagnosis h3 { font-size: 15px; }
  .proof div { gap: 4px; }
}
</style>

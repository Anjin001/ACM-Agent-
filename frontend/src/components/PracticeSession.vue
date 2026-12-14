<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { api, ApiError } from '../api'
import CounterexampleLab from './CounterexampleLab.vue'
import StressWorkbench from './StressWorkbench.vue'
import type { Problem, SyncJob } from '../types'

const props = defineProps<{ taskId: string; username: string; syncStatus: SyncJob['status']; aiConfigured: boolean; openStress?: boolean }>()
const emit = defineEmits<{ back: []; sync: []; saved: []; practice: [taskId: string] }>()
interface Attempt { id: number; verdict: string; createdAt: number }
interface View {
  problem: Problem
  canSync: boolean
  submissions: Attempt[]
  savedReview?: { mistakeNote: string; nextCheck: string; confirmedCause?: string | null } | null
  practice: {
    startedAt: number; finishedAt: number | null; plannedMinutes: number; reason: string
    hints: { text: string; at: number }[]; analysisUsed: boolean; verdict?: string; source?: string; assistance?: string
    reports?: AnalysisReport[]
  }
}
const detail = ref<View>()
const busy = ref(false)
const error = ref('')
const now = ref(Date.now())
let timer: ReturnType<typeof setInterval>
const kind = ref('idea')
const kinds = [{ key: 'idea', label: '没思路' }, { key: 'WA', label: '答案错误' }, { key: 'TLE', label: '运行超时' }]
const reviewOpen = ref(false)
const obstacle = ref('')
const snippet = ref('')
const useModel = ref(false)
const analyzing = ref(false)
const explaining = ref(false)
interface VerificationExample { input: string; expected: string; source: string; reason: string }
interface Verification {
  line: number | null; lineSource: string; constraint: string; estimate: string
  candidate: VerificationExample | null; sample: VerificationExample | null; note: string
}
interface AnalysisResult {
  engine: 'model' | 'rules'
  fallback: boolean
  statementSource: 'codeforces' | 'luogu' | 'unavailable' | 'not_requested'
  statementUrl: string
  diagnosis: string
  nextCheck: string
  findings: {line: number; observation: string; nextCheck: string}[]
  verification?: Verification | null
}
interface AnalysisReport extends AnalysisResult { id: string; at: number; kind: string; parentReportId?: string | null }
interface AnalysisResponse extends AnalysisResult { reportId: string | null; view: View }
const reports = computed(() => detail.value?.practice.reports ?? [])
const selectedReport = ref('')
const transient = ref<{ result: AnalysisResult; kind: string }>()
const currentReport = computed(() => reports.value.find(r => r.id === selectedReport.value) ?? reports.value[0])
const analysis = computed(() => transient.value?.result ?? currentReport.value)
const showingStatement = computed(() => (transient.value?.kind ?? currentReport.value?.kind) === 'statement')
const previousReport = computed(() => !transient.value
  ? reports.value.find(r => r.id === currentReport.value?.parentReportId) : undefined)
const followParent = ref('')
const followQuestion = ref('')
const followBusy = ref(false)
const followBox = ref<HTMLTextAreaElement>()
const labelReport = (report: AnalysisReport) => (report.parentReportId ? '追问 · ' : '') +
  (report.kind === 'statement' ? '题面讲解' : (kinds.find(k => k.key === report.kind)?.label ?? '卡点分析')) + ' · ' +
  new Date(report.at).toLocaleString()
function showReport(id: string) {
  selectedReport.value = id
  transient.value = undefined
}
function selectReport(event: Event) {
  showReport((event.target as HTMLSelectElement).value)
}
async function openFollowUp(report: AnalysisReport) {
  if (followParent.value !== report.id) followQuestion.value = ''
  followParent.value = report.id
  await nextTick()
  followBox.value?.focus()
}
const result = ref('')
const externalHelp = ref('')
const minutes = ref<number | ''>('')
const note = ref('')
const mistakeNote = ref('')
const confirmedCause = ref('')
interface ReviewSuggestion {
  engine: 'model' | 'rules' | 'fallback' | 'no_evidence'
  evidence: { reports: number; hints: number; submissions: number; verdictCounts: Record<string, number>; recentVerdicts: string[] }
  mistakeNote: string
  nextCheck: string
}
const reviewSuggestion = ref<ReviewSuggestion>()
const suggesting = ref(false)
const canInsertSuggestion = computed(() => !!(reviewSuggestion.value &&
  ((!mistakeNote.value.trim() && reviewSuggestion.value.mistakeNote) || (!note.value.trim() && reviewSuggestion.value.nextCheck))))
const keepCode = ref(false)
const draftStatus = ref('')
const draftKey = 'xunlian:practice-draft:v1:' + encodeURIComponent(props.username) + ':' + encodeURIComponent(props.taskId)
let draftReady = false
const recovered = ref(false)
function rawDraft(): string | null {
  try { return localStorage.getItem(draftKey) } catch { return null }
}
function clearDraft() {
  try { localStorage.removeItem(draftKey) } catch { /* storage unavailable */ }
}
function loadDraft() {
  try {
    const raw = localStorage.getItem(draftKey)
    if (!raw) return
    const d = JSON.parse(raw)
    if (!d || !Number.isFinite(d.at) || Date.now() - d.at > 30 * 86400000) { clearDraft(); return }
    if (kinds.some(k => k.key === d.kind)) kind.value = d.kind
    if (typeof d.obstacle === 'string') obstacle.value = d.obstacle.slice(0, 1000)
    if (typeof d.followParent === 'string' && reports.value.some(r => r.id === d.followParent)) {
      followParent.value = d.followParent
      selectedReport.value = d.followParent
      if (typeof d.followQuestion === 'string') followQuestion.value = d.followQuestion.slice(0, 1000)
    }
    keepCode.value = d.keepCode === true
    if (keepCode.value && typeof d.snippet === 'string') snippet.value = d.snippet.slice(0, 4000)
    reviewOpen.value = d.reviewOpen === true
    if (['accepted', 'not_passed', 'unknown'].includes(d.result)) result.value = d.result
    if (['none', 'used', 'unknown'].includes(d.externalHelp)) externalHelp.value = d.externalHelp
    if (Number.isFinite(d.minutes) && d.minutes >= 1 && d.minutes <= 600) minutes.value = d.minutes
    if (typeof d.note === 'string') note.value = d.note.slice(0, 1500)
    if (typeof d.mistakeNote === 'string') mistakeNote.value = d.mistakeNote.slice(0, 400)
    if (typeof d.confirmedCause === 'string') confirmedCause.value = d.confirmedCause.slice(0, 400)
    const suggestion = d.reviewSuggestion
    if (suggestion && ['model', 'rules', 'fallback', 'no_evidence'].includes(suggestion.engine) &&
        Array.isArray(suggestion.evidence?.recentVerdicts) && typeof suggestion.mistakeNote === 'string' &&
        typeof suggestion.nextCheck === 'string') reviewSuggestion.value = suggestion
    draftStatus.value = '已恢复本机草稿'
  } catch { draftStatus.value = '无法读取本机草稿' }
}
watch([kind, obstacle, snippet, keepCode, reviewOpen, result, externalHelp, minutes, note, mistakeNote, confirmedCause, reviewSuggestion, followParent, followQuestion], () => {
  if (!draftReady || !detail.value || detail.value.practice.finishedAt) return
  try {
    localStorage.setItem(draftKey, JSON.stringify({ at: Date.now(), kind: kind.value, obstacle: obstacle.value,
      keepCode: keepCode.value, snippet: keepCode.value ? snippet.value : '', reviewOpen: reviewOpen.value,
      result: result.value, externalHelp: externalHelp.value, minutes: minutes.value,
      note: note.value, mistakeNote: mistakeNote.value, confirmedCause: confirmedCause.value, reviewSuggestion: reviewSuggestion.value,
      followParent: followParent.value, followQuestion: followQuestion.value }))
    draftStatus.value = '草稿已保存到本机浏览器'
  } catch { draftStatus.value = '本机草稿保存失败，请保留当前页面' }
}, { flush: 'sync' })
const base = computed(() => '/practice/' + encodeURIComponent(props.taskId))
const accepted = computed(() => detail.value?.submissions.some(row => row.verdict === 'OK'))
const elapsed = computed(() => {
  const p = detail.value?.practice
  return p ? Math.max(0, Math.floor(((p.finishedAt || now.value) - p.startedAt) / 60000)) : 0
})
const journalReady = computed(() => !!(accepted.value || result.value) && !!externalHelp.value && +minutes.value >= 1 && +minutes.value <= 600)
const verdictLabel = (value: string) => ({
  OK: 'AC · 已通过', WRONG_ANSWER: 'WA · 答案错误', TIME_LIMIT_EXCEEDED: 'TLE · 超时',
  TESTING: '判题中', SUBMITTED: '已提交，待判', PENDING: '等待判题',
}[value] || value)

async function run(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await action() } catch (e) {
    error.value = e instanceof Error ? e.message : '请求失败，请重试'
  } finally { busy.value = false }
}
function refresh() {
  return run(async () => {
    detail.value = await api<View>(base.value)
    if (!draftReady) {
      loadDraft()
      if (detail.value.practice.finishedAt && (note.value || mistakeNote.value || confirmedCause.value)) recovered.value = true
      draftReady = true
    }
  })
}
function hint() {
  return run(async () => {
    detail.value = await api<View>(base.value + '/hints', 'POST', { kind: kind.value, shown: detail.value?.practice.hints.length || 0 })
  })
}
function analyze(mode: 'obstacle' | 'statement' = 'obstacle') {
  return run(async () => {
    explaining.value = mode === 'statement'
    analyzing.value = true
    try {
      const response = await api<AnalysisResponse>(base.value + '/analysis', 'POST', {
        kind: explaining.value ? 'statement' : kind.value,
        code: explaining.value ? '' : snippet.value,
        obstacle: explaining.value ? '' : obstacle.value,
        useModel: props.aiConfigured && (explaining.value || useModel.value),
      })
      detail.value = response.view
      if (response.reportId) {
        transient.value = undefined
        selectedReport.value = response.reportId
      } else {
        transient.value = { result: response, kind: mode }
      }
    } finally {
      analyzing.value = false
    }
  })
}
function sendFollowUp() {
  const parentId = followParent.value
  const question = followQuestion.value.trim()
  if (!parentId || !question || !props.aiConfigured) return
  return run(async () => {
    followBusy.value = true
    try {
      const response = await api<AnalysisResponse>(base.value + '/analysis', 'POST', {
        parentReportId: parentId, obstacle: question, code: snippet.value, useModel: true,
      })
      detail.value = response.view
      if (response.reportId) {
        showReport(response.reportId)
        followQuestion.value = ''
        followParent.value = ''
      }
    } finally {
      followBusy.value = false
    }
  })
}
function draftReview() {
  return run(async () => {
    suggesting.value = true
    try {
      reviewSuggestion.value = await api<ReviewSuggestion>(base.value + '/review-draft', 'POST', { useModel: props.aiConfigured })
    } finally {
      suggesting.value = false
    }
  })
}
function insertSuggestion() {
  const suggestion = reviewSuggestion.value
  if (!suggestion) return
  if (!mistakeNote.value.trim()) mistakeNote.value = suggestion.mistakeNote
  if (!note.value.trim()) note.value = suggestion.nextCheck
  reviewOpen.value = true
}
function finish() {
  return run(async () => {
    const sentDraft = rawDraft()
    const submission = {
      result: accepted.value ? 'accepted' : result.value, externalHelp: externalHelp.value,
      minutes: minutes.value, note: note.value, mistakeNote: mistakeNote.value, confirmedCause: confirmedCause.value,
    }
    try {
      detail.value = await api<View>(base.value + '/finish', 'POST', submission)
      if (rawDraft() === sentDraft && note.value === submission.note && mistakeNote.value === submission.mistakeNote
          && confirmedCause.value === submission.confirmedCause && minutes.value === submission.minutes
          && externalHelp.value === submission.externalHelp) clearDraft()
      else {
        loadDraft()
        recovered.value = true
      }
      emit('saved')
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) {
        detail.value = await api<View>(base.value)
        if (detail.value.practice.finishedAt) recovered.value = true
      }
      throw e
    }
  })
}
watch(() => props.syncStatus, (status, previous) => {
  if (previous === 'running' && status === 'success') void refresh()
})
onMounted(() => { void refresh(); timer = setInterval(() => { now.value = Date.now() }, 1000) })
onUnmounted(() => clearInterval(timer))
</script>

<template>
  <div class="practice-page">
    <button class="text-button back-link" @click="emit('back')">← 周训练计划</button>
    <p v-if="error" class="practice-alert" role="alert">{{ error }} <button class="text-button" @click="refresh">刷新练习</button></p>
    <p v-if="!detail && !error" role="status">正在读取练习……</p>
    <template v-if="detail">
      <header class="panel practice-hero">
        <div>
          <span class="section-kicker">01 · 做题　/　{{ detail.problem.platform }} {{ detail.problem.code }}</span>
          <h1>{{ detail.problem.title }}</h1>
          <p v-if="detail.practice.reason">{{ detail.practice.reason }}</p>
          <div class="practice-meta"><span>建议 {{ detail.practice.plannedMinutes }} 分钟</span><span>已过 {{ elapsed }} 分钟</span></div>
        </div>
        <a class="button secondary" :href="detail.problem.url" target="_blank" rel="noopener noreferrer">去原站做题 ↗</a>
      </header>

      <CounterexampleLab v-if="detail.problem.id === 'CF-706-B'" :task-id="taskId" :username="username" :lab="detail.practice.reason === '反例实验题，不改变你的周计划。'" @practice="emit('practice', $event)" />
      <StressWorkbench :task-id="taskId" :username="username" :problem-code="detail.problem.code" :ai-configured="aiConfigured" :initial-open="openStress" />
      <div class="practice-columns">
        <section v-if="!detail.practice.finishedAt || reports.length || detail.practice.hints.length" class="panel practice-card practice-coach">
          <template v-if="!detail.practice.finishedAt">
          <div class="practice-title">
            <span class="section-kicker">02 · 卡点求助</span>
            <h2>读题与卡点求助</h2>
            <p>不用复制题面，也不用先提交。AI 会尝试读取当前 CF 题的公开题面、输入输出和样例。</p>
            <div v-if="aiConfigured" class="statement-action">
              <button class="button secondary" type="button" :disabled="busy" @click="analyze('statement')">{{ analyzing && explaining ? '正在读取题面并讲解…' : '让 AI 解释题面' }}</button>
              <small>只把当前公开题面发给已配置的模型，不发送下面的描述或代码。</small>
            </div>
            <p v-else class="fineprint">在个人设置配置模型后，可让 AI 解释题面。下方仍可用本地规则检查。</p>
          </div>

          <form class="practice-fields" @submit.prevent="analyze('obstacle')">
            <fieldset class="kind-picker">
              <legend>当前卡点</legend>
              <label v-for="item in kinds" :key="item.key" :class="{ chosen: kind === item.key }">
                <input type="radio" v-model="kind" name="practice-kind" :value="item.key" />{{ item.label }}
              </label>
            </fieldset>
            <label>卡点描述
              <textarea v-model="obstacle" maxlength="1000" rows="3" placeholder="例：只有最后一个元素符合条件时，我的二分却返回了 -1。" />
            </label>
            <label>代码片段（可选）
              <textarea class="code-input" v-model="snippet" maxlength="4000" rows="6" spellcheck="false" placeholder="// 只粘贴与你的卡点有关的几行" />
            </label>
            <label v-if="aiConfigured" class="model-choice">
              <input type="checkbox" v-model="useModel" />
              一并使用 AI 分析卡点（发送当前公开题面、本次描述和所贴代码）
            </label>
            <label class="model-choice">
              <input type="checkbox" v-model="keepCode" />
              把代码片段也保存在本机浏览器
            </label>
            <p class="fineprint">讲解和分析结果会留在本次练习。描述和复盘草稿只留在本机浏览器；代码草稿默认不保存。不会自动读取编辑器或提交。</p>
            <p v-if="draftStatus" class="fineprint" aria-live="polite">{{ draftStatus }}</p>
            <div class="practice-actions">
              <button class="button primary" :disabled="busy || (!obstacle.trim() && !snippet.trim())" type="submit">{{ busy && analyzing && !explaining ? '正在分析…' : '分析卡点' }}</button>
              <button class="text-button" :disabled="busy || detail.practice.hints.length >= 3" type="button" @click="hint">
                {{ detail.practice.hints.length ? '再给一条提示' : '只要一条提示' }}
              </button>
            </div>
          </form>
          </template>

          <div v-if="reports.length" class="practice-history">
            <label>陪练记录（{{ reports.length }}）
              <select :value="transient ? '' : currentReport?.id" @change="selectReport">
                <option v-if="transient" value="" disabled>本次请求未生成讲解</option>
                <option v-for="report in reports" :key="report.id" :value="report.id">{{ labelReport(report) }}</option>
              </select>
            </label>
            <small>按本次练习保存最近 10 条，退出后仍可查看。</small>
          </div>
          <div v-if="analysis" class="coach-result" aria-live="polite">
            <span class="coach-source">{{ analysis.engine === 'model' ? (showingStatement ? 'AI 读题' : 'AI 分析') : showingStatement ? '本次未生成讲解' : analysis.fallback ? 'AI 未返回可用结果 · 本地规则' : '本地规则' }}</span>
            <a v-if="analysis.statementUrl" class="statement-source" :href="analysis.statementUrl" target="_blank" rel="noopener noreferrer">题面来源：{{ analysis.statementSource === 'codeforces' ? 'Codeforces' : '洛谷镜像' }} ↗</a>
            <p v-else-if="analysis.statementSource === 'unavailable' && !showingStatement" class="fineprint">未读到题面，本次分析只基于你输入的材料。</p>
            <h3>{{ showingStatement ? '题目在问什么' : '先检查这里' }}</h3>
            <p>{{ analysis.diagnosis }}</p>
            <h3>{{ showingStatement && analysis.engine === 'model' ? '样例怎么走' : '你可以马上试' }}</h3>
            <p>{{ analysis.nextCheck }}</p>
            <div v-if="analysis.verification" class="verification">
              <h3>可验证的检查</h3>
              <p v-if="analysis.verification.line"><strong>第 {{ analysis.verification.line }} 行</strong>（当次粘贴片段；{{ analysis.verification.lineSource === 'model' ? 'AI 建议检查' : '本地规则定位' }}）</p>
              <p v-if="analysis.verification.constraint"><strong>题面约束：</strong>{{ analysis.verification.constraint }}</p>
              <p v-if="analysis.verification.estimate"><strong>操作次数估算：</strong>{{ analysis.verification.estimate }}</p>
              <div v-for="(example, index) in [analysis.verification.candidate, analysis.verification.sample]" :key="index">
                <div v-if="example" class="verification-case">
                  <strong>{{ example.source === 'model' ? 'AI 拟的最小检查用例（未运行，需手算核对）' : '公开题面样例' }}</strong>
                  <div class="verification-io">
                    <div><span>输入</span><pre>{{ example.input }}</pre></div>
                    <div><span>预期输出</span><pre>{{ example.expected }}</pre></div>
                  </div>
                  <p>{{ example.reason }}</p>
                </div>
              </div>
              <p class="fineprint">{{ analysis.verification.note }}</p>
            </div>
            <details v-if="analysis.findings.length">
              <summary>查看代码检查线索（{{ analysis.findings.length }}）</summary>
              <ul><li v-for="(finding, index) in analysis.findings" :key="index">第 {{ finding.line }} 行 · {{ finding.observation }}</li></ul>
            </details>
            <div v-if="!transient && currentReport" class="follow-up">
              <button v-if="previousReport" class="text-button" type="button" :disabled="busy" @click="showReport(previousReport.id)">查看追问上一条</button>
              <button v-if="aiConfigured && !detail.practice.finishedAt && followParent !== currentReport.id" class="button secondary" type="button" :disabled="busy" @click="openFollowUp(currentReport)">接着这条追问</button>
              <form v-if="aiConfigured && !detail.practice.finishedAt && followParent === currentReport.id" class="practice-fields" @submit.prevent="sendFollowUp">
                <label>追问内容<textarea ref="followBox" v-model="followQuestion" rows="3" maxlength="1000" placeholder="例如：只有最后一个元素满足条件，怎么手算它的预期输出？" /></label>
                <p class="fineprint">会发送这条问题、当前填写的代码片段和这条记录的相关分析给已配置的 AI。不发送其他题或以前的原始代码。</p>
                <div class="practice-actions">
                  <button class="button primary" type="submit" :disabled="busy || !followQuestion.trim()">{{ followBusy ? '正在回答…' : '发给 AI 追问' }}</button>
                  <button class="text-button" type="button" :disabled="busy" @click="followParent = ''; followQuestion = ''">取消追问</button>
                </div>
              </form>
            </div>
          </div>

          <div v-if="detail.practice.hints.length" class="coach-result">
            <h3>已解锁的提示</h3>
            <ol><li v-for="(item,index) in detail.practice.hints" :key="index">{{ item.text }}</li></ol>
          </div>
        </section>

        <aside class="practice-sidebar">
          <section class="panel practice-card submission-card">
            <div class="practice-title">
              <span class="section-kicker">判题记录</span>
              <h2>提交结果</h2>
              <p v-if="!detail.submissions.length">{{ detail.canSync ? '还没有匹配到这次练习的提交。' : '暂无原站提交；复盘时可以手动记录。' }}</p>
            </div>
            <ul v-if="detail.submissions.length" class="submission-list">
              <li v-for="row in detail.submissions" :key="row.id"><span>{{ verdictLabel(row.verdict) }}</span><time>{{ new Date(row.createdAt * 1000).toLocaleTimeString() }}</time></li>
            </ul>
            <button v-if="detail.canSync" class="button secondary" :disabled="busy || syncStatus === 'running'" @click="emit('sync')">{{ syncStatus === 'running' ? '正在同步…' : '同步 CF 提交' }}</button>
          </section>

          <section v-if="detail.practice.finishedAt" class="panel practice-card" role="status">
            <span class="section-kicker">03 · 复盘</span>
            <h2>{{ recovered ? '已有一份保存的复盘' : '复盘已保存' }}</h2>
            <section v-if="recovered" class="coach-result recovery-note">
              <h3>本机有未保存的修改</h3>
              <p>这些内容没有写入复盘或教练记忆。可以复制，或者手动丢弃本机副本。</p>
              <p v-if="note">复盘：{{ note }}</p>
              <p v-if="mistakeNote">待核对：{{ mistakeNote }}</p>
              <p v-if="confirmedCause">错因：{{ confirmedCause }}</p>
              <p v-if="minutes">用时：{{ minutes }} 分钟</p>
              <button class="text-button" type="button" @click="clearDraft(); recovered = false">丢弃本机副本</button>
            </section>
            <p>{{ detail.practice.verdict === 'accepted' ? '已通过' : detail.practice.verdict === 'not_passed' ? '未通过' : '结果待确认' }} · {{ detail.practice.source === 'codeforces' ? 'CF 提交' : detail.practice.source === 'ambiguous' ? 'CF 已通过，练习归属不确定' : detail.practice.source === 'self_report' ? '自报' : '来源未确认' }}</p>
            <p>{{ detail.practice.assistance === 'used' ? '用过帮助' : detail.practice.source !== 'ambiguous' && detail.practice.assistance === 'none' ? '自报未用帮助' : '独立性未确认' }}</p>
            <div v-if="detail.savedReview?.mistakeNote || detail.savedReview?.nextCheck || detail.savedReview?.confirmedCause" class="coach-result">
              <template v-if="detail.savedReview?.mistakeNote">
                <h3>{{ detail.savedReview.confirmedCause == null ? '本次记下的问题' : '待核对的问题' }}</h3><p>{{ detail.savedReview.mistakeNote }}</p>
              </template>
              <template v-if="detail.savedReview?.confirmedCause">
                <h3>已确认错因</h3><p>{{ detail.savedReview.confirmedCause }}</p>
              </template>
              <template v-if="detail.savedReview?.nextCheck">
                <h3>下次要做的检查</h3><p>{{ detail.savedReview.nextCheck }}</p>
              </template>
            </div>
          </section>
          <section v-else class="panel practice-card">
            <div class="practice-title">
              <span class="section-kicker">03 · 复盘</span>
              <h2>训练复盘</h2>
              <p>结合本次陪练和已同步的提交，找一个值得复查的卡点。</p>
            </div>
            <div class="review-actions">
              <button class="button primary" type="button" :disabled="busy || syncStatus === 'running'" @click="draftReview">
                {{ suggesting ? '正在分析…' : aiConfigured ? 'AI 生成复盘草稿' : '从记录生成复盘草稿' }}
              </button>
              <button class="text-button" type="button" :aria-expanded="reviewOpen" @click="reviewOpen = !reviewOpen">{{ reviewOpen ? '收起复盘' : '写复盘' }}</button>
            </div>
            <p v-if="aiConfigured" class="fineprint">点击后会向已配置的模型发送题名、陪练分析结果和判题状态，不发送编辑器内容、源码输入或未保存的表单。</p>
            <div v-if="reviewSuggestion" class="coach-result review-suggestion" aria-live="polite">
              <p v-if="reviewSuggestion.engine === 'no_evidence'">目前还没有可用记录。先做一次卡点分析，或同步本次 CF 提交，再来生成草稿。</p>
              <template v-else>
                <span class="coach-source">{{ reviewSuggestion.engine === 'model' ? 'AI 草稿' : reviewSuggestion.engine === 'fallback' ? 'AI 未返回 · 本地草稿' : '本地草稿' }}</span>
                <h3>依据</h3>
                <p>{{ reviewSuggestion.evidence.reports }} 条陪练记录 · {{ reviewSuggestion.evidence.hints }} 条提示 · {{ reviewSuggestion.evidence.submissions }} 次已同步提交</p>
                <p v-if="reviewSuggestion.evidence.recentVerdicts.length" class="verdict-trail">最近判题：{{ reviewSuggestion.evidence.recentVerdicts.join(' → ') }}</p>
                <p v-else class="fineprint">没有匹配到已同步的提交，不判断是否通过。</p>
                <h3>可能的问题（待核对）</h3>
                <p>{{ reviewSuggestion.mistakeNote }}</p>
                <h3>下次怎么检查</h3>
                <p>{{ reviewSuggestion.nextCheck }}</p>
                <button class="button secondary" type="button" :disabled="!canInsertSuggestion || busy" @click="insertSuggestion">填入复盘空白项</button>
                <p class="fineprint">不会覆盖你写过的内容，不会自动保存复盘或结束练习。</p>
              </template>
            </div>
            <form v-if="reviewOpen" class="practice-fields review-form" @submit.prevent="finish">
              <p v-if="accepted">本次 CF 提交已确认 AC。</p>
              <label v-else>结果（自报）
                <select v-model="result" required><option disabled value="">请选择</option><option value="accepted">已通过</option><option value="not_passed">尚未通过</option><option value="unknown">暂不确定</option></select>
              </label>
              <label>是否用了外部帮助？
                <select v-model="externalHelp" required><option disabled value="">请选择</option><option value="none">没有</option><option value="used">参考了题解或其他帮助</option><option value="unknown">无法确认</option></select>
              </label>
              <p v-if="detail.practice.analysisUsed || detail.practice.hints.length" class="fineprint">本页已记录使用帮助，不会计为独立完成。</p>
              <label>实际练习用时（分钟）<input v-model.number="minutes" type="number" min="1" max="600" required /></label>
              <label>待核对的问题（选填）<textarea v-model="mistakeNote" maxlength="400" rows="2" /></label>
              <label>下次怎么检查？（选填）<textarea v-model="note" maxlength="1500" rows="3" /></label>
              <label>已确认错因（选填）<textarea v-model="confirmedCause" maxlength="400" rows="2" placeholder="例如：用 n=1 复现后，确认循环漏了最后一个元素" /></label>
              <p class="fineprint">只有你填的已确认错因才会用于错因统计和周计划，AI 草稿不会填这项。</p>
              <button class="button primary" :disabled="busy || !journalReady" type="submit">保存并结束</button>
            </form>
          </section>
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped>
.practice-page { display:grid; gap:1rem; max-width:69rem; margin:0 auto; }
.back-link { justify-self:start; }
.practice-hero { display:flex; align-items:center; justify-content:space-between; gap:1.25rem; padding:1.25rem 1.5rem; }
.practice-hero h1 { margin:.45rem 0; overflow-wrap:anywhere; }
.practice-meta { display:flex; gap:.55rem; flex-wrap:wrap; margin-top:.65rem; }
.practice-meta span,.coach-source { display:inline-block; border-radius:2rem; padding:.25rem .65rem; background:#edf3ff; color:#254684; font-size:.78rem; font-weight:600; }
.practice-columns { display:grid; grid-template-columns:minmax(0,1fr) minmax(15rem,21rem); align-items:start; gap:1rem; }
.practice-sidebar { display:grid; gap:1rem; min-width:0; }
.practice-card { padding:1.15rem 1.3rem; min-width:0; }
.practice-coach { border-top:3px solid #3867dc; }
.practice-title h2 { margin:.35rem 0; }
.practice-title p,.fineprint,.practice-hero p { margin:.35rem 0 .75rem; color:#526277; }
.practice-fields { display:grid; gap:.85rem; }
.practice-fields label:not(.model-choice):not(.kind-picker label) { display:grid; gap:.35rem; }
.practice-fields select,.practice-fields input[type="number"],.practice-fields textarea { width:100%; }
.practice-fields .code-input { font-family:Consolas,monospace; }
.practice-actions { display:flex; align-items:center; flex-wrap:wrap; gap:.8rem; }
.kind-picker { display:flex; gap:.4rem; flex-wrap:wrap; padding:0; border:0; margin:0; }
.kind-picker legend { margin-bottom:.45rem; font-weight:600; }
.kind-picker label { display:flex; align-items:center; gap:.35rem; padding:.4rem .65rem; border:1px solid #d6deeb; border-radius:.55rem; cursor:pointer; }
.kind-picker .chosen { border-color:#426ada; background:#edf3ff; }
.model-choice { display:flex; align-items:flex-start; gap:.55rem; }
.practice-fields .model-choice input[type="checkbox"] { width:1rem; min-width:1rem; height:1rem; min-height:0; margin:.18rem 0 0; padding:0; flex:none; }
.statement-action { display:flex; flex-wrap:wrap; align-items:center; gap:.45rem .75rem; margin:.65rem 0 1rem; }
.statement-action small,.statement-source { font-size:.8rem; color:#526277; }
.statement-source { margin-left:.55rem; }
.practice-history { margin-top:1.15rem; }
.practice-history label { display:grid; gap:.35rem; font-weight:600; }
.practice-history select { width:100%; font-weight:400; }
.practice-history small { color:#526277; }
.fineprint { font-size:.85rem; }
.coach-result { background:#f5f8ff; border:1px solid #dce6ff; border-radius:.75rem; margin-top:1rem; padding:1rem; overflow-wrap:anywhere; }
.coach-result h3 { margin:.55rem 0 .25rem; font-size:1rem; }
.coach-result p { margin:.35rem 0 .65rem; }
.coach-result ol,.coach-result ul { padding-left:1.2rem; }
.verification,.follow-up { border-top:1px solid #dce6ff; margin-top:.85rem; padding-top:.7rem; }
.verification-case { margin-top:.65rem; }
.verification-io { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:.55rem; }
.verification-io pre { white-space:pre-wrap; overflow-wrap:anywhere; margin:.25rem 0; padding:.5rem; background:white; border-radius:.35rem; }
.follow-up,.follow-up form { display:grid; gap:.5rem; }
.follow-up > button { justify-self:start; }
@media(max-width:480px) { .verification-io { grid-template-columns:1fr; } }
.submission-list { list-style:none; padding:0; }
.submission-list li { display:flex; justify-content:space-between; gap:.5rem; border-bottom:1px solid #e4eaf3; padding:.45rem 0; }
.submission-list time { white-space:nowrap; }
.review-actions { display:flex; flex-wrap:wrap; align-items:center; gap:.65rem; }
.review-suggestion .verdict-trail { color:#254684; }
.review-suggestion .fineprint { margin-top:.5rem; }
.review-form { margin-top:.85rem; }
.practice-alert { background:#fff2f0; padding:.7rem .9rem; border-radius:.55rem; }
@media(max-width:880px) { .practice-columns { grid-template-columns:minmax(0,1fr); } }
@media(max-width:540px) { .practice-hero { flex-direction:column; align-items:flex-start; } }
</style>

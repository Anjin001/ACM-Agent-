<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  ArrowLeft,
  ArrowUpRight,
  BookOpen,
  Check,
  CheckCircle2,
  Clock3,
  Copy,
  FileText,
  FlaskConical,
  HelpCircle,
  Lightbulb,
  MessageSquare,
  Pause,
  Play,
  RefreshCw,
  Send,
  Sparkles,
  Terminal,
  Timer,
} from 'lucide-vue-next'
import { api, ApiError } from '../api'
import { practiceCoach, practiceLabels, practiceMinutes, type ObstacleKind } from '../utils/practiceCoach'
import CounterexampleLab from './CounterexampleLab.vue'
import StressWorkbench from './StressWorkbench.vue'
import RecallExampleForm from './RecallExampleForm.vue'
import CodeEditor from './CodeEditor.vue'
import DiagnosisCard from './DiagnosisCard.vue'
import { detectEdits, editSignal } from '../../../desktop/debug-trace.mjs'
import { reportSignal } from '../utils/diagnosis'
import { cfRank } from '../utils/cf'
import type { CapturedProblem } from '../desktop'
import type { ExampleSeed, Problem, RecallDeck, RecallExample, SyncJob } from '../types'

const props = defineProps<{
  taskId: string
  username: string
  syncStatus: SyncJob['status']
  aiConfigured: boolean
  openStress?: boolean
  origin?: 'home' | 'ability' | 'library'
  demo?: boolean
}>()

const emit = defineEmits<{
  back: []
  profile: [problemId: string]
  sync: []
  saved: []
  memory: []
  practice: [taskId: string]
  'send-to-runner': [payload: CapturedProblem]
}>()

interface Attempt {
  id: number
  verdict: string
  createdAt: number
}
interface View {
  problem: Problem
  canSync: boolean
  submissions: Attempt[]
  moment?: {
    key: string
    code: string
    cue: string
    scheduled: boolean
    result: 'verified' | 'repeated' | 'assisted' | 'unconfirmed' | 'new' | 'stable' | ''
    validations: number
    cause: string
    feedbackId: string
    example: RecallExample | null
  } | null
  savedReview?: { minutes?: number; mistakeNote: string; nextCheck: string; confirmedCause?: string | null; confirmedTopic?: string | null } | null
  practice: {
    startedAt: number
    finishedAt: number | null
    plannedMinutes: number
    reviewClaimId?: string | null
    reason: string
    hints: { text: string; at: number }[]
    analysisUsed: boolean
    reviewAdviceAt?: number | null
    verdict?: string
    source?: string
    assistance?: string
    reports?: AnalysisReport[]
  }
}
interface VerificationExample {
  input: string
  expected: string
  source: string
  reason: string
}
interface Verification {
  line: number | null
  lineSource: string
  constraint: string
  estimate: string
  candidate: VerificationExample | null
  sample: VerificationExample | null
  note: string
}
interface AnalysisResult {
  engine: 'model' | 'rules'
  fallback: boolean
  statementSource: 'codeforces' | 'luogu' | 'unavailable' | 'not_requested'
  statementUrl: string
  diagnosis: string
  nextCheck: string
  findings: { line: number; observation: string; nextCheck: string }[]
  verification?: Verification | null
}
interface AnalysisReport extends AnalysisResult {
  id: string
  at: number
  kind: string
  parentReportId?: string | null
}
interface AnalysisResponse extends AnalysisResult {
  reportId: string | null
  view: View
}
interface ReviewSuggestion {
  engine: 'model' | 'rules' | 'fallback' | 'no_evidence'
  evidence: {
    reports: number
    hints: number
    submissions: number
    verdictCounts: Record<string, number>
    recentVerdicts: string[]
  }
  mistakeNote: string
  nextCheck: string
}
interface StatementPayload {
  text: string
  source: string
  url: string
  samples: { input: string; expected: string }[]
}

const detail = ref<View>()
const busy = ref(false)
const error = ref('')
const activeWorkspaceTab = ref<'coach' | 'stress' | 'review'>(props.openStress ? 'stress' : 'coach')

// Interactive focus timer (elapsed / pause / 25m pomodoro)
const timerPaused = ref(false)
const timerMode = ref<'elapsed' | 'pomodoro'>('elapsed')
const activeSeconds = ref(0)
const pomodoroRemaining = ref(25 * 60)
let timer: ReturnType<typeof setInterval>

// In-app statement reader
const statementOpen = ref(false)
const statementLoading = ref(false)
const statementData = ref<StatementPayload | null>(null)
const statementError = ref('')
const copiedSampleIdx = ref<number | null>(null)

// Coach & code editor state
const kind = ref<ObstacleKind>('idea')
const kinds: { key: ObstacleKind; label: string }[] = [
  { key: 'idea', label: '没思路' },
  { key: 'WA', label: '答案错误 (WA)' },
  { key: 'TLE', label: '运行超时 (TLE)' },
]
const reviewOpen = ref(false)
const obstacle = ref('')
const snippet = ref('')
// Snapshots live only for the current editor instance. Never persist source when the
// user has not opted in to local drafts. Ignore the initial paste and empty buffers.
let baseline = ''
let editTimer: ReturnType<typeof setTimeout> | undefined
const diagnosisRevision = ref(0)
const traceKey = computed(() => [diagnosisRevision.value, reports.value.length, detail.value?.practice.finishedAt,
  ...(detail.value?.submissions.map(row => row.id + row.verdict) ?? [])].join('|'))
function flushEdit() {
  clearTimeout(editTimer)
  const next = snippet.value
  const view = detail.value
  if (!view || props.demo || view.practice.finishedAt || !draftReady || !next.trim()) return
  const edits = detectEdits(baseline, next)
  baseline = next
  reportSignal({ problemId: view.problem.id, taskId: props.taskId, username: props.username }, editSignal(edits))
}
watch(snippet, next => {
  clearTimeout(editTimer)
  if (!next.trim() || props.demo) return
  if (!baseline || !draftReady) { baseline = next; return }
  editTimer = setTimeout(flushEdit, 1000)
}, { flush: 'sync' })
watch(activeWorkspaceTab, () => {
  flushEdit()
  diagnosisRevision.value++
})
function sendLinked(payload: CapturedProblem) {
  flushEdit()
  if (!detail.value) return
  emit('send-to-runner', props.demo || payload.source === 'demo' ? payload : {
    ...payload, source: 'practice-linked', id: detail.value.problem.id, practiceUsername: props.username, practiceTaskId: props.taskId,
  })
}
const highlightedLine = ref<number | null>(null)
const snippetEditorRef = ref<InstanceType<typeof CodeEditor> | null>(null)
// Explicit, separate full-snippet help. Automatic diagnosis only needs redacted signals.
const useModel = ref(props.aiConfigured)
watch(() => props.aiConfigured, value => { useModel.value = value })
const analyzing = ref(false)
const explaining = ref(false)

const reports = computed(() => detail.value?.practice.reports ?? [])
const selectedReport = ref('')
const transient = ref<{ result: AnalysisResult; kind: string }>()
const currentReport = computed(() => reports.value.find((r) => r.id === selectedReport.value) ?? reports.value[0])
const analysis = computed(() => transient.value?.result ?? currentReport.value)
const showingStatement = computed(() => (transient.value?.kind ?? currentReport.value?.kind) === 'statement')
const previousReport = computed(() =>
  !transient.value ? reports.value.find((r) => r.id === currentReport.value?.parentReportId) : undefined,
)
const followParent = ref('')
const followQuestion = ref('')
const followBusy = ref(false)
const attachFollowCode = ref(false)
watch([snippet, followParent], () => { attachFollowCode.value = false })
const followBox = ref<HTMLTextAreaElement>()

const result = ref('unknown')
const externalHelp = ref('unknown')
const archiveOpen = ref(false)
const diagnosisStatus = ref('')
// Keep the running suggestion out of the saved draft until the learner overrides it.
const manualMinutes = ref<number | '' | null>(null)
const minutes = computed<number | ''>({
  get: () => practiceMinutes(activeSeconds.value, manualMinutes.value),
  set: value => { manualMinutes.value = value },
})
const note = ref('')
const mistakeNote = ref('')
const confirmedCause = ref('')
const confirmedTopic = ref('')
const canChooseTopic = computed(() =>
  !!confirmedCause.value.trim() && !detail.value?.practice.reviewClaimId && (detail.value?.problem.tags.length ?? 0) > 1,
)
const checkedTarget = ref(false)
const reviewSuggestion = ref<ReviewSuggestion>()
const suggesting = ref(false)
const keepCode = ref(false)
const draftStatus = ref('')
const recovered = ref(false)
let draftReady = false

const draftKey =
  'xunlian:practice-draft:v1:' + encodeURIComponent(props.username) + ':' + encodeURIComponent(props.taskId)

const canInsertSuggestion = computed(
  () =>
    !!(
      reviewSuggestion.value &&
      ((!mistakeNote.value.trim() && reviewSuggestion.value.mistakeNote) ||
        (!note.value.trim() && reviewSuggestion.value.nextCheck))
    ),
)

const labelReport = (report: AnalysisReport) =>
  (report.parentReportId ? '追问 · ' : '') +
  (report.kind === 'statement' ? '题面讲解' : (kinds.find((k) => k.key === report.kind)?.label ?? '卡点分析'))

function showReport(id: string) {
  selectedReport.value = id
  transient.value = undefined
  activeWorkspaceTab.value = 'coach'
}

function focusLine(line: number) {
  highlightedLine.value = line
  snippetEditorRef.value?.scrollToLine(line)
}

async function openFollowUp(report: AnalysisReport) {
  if (followParent.value !== report.id) followQuestion.value = ''
  followParent.value = report.id
  await nextTick()
  followBox.value?.focus()
}

function rawDraft(): string | null {
  try {
    return localStorage.getItem(draftKey)
  } catch {
    return null
  }
}

function clearDraft() {
  try {
    localStorage.removeItem(draftKey)
  } catch {
    /* storage unavailable */
  }
}

function loadDraft() {
  try {
    const raw = localStorage.getItem(draftKey)
    if (!raw) return
    const d = JSON.parse(raw)
    if (!d || !Number.isFinite(d.at) || Date.now() - d.at > 30 * 86400000) {
      clearDraft()
      return
    }
    if (kinds.some((k) => k.key === d.kind)) kind.value = d.kind
    if (typeof d.obstacle === 'string') obstacle.value = d.obstacle.slice(0, 1000)
    if (typeof d.followParent === 'string' && reports.value.some((r) => r.id === d.followParent)) {
      followParent.value = d.followParent
      selectedReport.value = d.followParent
      if (typeof d.followQuestion === 'string') followQuestion.value = d.followQuestion.slice(0, 1000)
    }
    keepCode.value = d.keepCode === true
    if (keepCode.value && typeof d.snippet === 'string') snippet.value = d.snippet.slice(0, 4000)
    if (['accepted', 'not_passed', 'unknown'].includes(d.result)) result.value = d.result
    if (['none', 'used', 'unknown'].includes(d.externalHelp)) externalHelp.value = d.externalHelp
    // Older drafts did not distinguish an estimate from an edit. Preserve the saved value.
    if (Number.isInteger(d.minutes) && d.minutes >= 1 && d.minutes <= 600) manualMinutes.value = d.minutes
    if (typeof d.note === 'string') note.value = d.note.slice(0, 1500)
    if (typeof d.mistakeNote === 'string') mistakeNote.value = d.mistakeNote.slice(0, 400)
    checkedTarget.value = d.checkedTarget === true
    if (typeof d.confirmedCause === 'string') confirmedCause.value = d.confirmedCause.slice(0, 400)
    if (typeof d.confirmedTopic === 'string' && detail.value?.problem.tags.includes(d.confirmedTopic))
      confirmedTopic.value = d.confirmedTopic
    const suggestion = d.reviewSuggestion
    if (
      suggestion &&
      ['model', 'rules', 'fallback', 'no_evidence'].includes(suggestion.engine) &&
      Array.isArray(suggestion.evidence?.recentVerdicts) &&
      typeof suggestion.mistakeNote === 'string' &&
      typeof suggestion.nextCheck === 'string'
    ) {
      reviewSuggestion.value = suggestion
    }
    draftStatus.value = '已恢复本机草稿'
  } catch {
    draftStatus.value = '无法读取本机草稿'
  }
}

watch(
  [
    kind,
    obstacle,
    snippet,
    keepCode,
    reviewOpen,
    result,
    externalHelp,
    manualMinutes,
    note,
    mistakeNote,
    confirmedCause,
    confirmedTopic,
    checkedTarget,
    reviewSuggestion,
    followParent,
    followQuestion,
  ],
  () => {
    if (!draftReady || !detail.value || detail.value.practice.finishedAt) return
    try {
      localStorage.setItem(
        draftKey,
        JSON.stringify({
          at: Date.now(),
          kind: kind.value,
          obstacle: obstacle.value,
          keepCode: keepCode.value,
          snippet: keepCode.value ? snippet.value : '',
          reviewOpen: reviewOpen.value,
          result: result.value,
          externalHelp: externalHelp.value,
          minutes: manualMinutes.value,
          note: note.value,
          mistakeNote: mistakeNote.value,
          confirmedCause: confirmedCause.value,
          confirmedTopic: canChooseTopic.value ? confirmedTopic.value : '',
          checkedTarget: checkedTarget.value,
          reviewSuggestion: reviewSuggestion.value,
          followParent: followParent.value,
          followQuestion: followQuestion.value,
        }),
      )
      draftStatus.value = '草稿已自动保存'
    } catch {
      draftStatus.value = '本机草稿保存失败，请保留当前页面'
    }
  },
  { flush: 'sync' },
)

const base = computed(() => '/practice/' + encodeURIComponent(props.taskId))
const coach = computed(() => practiceCoach<View, AnalysisResponse, ReviewSuggestion>(base.value, api))
const accepted = computed(() => detail.value?.submissions.some((row) => row.verdict === 'OK'))
const formattedTimer = computed(() => {
  const secs = timerMode.value === 'pomodoro' ? pomodoroRemaining.value : activeSeconds.value
  const mm = String(Math.floor(secs / 60)).padStart(2, '0')
  const ss = String(secs % 60).padStart(2, '0')
  return `${mm}:${ss}`
})
const summary = computed(() => practiceLabels(detail.value?.practice ?? {}))
const journalReady = computed(
  () => (accepted.value || ['not_passed', 'accepted'].includes(result.value)) && !!externalHelp.value && Number.isInteger(minutes.value) && +minutes.value >= 1 && +minutes.value <= 600,
)
const ratingMeta = computed(() => cfRank(detail.value?.problem.rating ?? null))

const verdictLabel = (value: string) =>
  ({
    OK: 'AC · 已通过',
    WRONG_ANSWER: 'WA · 答案错误',
    TIME_LIMIT_EXCEEDED: 'TLE · 超时',
    TESTING: '判题中',
    SUBMITTED: '已提交，待判',
    PENDING: '等待判题',
  })[value] || value

const errorNotice = ref<HTMLElement>()
async function run(label: string, action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await action()
  } catch (e) {
    const reason = e instanceof ApiError
      ? e.message
      : e instanceof TypeError ? '请检查本地服务是否已启动，再重新操作。'
        : e instanceof Error ? e.message : '请稍后重试。'
    error.value = label + '未完成。' + reason
    await nextTick()
    errorNotice.value?.scrollIntoView({ block: 'nearest' })
  } finally {
    busy.value = false
  }
}

const recalled = ref(false)
const pendingCase = ref<ExampleSeed>()
const exampleVisible = ref(false)
const caseMessage = ref('')
const caseAnchor = ref<HTMLElement>()

async function stageExample(seed: ExampleSeed) {
  pendingCase.value = seed
  caseMessage.value = ''
  exampleVisible.value = true
  activeWorkspaceTab.value = 'review'
  await nextTick()
  caseAnchor.value?.scrollIntoView({ block: 'nearest' })
}
function resetExample() {
  pendingCase.value = undefined
  exampleVisible.value = false
}
function keptExample(deck: RecallDeck) {
  const t = deck.tracks.find(row => row.key === detail.value?.moment?.key)
  if (detail.value?.moment && t) detail.value.moment.example = t.example
  caseMessage.value = t?.example ? '已存入反例，' + t.dueOn.slice(5) + ' 起回想。' : '反例和相应首答已移除。'
  resetExample()
  emit('saved')
}
const checkedMessage = computed(() => {
  const m = detail.value?.moment
  if (!m?.result) return ''
  switch (m.result) {
    case 'verified': return '这次换题独立核对通过，当前进度 ' + m.validations + '/2。'
    case 'repeated': return '和 ' + m.code + ' 出现过相同的错因。换一个能触发它的例子再试。'
    case 'assisted': return '这次有帮助、未独立通过或未确认自检，保留后续复测。'
    case 'new': return '已记下这次确认的错因。以后可以换题独立验证。'
    case 'stable': return '这个错因已完成两次换题核对。可在长期记忆里查看记录和管理旧反例。'
    default: return '本次没有新的独立核对证据，下次继续观察。'
  }
})
function revealCheck() {
  const key = detail.value?.moment?.key
  if (!key) return
  void run('查看自检句', async () => {
    detail.value = await api<View>(base.value + '/recall', 'POST', { key })
  })
}

async function refresh() {
  await run('读取练习', async () => {
    detail.value = await api<View>(base.value)
    const p = detail.value.practice
    if (p) {
      const initialSecs = Math.max(0, Math.floor(((p.finishedAt || Date.now()) - p.startedAt) / 1000))
      if (activeSeconds.value === 0) activeSeconds.value = initialSecs
    }
    if (!draftReady) {
      if (detail.value.practice.finishedAt) {
        if (rawDraft()) {
          loadDraft()
          recovered.value = true
        }
      } else {
        loadDraft()
      }
      reviewOpen.value = !!(confirmedCause.value || mistakeNote.value || note.value || reviewSuggestion.value)
      draftReady = true
    }
  })
}

async function loadStatement() {
  if (statementLoading.value) return
  statementOpen.value = true
  if (statementData.value) return
  statementLoading.value = true
  statementError.value = ''
  try {
    statementData.value = await api<StatementPayload>(base.value + '/stress/statement')
  } catch (e) {
    statementError.value = e instanceof Error ? e.message : '暂时无法抓取原站题面'
  } finally {
    statementLoading.value = false
  }
}

function toggleStatement() {
  if (statementOpen.value) {
    statementOpen.value = false
    return
  }
  void loadStatement()
}

async function copySampleText(text: string, idx: number) {
  try {
    await navigator.clipboard.writeText(text)
    copiedSampleIdx.value = idx
    setTimeout(() => {
      copiedSampleIdx.value = null
    }, 1200)
  } catch {
    // ignore
  }
}

function sendToRunner(customTests?: { input: string; expected: string }[]) {
  if (!detail.value) return
  const p = detail.value.problem
  const tests =
    customTests && customTests.length
      ? customTests
      : statementData.value?.samples?.length
        ? statementData.value.samples
        : []
  sendLinked({
    id: p.id,
    code: p.code,
    name: p.title,
    url: p.url,
    codeText: snippet.value.trim() || undefined,
    tests: tests.map((t) => ({ input: t.input, expected: t.expected })),
  })
}

function sendExampleToRunner(example: VerificationExample) {
  sendToRunner([{ input: example.input, expected: example.expected }])
}

function hint() {
  return run('获取提示', async () => {
    if (!detail.value || detail.value.practice.hints.length >= 3) return
    detail.value = await coach.value.hint(kind.value, detail.value.practice.hints.length)
  })
}

function analyze(mode: 'statement' | 'obstacle') {
  return run(mode === 'statement' ? '题面讲解' : '卡点分析', async () => {
    analyzing.value = true
    explaining.value = mode === 'statement'
    try {
      const reply = mode === 'statement'
        ? await coach.value.explain()
        : await coach.value.analyze(kind.value, obstacle.value, snippet.value, props.aiConfigured && useModel.value)
      detail.value = reply.view
      if (reply.reportId) {
        selectedReport.value = reply.reportId
        transient.value = undefined
      } else {
        transient.value = { result: reply, kind: mode === 'statement' ? 'statement' : kind.value }
      }
      highlightedLine.value = reply.verification?.line ?? null
    } finally {
      analyzing.value = false
      explaining.value = false
    }
  })
}

function sendFollowUp() {
  const parentId = followParent.value
  const text = followQuestion.value.trim()
  if (!parentId || !text || !props.aiConfigured) return
  return run('追问', async () => {
    followBusy.value = true
    try {
      const reply = await coach.value.follow(parentId, text, attachFollowCode.value ? snippet.value : undefined)
      detail.value = reply.view
      if (reply.reportId && followParent.value === parentId && followQuestion.value.trim() === text) {
        showReport(reply.reportId)
        highlightedLine.value = reply.verification?.line ?? null
        followQuestion.value = ''
        followParent.value = ''
      }
    } finally {
      followBusy.value = false
    }
  })
}

function draftReview(withModel: boolean) {
  return run('生成复盘草稿', async () => {
    suggesting.value = true
    try {
      reviewSuggestion.value = await coach.value.draft(props.aiConfigured && withModel)
      reviewOpen.value = true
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
  if (!journalReady.value) { archiveOpen.value = true; return }
  return run('保存复盘', async () => {
    const sentDraft = rawDraft()
    const sentOverride = manualMinutes.value
    const submission = {
      result: accepted.value ? 'accepted' : result.value,
      externalHelp: externalHelp.value,
      minutes: minutes.value,
      note: note.value,
      mistakeNote: mistakeNote.value,
      confirmedCause: confirmedCause.value,
      confirmedTopic: canChooseTopic.value ? confirmedTopic.value : '',
      checkedTarget: checkedTarget.value,
    }
    try {
      detail.value = await api<View>(base.value + '/finish', 'POST', submission)
      if (
        rawDraft() === sentDraft &&
        note.value === submission.note &&
        mistakeNote.value === submission.mistakeNote &&
        checkedTarget.value === submission.checkedTarget &&
        confirmedCause.value === submission.confirmedCause &&
        (!canChooseTopic.value || confirmedTopic.value === submission.confirmedTopic) &&
        manualMinutes.value === sentOverride &&
        externalHelp.value === submission.externalHelp
      ) {
        clearDraft()
      } else {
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

function switchTimerMode() {
  timerMode.value = timerMode.value === 'elapsed' ? 'pomodoro' : 'elapsed'
  if (timerMode.value === 'pomodoro' && pomodoroRemaining.value <= 0) {
    pomodoroRemaining.value = 25 * 60
  }
}

watch(
  () => props.syncStatus,
  (status, previous) => {
    if (previous === 'running' && status === 'success') void refresh()
  },
)

watch(
  () => props.openStress,
  (val) => {
    if (val) activeWorkspaceTab.value = 'stress'
  },
)

onMounted(() => {
  void refresh()
  timer = setInterval(() => {
    if (timerPaused.value || !detail.value || detail.value.practice.finishedAt) return
    activeSeconds.value += 1
    if (timerMode.value === 'pomodoro' && pomodoroRemaining.value > 0) {
      pomodoroRemaining.value -= 1
    }
  }, 1000)
})

onUnmounted(() => {
  flushEdit()
  baseline = ''
  clearInterval(timer)
})
</script>

<template>
  <div class="practice-studio">
    <div class="studio-breadcrumb-bar">
      <button type="button" class="back-pill" @click="emit('back')">
        <ArrowLeft :size="14" />{{ origin === 'ability' ? '返回能力画像' : origin === 'library' ? '返回题库' : '返回训练主场' }}
      </button>

      <div v-if="detail" class="timer-cluster">
        <button
          type="button"
          class="timer-pill mono"
          :class="{ paused: timerPaused, pomodoro: timerMode === 'pomodoro' }"
          :title="timerPaused ? '点击继续计时' : '点击暂停计时'"
          @click="timerPaused = !timerPaused"
        >
          <Play v-if="timerPaused" :size="12" />
          <Pause v-else :size="12" />
          <span>{{ timerMode === 'pomodoro' ? '番茄' : '用时' }} {{ formattedTimer }}</span>
        </button>
        <button
          type="button"
          class="timer-mode-btn"
          :title="timerMode === 'elapsed' ? '切换 25 分钟番茄钟' : '切回正计时'"
          @click="switchTimerMode"
        >
          <Timer :size="13" />{{ timerMode === 'elapsed' ? '番茄钟' : '正计时' }}
        </button>
      </div>
    </div>

    <div v-if="error" ref="errorNotice" class="notice error" role="alert">
      <span>{{ error }}</span>
      <button type="button" class="text-button" :disabled="busy" @click="refresh">重新读取练习</button>
    </div>

    <!-- Skeleton Loading State -->
    <div v-if="!detail && !error" class="practice-skeleton-wrap" aria-busy="true">
      <div class="skeleton-box sk-hero" />
      <div class="practice-studio-grid">
        <div class="skeleton-box sk-col" />
        <div class="skeleton-box sk-col tall" />
      </div>
    </div>

    <template v-if="detail">
      <!-- Neo-Studio Hero Banner -->
      <header class="practice-hero-card">
        <div class="hero-left">
          <div class="hero-badges">
            <span class="badge-chip dark mono">{{ detail.problem.platform }} {{ detail.problem.code }}</span>
            <span
              v-if="detail.problem.rating"
              class="badge-chip mono"
              :style="{ color: ratingMeta.color, background: ratingMeta.bg, borderColor: ratingMeta.border }"
            >
              CF {{ detail.problem.rating }}
            </span>
            <span class="badge-chip mono"><Clock3 :size="12" />建议 {{ detail.practice.plannedMinutes }}m</span>
            <span v-if="detail.practice.finishedAt" class="badge-chip success">
              <CheckCircle2 :size="12" />已完成复盘
            </span>
          </div>
          <h1>{{ detail.problem.title }}</h1>
          <p v-if="detail.practice.reason" class="hero-reason">{{ detail.practice.reason }}</p>
        </div>

        <div class="hero-right-actions">
          <button type="button" class="button outline" @click="toggleStatement">
            <FileText :size="14" />{{ statementOpen ? '收起站内题面' : '查看题面与样例' }}
          </button>
          <button type="button" class="button outline" @click="sendToRunner()">
            <Terminal :size="14" />送到本地对拍
          </button>
          <a class="button primary" :href="detail.problem.url" target="_blank" rel="noopener noreferrer">
            原站做题<ArrowUpRight :size="14" />
          </a>
        </div>
      </header>

      <section v-if="detail.moment && !detail.practice.finishedAt && !recalled" class="recall-before" aria-label="动笔前回想">
        <Lightbulb :size="17" />
        <div>
          <strong>{{ detail.moment.scheduled ? '换题复测' : '动笔前回想' }} · {{ detail.moment.code }}</strong>
          <p>{{ detail.moment.cue || '还记得那道题漏了什么吗？先自己想一个能暴露问题的例子。' }}</p>
          <p v-if="detail.moment.cue" class="muted small-text">已展开自检句，通过前查看会计作使用提示。</p>
        </div>
        <div v-if="!detail.moment.cue" class="recall-actions">
          <button class="text-button" type="button" :disabled="busy" @click="recalled = true">我先自己做</button>
          <button class="text-button" type="button" :disabled="busy" @click="revealCheck">看自检句（计提示）</button>
        </div>
        <button v-else class="text-button" type="button" @click="recalled = true">收起</button>
      </section>
      <button v-else-if="recalled && detail.moment && !detail.practice.finishedAt" type="button" class="text-button recall-again" @click="recalled = false">
        <Lightbulb :size="14" />动笔前回想
      </button>
      <section v-if="checkedMessage && detail.practice.finishedAt" class="recall-before" aria-label="本次易错点复盘">
        <Sparkles :size="17" />
        <div><strong>{{ checkedMessage }}</strong><p>{{ detail.moment?.cue }}</p></div>
        <button type="button" class="text-button" @click="emit('memory')">查看长期记忆 <ArrowUpRight :size="14" /></button>
      </section>

      <!-- Dual-Column Practice Studio -->
      <div class="practice-studio-grid">
        <!-- LEFT COLUMN: Statement + Submissions + Analysis History -->
        <aside class="studio-left-col">
          <!-- In-App Problem Statement & Samples -->
          <section v-if="statementOpen" class="panel studio-card">
            <div class="card-head">
              <h2><FileText :size="16" />站内题面与公开样例</h2>
              <a
                v-if="statementData?.url"
                :href="statementData.url"
                target="_blank"
                rel="noopener noreferrer"
                class="text-button"
              >
                原文 ↗
              </a>
            </div>

            <div v-if="statementLoading" class="skeleton-box sk-text" />
            <p v-else-if="statementError" class="muted small-text">{{ statementError }}</p>
            <template v-else-if="statementData">
              <div v-if="statementData.samples?.length" class="sample-cards-list">
                <article v-for="(s, idx) in statementData.samples" :key="idx" class="sample-mini-card">
                  <div class="sample-mini-head">
                    <strong class="mono">样例 #{{ idx + 1 }}</strong>
                    <div class="sample-mini-actions">
                      <button type="button" class="text-button" @click="copySampleText(s.input, idx)">
                        <Check v-if="copiedSampleIdx === idx" :size="12" />
                        <Copy v-else :size="12" />
                        {{ copiedSampleIdx === idx ? '已复制' : '复制输入' }}
                      </button>
                      <button type="button" class="text-button accent-link" @click="sendToRunner([s])">
                        <Terminal :size="12" />送对拍
                      </button>
                    </div>
                  </div>
                  <div class="sample-io-pair">
                    <pre class="mono">{{ s.input }}</pre>
                    <pre class="mono">{{ s.expected }}</pre>
                  </div>
                </article>
              </div>
              <div v-if="statementData.text" class="statement-text-box">{{ statementData.text }}</div>
              <p v-else class="muted small-text">未能自动解析公开题面，请点击右上角去原站阅读。</p>
            </template>
          </section>

          <!-- Judge Submissions -->
          <section class="panel studio-card">
            <div class="card-head">
              <h2>判题记录</h2>
              <button
                v-if="detail.canSync"
                type="button"
                class="button outline compact-btn"
                :disabled="busy || syncStatus === 'running'"
                @click="emit('sync')"
              >
                <RefreshCw :size="12" :class="{ spinning: syncStatus === 'running' }" />
                {{ syncStatus === 'running' ? '同步中' : '同步 CF' }}
              </button>
            </div>
            <p v-if="!detail.submissions.length" class="muted small-text">
              {{ detail.canSync ? '暂未匹配到本次练习后的提交，提交后可点右上角同步。' : '暂无原站同步，复盘时可自报结果。' }}
            </p>
            <ul v-else class="submission-timeline">
              <li v-for="row in detail.submissions" :key="row.id" :class="{ ac: row.verdict === 'OK' }">
                <span class="verdict-pill mono">{{ verdictLabel(row.verdict) }}</span>
                <time class="mono">{{ new Date(row.createdAt * 1000).toLocaleTimeString() }}</time>
              </li>
            </ul>
          </section>

          <!-- Unlocked Hints -->
          <section v-if="detail.practice.hints.length" class="panel studio-card">
            <div class="card-head">
              <h2><Lightbulb :size="16" />已解锁分层提示</h2>
              <span class="mono muted small-text">{{ detail.practice.hints.length }}/3</span>
            </div>
            <ol class="hints-list">
              <li v-for="(item, index) in detail.practice.hints" :key="index">{{ item.text }}</li>
            </ol>
          </section>

          <!-- Analysis History Timeline -->
          <section v-if="reports.length" class="panel studio-card">
            <div class="card-head">
              <h2>陪练记录</h2>
              <span class="mono muted small-text">{{ reports.length }} 条</span>
            </div>
            <div class="report-history-list">
              <button
                v-for="r in reports"
                :key="r.id"
                type="button"
                class="report-history-item"
                :class="{ active: !transient && currentReport?.id === r.id }"
                @click="showReport(r.id)"
              >
                <strong>{{ labelReport(r) }}</strong>
                <span class="mono">{{ new Date(r.at).toLocaleTimeString() }}</span>
              </button>
            </div>
          </section>
        </aside>

        <!-- RIGHT COLUMN: Segmented 3-Tab Immersive Workbench -->
        <section class="studio-right-col">
          <div class="workspace-seg-bar" role="tablist" aria-label="单题陪练功能切换">
            <button
              type="button"
              role="tab"
              :aria-selected="activeWorkspaceTab === 'coach'"
              :class="{ active: activeWorkspaceTab === 'coach' }"
              @click="activeWorkspaceTab = 'coach'"
            >
              <HelpCircle :size="14" />01 · 卡点求助
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="activeWorkspaceTab === 'stress'"
              :class="{ active: activeWorkspaceTab === 'stress' }"
              @click="activeWorkspaceTab = 'stress'"
            >
              <FlaskConical :size="14" />02 · 对拍与压测
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="activeWorkspaceTab === 'review'"
              :class="{ active: activeWorkspaceTab === 'review' }"
              @click="activeWorkspaceTab = 'review'"
            >
              <MessageSquare :size="14" />03 · 复盘结束
              <span v-if="diagnosisStatus === 'pending' && activeWorkspaceTab !== 'review'" class="tab-ac-dot">待确认</span>
              <span v-else-if="accepted && !detail.practice.finishedAt" class="tab-ac-dot">AC</span>
            </button>
          </div>

          <DiagnosisCard v-if="!demo && activeWorkspaceTab !== 'coach'" :problem-id="detail.problem.id" :task-id="taskId" :username="username"
            :ai-configured="aiConfigured" :refresh-key="traceKey" :compact="activeWorkspaceTab !== 'review'"
            @changed="emit('saved')" @status="diagnosisStatus = $event" />

          <!-- TAB 1: Coach & Obstacle Analysis -->
          <div v-if="activeWorkspaceTab === 'coach'" class="panel studio-card">
            <template v-if="!detail.practice.finishedAt">
              <div class="coach-intro-row">
                <div>
                  <h2>读题与卡点求助</h2>
                  <p class="muted small-text">直接写代码或带到本地对拍。改动会在本机比对，无需先填写卡点。</p>
                </div>
                <div class="coach-quick-btns">
                  <button
                    v-if="aiConfigured"
                    class="button outline compact-btn"
                    type="button"
                    :disabled="busy"
                    @click="analyze('statement')"
                  >
                    <Sparkles :size="13" />{{ analyzing && explaining ? '讲解中…' : 'AI 解释题面' }}
                  </button>
                  <button
                    class="button outline compact-btn"
                    :disabled="busy || detail.practice.hints.length >= 3"
                    type="button"
                    @click="hint"
                  >
                    <Lightbulb :size="13" />{{ detail.practice.hints.length ? '下一条提示' : '要一条提示' }}
                  </button>
                </div>
              </div>

              <form class="practice-form" @submit.prevent="analyze('obstacle')">
                <div class="field-stack" @focusout="flushEdit">
                  <div class="code-field-head">
                    <span>代码片段 · 自动比对改动</span>
                    <button
                      v-if="snippet.trim()"
                      type="button"
                      class="text-button"
                      @click="sendToRunner()"
                    >
                      <Terminal :size="12" />带这段代码去本地对拍 →
                    </button>
                  </div>
                  <CodeEditor
                    ref="snippetEditorRef"
                    v-model="snippet"
                    :rows="8"
                    :maxlength="4000"
                    :highlight-line="highlightedLine"
                    language="C++ / 片段"
                    placeholder="// 在这里修改你的代码，或直接去本地对拍。无需额外写错因。"
                  />
                </div>

                <details class="optional-causes" :open="!!obstacle || kind !== 'idea'">
                  <summary>补充求助信息（选填）</summary>
                  <div class="kind-pills" role="radiogroup" aria-label="卡点类型">
                    <button
                      v-for="item in kinds"
                      :key="item.key"
                      type="button"
                      class="kind-pill"
                      :class="{ chosen: kind === item.key }"
                      @click="kind = item.key"
                    >
                      {{ item.label }}
                    </button>
                  </div>

                  <label class="field-stack">
                    <span>卡点描述</span>
                    <textarea
                      v-model="obstacle"
                      maxlength="1000"
                      rows="2"
                      placeholder="例：只有最后一个元素符合条件时，我的二分却返回了 -1。"
                    />
                  </label>

                </details>
                <div class="form-toggles">
                  <label v-if="aiConfigured" class="check-inline">
                    <input type="checkbox" v-model="useModel" />
                    <span>主动求助时向 AI 发送题面、描述和所贴代码。自动错因分析只发摘要。</span>
                  </label>
                  <label class="check-inline">
                    <input type="checkbox" v-model="keepCode" />
                    <span>在本机浏览器暂存代码草稿</span>
                  </label>
                </div>

                <div class="form-submit-row">
                  <button
                    class="button primary"
                    :disabled="busy || (!obstacle.trim() && !snippet.trim())"
                    type="submit"
                  >
                    {{ busy && analyzing && !explaining ? '正在分析…' : aiConfigured && useModel ? '发送给 AI 分析卡点' : '分析卡点' }}
                  </button>
                  <span v-if="draftStatus" class="muted small-text">{{ draftStatus }}</span>
                </div>
              </form>
            </template>

            <DiagnosisCard v-if="!demo" :problem-id="detail.problem.id" :task-id="taskId" :username="username"
              :ai-configured="aiConfigured" :refresh-key="traceKey" compact
              @changed="emit('saved')" @status="diagnosisStatus = $event" />

            <!-- Analysis Result Card -->
            <div v-if="analysis" class="analysis-card" aria-live="polite">
              <div class="analysis-meta">
                <span class="coach-source-pill">
                  {{
                    analysis.engine === 'model'
                      ? showingStatement
                        ? 'AI 读题讲解'
                        : 'AI 诊断'
                      : showingStatement
                        ? '未生成讲解'
                        : analysis.fallback
                          ? 'AI 回退 · 本地规则'
                          : '本地规则检查'
                  }}
                </span>
                <a
                  v-if="analysis.statementUrl"
                  class="text-button"
                  :href="analysis.statementUrl"
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  题面：{{ analysis.statementSource === 'codeforces' ? 'Codeforces' : '洛谷镜像' }} ↗
                </a>
              </div>

              <div class="analysis-section">
                <h3>{{ showingStatement ? '题目在问什么' : '先检查这里' }}</h3>
                <p>{{ analysis.diagnosis }}</p>
              </div>

              <div class="analysis-section">
                <h3>{{ showingStatement && analysis.engine === 'model' ? '样例推演' : '你可以马上试' }}</h3>
                <p>{{ analysis.nextCheck }}</p>
              </div>

              <div v-if="analysis.verification" class="verification-box">
                <div class="verification-head">
                  <h3>可验证线索与最小用例</h3>
                  <button
                    v-if="analysis.verification.line"
                    type="button"
                    class="line-jump-btn mono"
                    @click="focusLine(analysis.verification.line)"
                  >
                    定位到第 {{ analysis.verification.line }} 行
                  </button>
                </div>
                <p v-if="analysis.verification.constraint" class="small-text">
                  <strong>题面约束：</strong>{{ analysis.verification.constraint }}
                </p>
                <p v-if="analysis.verification.estimate" class="small-text">
                  <strong>操作量估算：</strong>{{ analysis.verification.estimate }}
                </p>

                <template v-for="(example, index) in [analysis.verification.candidate, analysis.verification.sample]" :key="index">
                  <div v-if="example" class="verification-case-card">
                    <div class="vcase-head">
                      <strong>
                        {{ example.source === 'model' ? 'AI 拟最小用例（建议实跑核对）' : '公开题面样例' }}
                      </strong>
                      <button
                        v-if="!demo && !detail.practice.finishedAt"
                        type="button"
                        class="button outline compact-btn"
                        @click="stageExample({input: example.input, expected: example.expected, source: example.source === 'model' ? 'AI 拟例' : '题面样例'})"
                      >带入复盘回想</button>
                      <button
                        type="button"
                        class="button primary compact-btn"
                        @click="sendExampleToRunner(example)"
                      >
                        <Terminal :size="12" />一键送到对拍台跑测
                      </button>
                    </div>
                    <div class="sample-io-pair">
                      <div>
                        <small>输入</small>
                        <pre class="mono">{{ example.input }}</pre>
                      </div>
                      <div>
                        <small>预期输出</small>
                        <pre class="mono">{{ example.expected }}</pre>
                      </div>
                    </div>
                    <p class="muted small-text">{{ example.reason }}</p>
                  </div>
                </template>
              </div>

              <div v-if="analysis.findings.length" class="findings-block">
                <h3>代码线索（点击行号定位）</h3>
                <ul class="findings-list">
                  <li v-for="(finding, index) in analysis.findings" :key="index">
                    <button type="button" class="line-jump-btn mono" @click="focusLine(finding.line)">
                      L{{ finding.line }}
                    </button>
                    <span>{{ finding.observation }}</span>
                  </li>
                </ul>
              </div>

              <div v-if="!transient && currentReport" class="followup-block">
                <div class="followup-actions">
                  <button
                    v-if="previousReport"
                    class="text-button"
                    type="button"
                    :disabled="busy"
                    @click="showReport(previousReport.id)"
                  >
                    查看上一条
                  </button>
                  <button
                    v-if="aiConfigured && !detail.practice.finishedAt && followParent !== currentReport.id"
                    class="button outline compact-btn"
                    type="button"
                    :disabled="busy"
                    @click="openFollowUp(currentReport)"
                  >
                    <Send :size="12" />接着这条追问
                  </button>
                </div>

                <form
                  v-if="aiConfigured && !detail.practice.finishedAt && followParent === currentReport.id"
                  class="followup-form"
                  @submit.prevent="sendFollowUp"
                >
                  <textarea
                    ref="followBox"
                    v-model="followQuestion"
                    rows="2"
                    maxlength="1000"
                    placeholder="例如：边界 n=1 时我的转移方程为什么会越界？"
                  />
                  <p class="muted small-text">追问会向配置的模型发送问题、题面和相关陪练记录。默认不附代码。</p>
                  <label v-if="snippet.trim()" class="check-inline">
                    <input type="checkbox" v-model="attachFollowCode" :disabled="busy" />
                    这次追问附上编辑器里的代码
                  </label>
                  <div class="followup-actions">
                    <button class="button primary compact-btn" type="submit" :disabled="busy || !aiConfigured || !followQuestion.trim()">
                      {{ followBusy ? '回答中…' : '发送追问' }}
                    </button>
                    <button
                      class="text-button"
                      type="button"
                      :disabled="busy"
                      @click="followParent = ''; followQuestion = ''"
                    >
                      取消
                    </button>
                  </div>
                </form>
              </div>
            </div>
          </div>

          <!-- TAB 2: Differential Stress Testing & Counterexample Lab -->
          <div v-if="activeWorkspaceTab === 'stress' && detail" class="stress-tab-stack">
            <div class="panel runner-bridge-banner">
              <div>
                <strong>想用本机 g++ / Python 毫秒级跑样例？</strong>
                <p class="muted small-text">可直接把本题题号、代码片段和样例带进右侧本地对拍抽屉；下方支持 Docker 隔离压测。</p>
              </div>
              <button type="button" class="button primary compact-btn" @click="sendToRunner()">
                <Terminal :size="13" />打开本机极速跑测
              </button>
            </div>

            <CounterexampleLab
              v-if="detail.problem.id === 'CF-706-B'"
              :task-id="taskId"
              :username="username"
              :lab="detail.practice.reason === '反例实验题，不改变你的周计划。'"
              @practice="emit('practice', $event)" @diagnosed="diagnosisRevision++"
            />

            <div class="panel studio-card">
              <StressWorkbench
                embedded
                :task-id="taskId"
                :username="username"
                :problem-code="detail.problem.code"
                :problem-title="detail.problem.title"
                :problem-url="detail.problem.url"
                :ai-configured="aiConfigured"
                :initial-open="true"
                :allow-recall="!demo && !detail.practice.finishedAt"
                @keep-example="stageExample({ ...$event, source: '对拍反例' })"
                @send-to-runner="sendLinked"
                :demo-user="demo" @diagnosed="diagnosisRevision++"
              />
            </div>
          </div>

          <!-- TAB 3: Unified Low-Friction Review & Finish -->
          <div v-if="activeWorkspaceTab === 'review' && detail" class="panel studio-card">
            <template v-if="detail.practice.finishedAt">
              <div class="card-head">
                <h2><CheckCircle2 :size="18" class="text-green" />{{ recovered ? '已有一份保存的复盘' : '复盘已归档' }}</h2>
                <button type="button" class="text-button" @click="emit('profile', detail.problem.id)">查看实战复盘 ↗</button>
              </div>

              <div v-if="recovered" class="notice">
                <span>检测到本机仍有未提交草稿，未覆盖已保存复盘。</span>
                <button class="text-button" type="button" @click="clearDraft(); recovered = false">丢弃本机副本</button>
              </div>

              <div class="finished-summary-pills">
                <span class="badge-chip" :class="{ success: summary.passed }">{{ summary.result }}</span>
                <span class="badge-chip">{{ summary.help }}</span>
                <span v-if="detail.savedReview?.minutes" class="badge-chip">记录用时 {{ detail.savedReview.minutes }} 分钟</span>
              </div>

              <div v-if="!demo && detail.moment && ['new', 'repeated'].includes(detail.moment.result)" ref="caseAnchor">
                <button v-if="!exampleVisible" type="button" class="button outline" @click="exampleVisible = true">
                  {{ detail.moment.cause }} · {{ detail.moment.example ? '管理反例' : '存一个反例，明天再答' }}
                </button>
                <RecallExampleForm v-else :memory-id="detail.moment.key" :feedback-id="detail.moment.feedbackId"
                  :code="detail.problem.code + ' · ' + detail.moment.cause" :example="detail.moment.example"
                  :seed="pendingCase" :busy="busy" @updated="keptExample" @close="resetExample" />
                <p v-if="caseMessage" role="status">{{ caseMessage }}</p>
              </div>
              <p v-else-if="pendingCase" class="notice">这次未关联到可回想的已确认错因，样例尚未保存。可在长期记忆中选择一条相关错因再添加。</p>
              <div v-if="detail.savedReview" class="analysis-card">
                <div v-if="detail.savedReview.confirmedCause" class="analysis-section">
                  <h3>已确认错因<span v-if="detail.savedReview.confirmedTopic"> · {{ detail.savedReview.confirmedTopic }}</span></h3>
                  <p>{{ detail.savedReview.confirmedCause }}</p>
                </div>
                <div v-if="detail.savedReview.mistakeNote" class="analysis-section">
                  <h3>待核对的问题</h3>
                  <p>{{ detail.savedReview.mistakeNote }}</p>
                </div>
                <div v-if="detail.savedReview.nextCheck" class="analysis-section">
                  <h3>下次检查清单</h3>
                  <p>{{ detail.savedReview.nextCheck }}</p>
                </div>
              </div>
            </template>

            <template v-else>
              <div class="coach-intro-row">
                <div>
                  <h2><BookOpen :size="16" />练习归档</h2>
                  <p class="muted small-text">{{ diagnosisStatus === 'confirmed' ? '教练已经记住这次错因。' : '记忆可以单独确认。' }}归档时会记录本次结果和用时。</p>
                </div>
              </div>

              <div v-if="pendingCase" ref="caseAnchor" class="notice">
                <p>已带入{{ pendingCase.source }}，尚未保存。写下已确认的错因，完成复盘后可以保存这个反例。</p>
                <button type="button" class="text-button" @click="resetExample">取消带入</button>
              </div>
              <form class="practice-form" @submit.prevent="finish">
                <label v-if="detail.practice.reviewClaimId" class="confirm-retest">
                  <input v-model="checkedTarget" type="checkbox" />
                  我已经核对上次的易错点，本题没有再犯。只有到期后独立通过并确认核对，才计入复测。
                </label>
                <div class="archive-summary">
                  <span>{{ accepted ? 'CF 已通过' : result === 'accepted' ? '自报通过' : result === 'not_passed' ? '尚未通过' : '结果待确认' }}</span>
                  <span>{{ externalHelp === 'used' ? '借助外部帮助' : externalHelp === 'none' ? '无外部帮助' : '外部帮助待确认' }}</span>
                  <span>{{ minutes }} 分钟</span>
                  <button type="button" class="text-button" :aria-expanded="archiveOpen" @click="archiveOpen = !archiveOpen">
                    {{ archiveOpen ? '收起归档信息' : '核对归档信息' }}
                  </button>
                </div>
                <div v-if="archiveOpen" class="practice-form">
                  <div class="review-two-col">
                    <div v-if="accepted" class="accepted-banner">
                      <CheckCircle2 :size="15" />本次 CF 提交已确认 AC
                    </div>
                    <label v-else class="field-stack">
                      <span>做题结果（自报）</span>
                      <select v-model="result" required>
                        <option value="accepted">已通过 (AC)</option>
                        <option value="not_passed">尚未通过</option>
                        <option value="unknown">暂不确定</option>
                      </select>
                    </label>

                    <label class="field-stack">
                      <span>外部帮助情况</span>
                      <select v-model="externalHelp" required>
                        <option value="none">未使用题解或其他外部帮助</option>
                        <option value="used">参考了题解或其他帮助</option>
                        <option value="unknown">无法确认</option>
                      </select>
                    </label>
                  </div>

                  <p v-if="detail.practice.analysisUsed || detail.practice.hints.length || detail.moment?.cue || detail.practice.reviewAdviceAt || (!accepted && reviewSuggestion?.nextCheck)" class="muted small-text">
                    本页有站内求助记录。请按实际情况填写外部帮助，系统会合并判断。
                  </p>

                  <label class="field-stack">
                    <span>实际练习用时（分钟）</span>
                    <input v-model.number="minutes" type="number" min="1" max="600" step="1" required />
                  </label>
                  <div class="review-source-row">
                    <span class="muted small-text">{{ manualMinutes !== null ? '使用手动填写的用时。'
                      : activeSeconds > 36000 ? '计时已超过 600 分钟，请核实实际用时。'
                        : '用时随计时更新，不足一分钟按一分钟计。可以手动调整。' }}</span>
                    <button v-if="manualMinutes !== null" type="button" class="text-button" :disabled="busy" @click="manualMinutes = null">恢复计时用时</button>
                  </div>

                </div>
                <details class="optional-causes" :open="reviewOpen || !!pendingCase" @toggle="reviewOpen = ($event.target as HTMLDetailsElement).open">
                  <summary>补充复盘（选填）</summary>
                  <div class="practice-form">
                    <button
                      class="button outline compact-btn"
                      type="button"
                      :disabled="busy || syncStatus === 'running'"
                      @click="draftReview(aiConfigured)"
                    >
                      <Sparkles :size="13" />{{ suggesting ? '生成中…' : aiConfigured ? 'AI 生成复盘草稿' : '从记录生成草稿' }}
                    </button>

                    <div v-if="aiConfigured" class="review-source-row">
                      <span class="muted small-text">AI 草稿会发送本题的陪练结论和判题摘要。草稿只作参考，错因由你确认。</span>
                      <button type="button" class="text-button" :disabled="busy || syncStatus === 'running'" @click="draftReview(false)">仅用本地记录</button>
                    </div>
                    <div v-if="reviewSuggestion" class="analysis-card" aria-live="polite">
                      <p v-if="reviewSuggestion.engine === 'no_evidence'" class="muted small-text">
                        目前还没有陪练分析或同步提交记录，先分析一次卡点或同步 CF 后再生成草稿。
                      </p>
                      <template v-else>
                        <div class="analysis-meta">
                          <span class="coach-source-pill">
                            {{ reviewSuggestion.engine === 'model' ? 'AI 草稿' : reviewSuggestion.engine === 'fallback' ? 'AI 暂不可用，已用本地规则生成' : '本地规则草稿' }}
                          </span>
                          <button
                            class="button primary compact-btn"
                            type="button"
                            :disabled="!canInsertSuggestion || busy"
                            @click="insertSuggestion"
                          >
                            填入下方空白项
                          </button>
                        </div>
                        <p class="small-text"><strong>待核对问题：</strong>{{ reviewSuggestion.mistakeNote }}</p>
                        <p class="small-text"><strong>下次检查：</strong>{{ reviewSuggestion.nextCheck }}</p>
                      </template>
                    </div>

                    <label class="field-stack">
                      <span>已确认错因（选填）</span>
                      <textarea
                        v-model="confirmedCause"
                        maxlength="400"
                        rows="2"
                        placeholder="例如：第一次入堆就标记访问，错过了后来更短的路径"
                      />
                    </label>

                    <label v-if="canChooseTopic" class="field-stack">
                      <span>这次错因属于哪个专题（选填）</span>
                      <select v-model="confirmedTopic">
                        <option value="">根据错因和题目标签判断</option>
                        <option v-for="tag in detail.problem.tags" :key="tag" :value="tag">{{ tag }}</option>
                      </select>
                      <small class="muted">用于安排后续换题验证，不会改动题库标签。</small>
                    </label>

                    <div class="review-two-col">
                      <label class="field-stack">
                        <span>待核对问题（选填）</span>
                        <textarea v-model="mistakeNote" maxlength="400" rows="2" />
                      </label>
                      <label class="field-stack">
                        <span>下次检查清单（选填）</span>
                        <textarea v-model="note" maxlength="1500" rows="2" />
                      </label>
                    </div>

                  </div>
                </details>
                <div v-if="!accepted && result === 'unknown'" class="review-source-row">
                  <button class="button outline" type="button" @click="emit('profile', detail.problem.id)">保留练习，返回画像</button>
                  <span class="muted small-text">未同步到 AC 时，核对结果后可结束练习。</span>
                </div>
                <button v-else class="button primary full-width" :disabled="busy || !journalReady" type="submit">
                  保存复盘并结束本次陪练
                </button>
              </form>
            </template>
          </div>
        </section>
      </div>
    </template>
  </div>
</template>

<style scoped>
.archive-summary { display: flex; flex-wrap: wrap; gap: 8px 16px; align-items: center; font-size: 13px; color: var(--ink-soft); }
.archive-summary button { margin-left: auto; }
.optional-causes summary { color: var(--muted); cursor: pointer; font-size: 13px; }
.optional-causes[open] summary { margin-bottom: 10px; }
.review-source-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
}
.practice-studio {
  display: grid;
  gap: 16px;
  max-width: 1180px;
  margin: 0 auto;
  animation: fadeSlideIn 0.24s ease;
}
.studio-breadcrumb-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.back-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 12px;
  border-radius: 99px;
  background: var(--surface);
  border: 1px solid var(--border);
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-soft);
}
.back-pill:hover {
  border-color: var(--border-strong);
  color: var(--ink);
}
.timer-cluster {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.timer-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 12px;
  border-radius: 99px;
  background: var(--surface);
  border: 1px solid var(--border);
  font-size: 12.5px;
  font-weight: 700;
  color: var(--ink);
}
.timer-pill.pomodoro {
  border-color: rgba(234, 88, 12, 0.35);
  color: #c2410c;
}
.timer-pill.paused {
  opacity: 0.68;
}
.timer-mode-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 10px;
  border-radius: 99px;
  font-size: 12px;
  font-weight: 600;
  color: var(--muted);
  border: 1px solid var(--border);
  background: var(--surface-subtle);
}
.timer-mode-btn:hover {
  color: var(--ink);
}
.practice-hero-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 18px;
  flex-wrap: wrap;
  padding: 20px 24px;
  border-radius: var(--radius-panel);
  background: var(--surface);
  border: 1px solid var(--border);
  box-shadow: var(--shadow-card);
}
.hero-left {
  display: grid;
  gap: 6px;
  min-width: 0;
}
.hero-left h1 {
  font-size: 22px;
  font-weight: 800;
  letter-spacing: -0.02em;
  overflow-wrap: anywhere;
}
.hero-reason {
  font-size: 13.5px;
  color: var(--muted);
}
.hero-badges {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}
.badge-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 9px;
  border-radius: 99px;
  font-size: 12px;
  font-weight: 650;
  background: var(--accent-soft);
  border: 1px solid var(--border);
  color: var(--ink-soft);
}
.badge-chip.dark {
  background: var(--accent);
  color: var(--accent-ink, #ffffff);
  border-color: transparent;
}
.badge-chip.success {
  background: rgba(22, 163, 74, 0.12);
  border-color: rgba(22, 163, 74, 0.3);
  color: #15803d;
}
.hero-right-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.practice-studio-grid {
  display: grid;
  grid-template-columns: minmax(270px, 340px) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.studio-left-col,
.studio-right-col,
.stress-tab-stack {
  display: grid;
  gap: 14px;
  min-width: 0;
}
.studio-card {
  padding: 18px 20px;
  display: grid;
  gap: 14px;
}
.card-head,
.coach-intro-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.card-head h2,
.coach-intro-row h2 {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 15.5px;
  font-weight: 750;
}
.coach-quick-btns {
  display: flex;
  gap: 7px;
  flex-wrap: wrap;
}
.workspace-seg-bar {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
  padding: 5px;
  border-radius: 14px;
  background: var(--surface);
  border: 1px solid var(--border);
  box-shadow: var(--shadow-sm);
}
.workspace-seg-bar button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 9px 12px;
  border-radius: 10px;
  font-size: 13.5px;
  font-weight: 650;
  color: var(--muted);
}
.workspace-seg-bar button.active {
  background: var(--accent);
  color: var(--accent-ink, #ffffff);
  box-shadow: var(--shadow-sm);
}
.tab-ac-dot {
  padding: 1px 6px;
  border-radius: 99px;
  font-size: 10.5px;
  font-weight: 800;
  background: #22c55e;
  color: #ffffff;
}
.sample-cards-list {
  display: grid;
  gap: 10px;
}
.sample-mini-card {
  padding: 10px;
  border-radius: 11px;
  background: var(--surface-subtle);
  border: 1px solid var(--border);
  display: grid;
  gap: 6px;
}
.sample-mini-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  font-size: 12px;
}
.sample-mini-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.accent-link {
  color: #0284c7;
  font-weight: 650;
}
.sample-io-pair {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.sample-io-pair small {
  display: block;
  font-size: 11px;
  color: var(--muted);
  margin-bottom: 3px;
}
.sample-io-pair pre {
  margin: 0;
  padding: 7px 9px;
  border-radius: 8px;
  background: var(--surface);
  border: 1px solid var(--border);
  font-size: 12px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  max-height: 150px;
  overflow: auto;
}
.statement-text-box {
  max-height: 280px;
  overflow: auto;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--surface-subtle);
  border: 1px solid var(--border);
  font-size: 12.5px;
  line-height: 1.65;
  white-space: pre-wrap;
  color: var(--ink-soft);
}
.submission-timeline {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 6px;
}
.submission-timeline li {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 7px 10px;
  border-radius: 10px;
  background: var(--surface-subtle);
  border: 1px solid var(--border);
  font-size: 12.5px;
}
.submission-timeline li.ac {
  border-color: rgba(22, 163, 74, 0.35);
  background: rgba(22, 163, 74, 0.08);
}
.verdict-pill {
  font-weight: 700;
}
.hints-list {
  margin: 0;
  padding-left: 18px;
  display: grid;
  gap: 6px;
  font-size: 13px;
  color: var(--ink-soft);
}
.report-history-list {
  display: grid;
  gap: 6px;
}
.report-history-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 10px;
  border: 1px solid var(--border);
  background: var(--surface-subtle);
  text-align: left;
  font-size: 12.5px;
}
.report-history-item.active {
  border-color: var(--ink);
  background: var(--accent-soft);
}
.practice-form {
  display: grid;
  gap: 12px;
}
.kind-pills {
  display: flex;
  gap: 7px;
  flex-wrap: wrap;
}
.kind-pill {
  padding: 6px 12px;
  border-radius: 99px;
  border: 1px solid var(--border-strong);
  background: var(--surface-subtle);
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-soft);
}
.kind-pill.chosen {
  background: var(--accent);
  color: var(--accent-ink, #ffffff);
  border-color: var(--accent);
}
.field-stack {
  display: grid;
  gap: 5px;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-soft);
}
.code-field-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.form-toggles {
  display: flex;
  gap: 16px;
  flex-wrap: wrap;
}
.check-inline {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--muted);
  cursor: pointer;
}
.check-inline input[type='checkbox'] {
  width: 15px;
  height: 15px;
  margin: 0;
  padding: 0;
}
.form-submit-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.analysis-card {
  display: grid;
  gap: 12px;
  padding: 15px;
  border-radius: 14px;
  background: var(--surface-subtle);
  border: 1px solid var(--border-strong);
}
.analysis-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.coach-source-pill {
  padding: 3px 10px;
  border-radius: 99px;
  font-size: 12px;
  font-weight: 700;
  background: rgba(59, 130, 246, 0.14);
  color: #1d4ed8;
}
.analysis-section {
  display: grid;
  gap: 4px;
}
.analysis-section h3 {
  font-size: 13.5px;
  font-weight: 750;
  color: var(--ink);
}
.analysis-section p {
  font-size: 13.5px;
  color: var(--ink-soft);
  white-space: pre-wrap;
}
.verification-box {
  display: grid;
  gap: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--border);
}
.verification-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.verification-head h3 {
  font-size: 13.5px;
  font-weight: 750;
}
.line-jump-btn {
  padding: 2px 9px;
  border-radius: 99px;
  background: rgba(245, 158, 11, 0.16);
  color: #b45309;
  font-size: 12px;
  font-weight: 700;
}
.line-jump-btn:hover {
  background: rgba(245, 158, 11, 0.28);
}
.verification-case-card {
  display: grid;
  gap: 8px;
  padding: 11px;
  border-radius: 11px;
  background: var(--surface);
  border: 1px solid var(--border);
}
.vcase-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 12.5px;
}
.findings-block {
  display: grid;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--border);
}
.findings-block h3 {
  font-size: 13px;
  font-weight: 750;
}
.findings-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 6px;
}
.findings-list li {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  font-size: 13px;
  color: var(--ink-soft);
}
.followup-block {
  display: grid;
  gap: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--border);
}
.followup-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.followup-form {
  display: grid;
  gap: 8px;
}
.runner-bridge-banner {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding: 14px 18px;
}
.review-two-col {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.accepted-banner {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 10px 12px;
  border-radius: 10px;
  background: rgba(22, 163, 74, 0.1);
  border: 1px solid rgba(22, 163, 74, 0.3);
  color: #15803d;
  font-size: 13px;
  font-weight: 700;
}
.finished-summary-pills {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.text-green {
  color: #16a34a;
}
.practice-skeleton-wrap {
  display: grid;
  gap: 16px;
}
.sk-hero {
  height: 112px;
  border-radius: var(--radius-panel);
}
.sk-col {
  height: 260px;
  border-radius: var(--radius-panel);
}
.sk-col.tall {
  height: 420px;
}
.sk-text {
  height: 120px;
  border-radius: 10px;
}
@media (max-width: 900px) {
  .practice-studio-grid {
    grid-template-columns: 1fr;
  }
  .review-two-col {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 560px) {
  .workspace-seg-bar {
    grid-template-columns: 1fr;
  }
  .sample-io-pair {
    grid-template-columns: 1fr;
  }
}
</style>

<style scoped>
.recall-before {
  display: flex; align-items: center; flex-wrap: wrap; gap: 10px;
  padding: 12px 16px; border-radius: 13px; border: 1px solid var(--border);
  background: var(--surface-subtle); color: var(--ink-soft); font-size: 13.5px; line-height: 1.6;
}
.recall-before > div:first-of-type { flex: 1 1 280px; min-width: 0; overflow-wrap: anywhere; }
.recall-before strong { color: var(--ink); }
.recall-actions { display: flex; flex-wrap: wrap; gap: 4px; }
.recall-again { justify-self: start; align-self: flex-start; }
</style>

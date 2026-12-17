<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  ArrowRight, ArrowUpRight, Check, ChevronRight, Code2, FileCode2,
  FolderOpen, HelpCircle, ListRestart, MessageCircle, PencilLine, RefreshCw, Search, Target, Terminal,
} from 'lucide-vue-next'
import { modelUpdate, traceUpdate } from '../utils/diagnosis'
import DiagnosisCard from './DiagnosisCard.vue'
import { api, ApiError } from '../api'
import type { CapturedProblem } from '../desktop'
import type { AppState, DebugSample, MemoryPayload, Observation, PracticeEvidence, Problem, Task } from '../types'
import { buildCases, causeText, practiceCheck, problemQuestion, verdicts, type TraceNotice } from '../utils/practiceProfile'
import { outcomeLabel } from '../utils/review'

const props = defineProps<{
  state: AppState
  problems: Record<string, Problem>
  memory: MemoryPayload
  busy: boolean
  planned: Task[]
  refreshKey: number
}>()
const emit = defineEmits<{
  login: []
  practice: [problemId: string, stress?: boolean]
  replay: [problem: CapturedProblem]
  settings: []
  browse: [topic: string]
  journal: [id: string]
  discuss: [question: string]
  code: [showReport: boolean]
  retest: [id: string]
  memory: []
  update: [state: AppState]
  refresh: []
  diagnosed: []
}>()

const selected = defineModel<string>('selection', { default: '' })
const w = computed(() => props.state.workspace)
const evidence = ref<PracticeEvidence | null>(null)
const loading = ref(false)
const offset = ref(0)
const more = ref(false)
const loadingMore = ref(false)
let generation = 0
const fault = ref('')
const synced = computed(() => !!w.value.profile.handle && !!w.value.sync.syncedAt &&
  w.value.sync.handle?.toLowerCase() === w.value.profile.handle.toLowerCase())
watch(() => [props.refreshKey, w.value.profile.handle, w.value.sync.syncedAt, w.value.sync.submissionCount], async (_, previous, onCleanup) => {
  generation++
  offset.value = 0
  more.value = false
  loadingMore.value = false
  let cancelled = false
  onCleanup(() => { cancelled = true; generation++ })
  if (previous && previous[1] !== w.value.profile.handle) evidence.value = null
  loading.value = true
  fault.value = ''
  try {
    const data = await api<PracticeEvidence>('/profile/practice')
    if (!cancelled) {
      evidence.value = data
      offset.value = data.attempts.length
      more.value = offset.value === 30
    }
  } catch {
    if (!cancelled) {
      fault.value = '暂时读不到 CF 判题和代码报告。仍可查看本机复盘。'
      evidence.value = null
    }
  } finally {
    if (!cancelled) loading.value = false
  }
}, { immediate: true })

async function loadEarlier() {
  const request = generation
  if (loadingMore.value || !evidence.value || !more.value) return
  loadingMore.value = true
  fault.value = ''
  try {
    const page = await api<PracticeEvidence>('/profile/practice?offset=' + offset.value)
    if (request !== generation) return
    const seen = new Set(evidence.value.attempts.map(r => r.problemId))
    evidence.value.attempts.push(...page.attempts.filter(r => !seen.has(r.problemId)))
    offset.value += page.attempts.length
    more.value = page.attempts.length === 30
  } catch {
    if (request === generation) fault.value = '未能读取更早的 CF 提交，已保留当前记录。'
  } finally {
    if (request === generation) loadingMore.value = false
  }
}
const inbox = ref<TraceNotice[]>([])
const pinned = ref<TraceNotice>()
const showAllNotices = ref(false)
let inboxRequest = 0
let inboxPoll: ReturnType<typeof setTimeout> | undefined
let disposed = false
async function refreshNotices() {
  if (disposed || props.state.demo) return
  clearTimeout(inboxPoll)
  const request = ++inboxRequest
  try {
    const data = await api<TraceNotice[]>('/diagnosis/inbox')
    if (request === inboxRequest && Array.isArray(data)) {
      inbox.value = data
      if (data.some(item => item.analyzing)) inboxPoll = setTimeout(refreshNotices, 2000)
    }
  } catch { /* single-problem cards and the existing profile still work independently */ }
}
onMounted(() => {
  window.addEventListener(traceUpdate, refreshNotices)
  window.addEventListener(modelUpdate, refreshNotices)
})
onUnmounted(() => {
  disposed = true
  clearTimeout(inboxPoll)
  window.removeEventListener(modelUpdate, refreshNotices)
  inboxRequest++
  window.removeEventListener(traceUpdate, refreshNotices)
})
watch(() => [props.refreshKey, w.value.profile.handle, w.value.sync.syncedAt, w.value.sync.submissionCount],
  () => { pinned.value = undefined; void refreshNotices() }, { immediate: true })
const rows = computed(() => buildCases(w.value, props.problems, evidence.value, props.memory.observations, inbox.value))
const pending = computed(() => inbox.value.filter(n => n.pending && rows.value.some(c => c.id === n.problemId)))
function openNotice(item: TraceNotice) {
  select(item.problemId, true)
  pinned.value = item
}
const focus = computed(() => rows.value.filter(c => c.relevant))
const open = computed(() => rows.value.filter(c => !c.passed && c.relevant))
const filter = ref<'focus' | 'open' | 'all'>('focus')
const groups = computed(() => [
  { key: 'focus' as const, name: '值得回看', count: focus.value.length },
  { key: 'open' as const, name: '待解决', count: open.value.length },
  { key: 'all' as const, name: '全部', count: rows.value.length },
])
const query = ref('')
const exactCode = computed(() => {
  const parts = /^(?:CF[-\s]*)?([1-9]\d{0,5})[-\s]*([A-Z]\d?)$/i.exec(query.value.trim())
  return parts ? 'CF-' + parts[1] + '-' + parts[2].toUpperCase() : ''
})
const searching = ref(false)
const lookup = computed(() => exactCode.value || (!query.value.trim() && selected.value.startsWith('CF-') ? selected.value : ''))
// A direct result is cached with the page but never consumes a pagination offset.
// Ignore late responses after the search, account, or sync snapshot has changed.
watch([lookup, loading, more], ([id, pending, hasMore], _, onCleanup) => {
  searching.value = false
  if (!id || pending || !hasMore || !synced.value || !evidence.value ||
    evidence.value.attempts.some(row => row.problemId === id)) return
  searching.value = true
  let cancelled = false
  const timer = window.setTimeout(async () => {
    try {
      const data = await api<PracticeEvidence>('/profile/practice?problemId=' + encodeURIComponent(id))
      if (cancelled || !evidence.value || evidence.value.attempts.some(row => row.problemId === id)) return
      evidence.value.attempts.push(...data.attempts.filter(row => row.problemId === id))
    } catch {
      if (!cancelled) fault.value = '未能查找本机同步的这道题，已保留原有记录。'
    } finally {
      if (!cancelled) searching.value = false
    }
  }, exactCode.value ? 180 : 0)
  onCleanup(() => { cancelled = true; window.clearTimeout(timer) })
})
const mode = computed(() => focus.value.length && !exactCode.value ? filter.value : 'all')
const choices = computed(() => {
  const list = mode.value === 'focus' ? focus.value : mode.value === 'open' ? open.value : rows.value
  const q = query.value.trim().toLowerCase()
  if (!q) return list
  if (exactCode.value) return list.filter(c => c.id === exactCode.value)
  return list.filter(c => [c.code, c.id, c.title, c.subject, c.memo?.text, c.problem?.tags.join(' '),
    ...c.trail.map(v => verdicts[v] || v), ...c.feedback.flatMap(f => [causeText(f), f.note, f.mistakeNote])]
    .join(' ').toLowerCase().includes(q))
})
const current = computed(() => choices.value.find(c => c.id === selected.value) || choices.value[0])
const reviewTask = computed(() => pinned.value?.problemId === current.value?.id
  ? pinned.value?.taskId : current.value?.sessions[0]?.key)
const diagnosisState = ref('')
const hasDiagnosis = computed(() => ['confirmed', 'pending', 'analyzing'].includes(diagnosisState.value))
function onDiagnosis(status: string) {
  if (diagnosisState.value === 'analyzing' && status !== 'analyzing') void refreshNotices()
  diagnosisState.value = status
}
const review = computed(() => current.value?.feedback[0])
const signal = computed(() => current.value?.sessions[0]?.value.reports?.find(r => r.kind !== 'statement'))
const pattern = computed(() => current.value?.patterns.find(o => o.status !== 'stable'))
const related = computed(() => {
  const selectedCase = current.value
  if (!selectedCase?.subject) return []
  const shared = new Set(selectedCase.patterns.filter(o => o.status !== 'stable').map(o => o.id))
  const overlap = (c: typeof selectedCase) => c.patterns.some(o => shared.has(o.id))
  return rows.value.filter(c => c.id !== selectedCase.id && c.relevant &&
    (overlap(c) || c.subject === selectedCase.subject || c.problem?.tags.includes(selectedCase.subject)))
    .sort((a, b) => Number(overlap(b)) - Number(overlap(a))).slice(0, 3)
})
const checkText = computed(() => {
  if (review.value?.confirmedCause != null && review.value.note?.trim()) return review.value.note
  if (current.value?.memo?.sample) return '先跑已存样例，对比预期和现在的输出。若已通过，把关键值调大、调小各试一次，检查修复是否只对这组输入有效。'
  return signal.value?.nextCheck || pattern.value?.reminder || (current.value && practiceCheck(current.value))
})
const patterns = computed(() => props.memory.observations.filter(o => o.active && o.kind === 'error_pattern' && o.cause
  && o.status !== 'stable' && !!o.dueOn).sort((a, b) =>
    Number(b.due) - Number(a.due) || b.problemCount - a.problemCount || a.dueOn.localeCompare(b.dueOn)))
function lastExamples(o: Observation) {
  const distinct = new Map(o.evidence.filter(e => e.role === 'example').map(e => [e.problemId, e]))
  return [...distinct.values()].slice(-2)
}
const showAllPatterns = ref(false)
const detail = ref<HTMLElement>()
const rowList = ref<HTMLElement>()
const navigation = ref<HTMLElement>()
const mobileOpen = ref(false)
function showList() {
  mobileOpen.value = true
  void nextTick(() => {
    navigation.value?.scrollIntoView({ block: 'start' })
    navigation.value?.querySelector('input')?.focus({ preventScroll: true })
  })
}
const noteBox = ref<HTMLTextAreaElement>()
const chosenCheck = (id: string) => props.planned.find(t => t.reviewClaimId === id)
const code = computed(() => evidence.value?.code)
const verdictTrail = computed(() => current.value?.trail.slice(-12) ?? [])
const totalSteps = computed(() => {
  const run = current.value?.run
  return run ? run.errors + Number(run.accepted) : current.value?.trail.length || 0
})
function day(value: number | string) {
  if (!value) return ''
  const date = new Date(value)
  if (!Number.isFinite(date.getTime())) return ''
  const sameYear = date.getFullYear() === new Date().getFullYear()
  return date.toLocaleDateString('zh-CN', {
    year: sameYear ? undefined : 'numeric', month: 'numeric', day: 'numeric', timeZone: 'Asia/Shanghai',
  })
}
function select(id: string, fromRelated = false) {
  pinned.value = undefined
  if (fromRelated) { query.value = ''; filter.value = 'all' }
  selected.value = id
  mobileOpen.value = false
  void nextTick(() => {
    if (window.matchMedia('(max-width: 840px)').matches) {
      navigation.value?.scrollIntoView({ block: 'start' })
      detail.value?.focus({ preventScroll: true })
    } else if (fromRelated) {
      detail.value?.scrollIntoView({ block: 'start' })
      rowList.value?.querySelector<HTMLElement>('[aria-pressed=true]')?.scrollIntoView({ block: 'nearest' })
    }
  })
}
watch([mode, query], () => { if (rowList.value) rowList.value.scrollTop = 0 })
watch(rows, list => {
  if (!selected.value || !list.some(c => c.id === selected.value)) return
  if (!list.find(c => c.id === selected.value)?.relevant && filter.value === 'focus') filter.value = 'all'
}, { immediate: true })

// Keep edits separate per problem. A delayed response must not replace the next problem's text.
const drafts = ref<Record<string, { text: string; topic: string; sample: DebugSample; error: string }>>({})
const draft = computed(() => current.value && drafts.value[current.value.id])
const hasSample = computed(() => draft.value && Object.values(draft.value.sample).some(v => v.trim().length > 0))
function emptySample(): DebugSample {
  return { input: '', expected: '', actual: '' }
}
function discuss() {
  if (!current.value) return
  selected.value = current.value.id
  emit('discuss', problemQuestion(current.value))
}
function replay() {
  const row = current.value
  const sample = row?.memo?.sample
  if (!row || !sample) return
  selected.value = row.id
  emit('replay', {
    practiceUsername: props.state.demo ? undefined : props.state.username,
    practiceTaskId: reviewTask.value,
    id: row.id, source: 'practice-note', code: row.code, name: row.title, url: row.problem?.url,
    tests: [{ input: sample.input, expected: sample.expected }],
  })
}
const saving = ref('')
const saved = ref('')
function editNote() {
  if (props.state.demo) return emit('login')
  const row = current.value
  if (!row) return
  selected.value = row.id
  drafts.value[row.id] = {
    text: row.memo?.text || '',
    sample: row.memo?.sample ? { ...row.memo.sample } : emptySample(),
    topic: row.memo?.topic || row.feedback[0]?.confirmedTopic || '',
    error: '',
  }
  saved.value = ''
  void nextTick(() => noteBox.value?.focus())
}
async function saveNote(remove = false) {
  const row = current.value
  const entry = draft.value
  if (!entry || !row || props.busy || saving.value) return
  if (remove && !window.confirm('移除这条卡点、已存样例和关联的记忆依据？原始复盘与判题记录会保留。')) return
  entry.error = ''
  if (!remove && hasSample.value && (!entry.sample.input.trim() || !entry.sample.expected.trim())) {
    entry.error = '请填写出错输入和预期输出，或清空样例只保存文字。'
    return
  }
  saving.value = row.id
  const owner = props.state.username
  try {
    const result = await api<AppState>('/profile/practice/note', 'PUT', {
      revision: props.state.revision, problemId: row.id, text: remove ? '' : entry.text.trim(), topic: remove ? '' : entry.topic,
      sample: !remove && hasSample.value ? entry.sample : null,
    })
    if (result.username !== owner || props.state.username !== owner) return
    delete drafts.value[row.id]
    saved.value = remove ? '' : row.id
    emit('update', result)
  } catch (e) {
    if (e instanceof ApiError && e.status === 409) emit('refresh')
    entry.error = e instanceof Error ? e.message : '保存失败，文字还在，请重试。'
  } finally {
    saving.value = ''
  }
}
</script>

<template>
  <div class="practice-profile">
    <section v-if="pending.length" class="pp-inbox" aria-label="待确认的错因">
      <strong>待确认的错因 · {{ pending.length }}</strong>
      <button v-for="item in pending.slice(0, showAllNotices ? pending.length : 5)" :key="item.problemId + ':' + item.taskId"
        type="button" @click="openNotice(item)" :aria-pressed="current?.id === item.problemId && (reviewTask || '') === item.taskId">
        {{ problems[item.problemId]?.code || item.problemId }}
        <small v-if="pending.filter(n => n.problemId === item.problemId).length > 1">{{ day(item.updated) }}</small>
        <ChevronRight :size="13" />
      </button>
      <button v-if="pending.length > 5" type="button" @click="showAllNotices = !showAllNotices">{{ showAllNotices ? '收起' : '查看全部' }}</button>
    </section>
    <div v-if="fault" role="alert" class="notice error">
      {{ fault }} <button type="button" class="text-button" @click="emit('refresh')">重试</button>
    </div>
    <div v-if="loading && !evidence && !rows.length" class="skeleton-box practice-placeholder" role="status">正在读取训练记录…</div>
    <section v-else-if="!rows.length" class="panel pp-empty">
      <div class="empty-mark"><Code2 :size="26" /></div>
      <div>
        <h2>从你写过的代码开始</h2>
        <p>做一道题，或同步 CF 提交。这里会按题整理判题过程、调试卡点和你的复盘。</p>
        <div class="actions">
          <button class="button primary" type="button" @click="emit('browse', '')">去题库练习 <ArrowRight :size="15" /></button>
          <button class="button outline" type="button" @click="emit('settings')">{{ synced ? '查看 CF 同步' : '绑定 Codeforces' }}</button>
          <button v-if="!code" class="button outline" type="button" @click="emit('code', false)">打开本地目录</button>
        </div>
      </div>
    </section>
    <section v-else class="panel pp-board" aria-label="实战记录">
      <div ref="navigation" class="case-nav" :class="{ 'list-open': mobileOpen }">
        <div class="nav-head">
          <h2>实战记录</h2>
          <span v-if="loading" class="muted"><RefreshCw class="spinning" :size="13" /> 更新中</span>
          <span v-else class="wide-only">按题合并</span>
          <button type="button" class="pp-link mobile-cases" :aria-expanded="mobileOpen" aria-controls="profile-case-list"
            @click="mobileOpen = !mobileOpen">
            {{ mobileOpen ? '收起列表' : '切换题目 · 共 ' + rows.length + ' 题' }}
          </button>
        </div>
        <label class="pp-search">
          <Search :size="15" />
          <input v-model="query" type="search" placeholder="题号、专题、WA、卡点…" aria-label="搜索实战记录" />
        </label>
        <div v-if="exactCode" class="pp-info code-query">
          <span>{{ searching ? '查找本机已同步的记录…' : '按完整题号查找' }}</span>
          <button class="pp-link" type="button" @click="query = ''">清除搜索</button>
        </div>
        <div v-else-if="focus.length" class="case-filters" role="group" aria-label="筛选实战记录">
          <button v-for="g in groups" :key="g.key" type="button" :aria-pressed="mode === g.key" @click="filter = g.key">
            {{ g.name }} <i class="mono">{{ g.count }}</i>
          </button>
        </div>
        <div id="profile-case-list" ref="rowList" class="case-list" aria-label="题目列表">
          <button v-for="row in choices" :key="row.id" type="button" class="case-item" :aria-pressed="current?.id === row.id"
            @click="select(row.id)">
            <span class="entry-main">
              <span class="entry-title"><b class="mono">{{ row.code }}</b><span>{{ row.title }}</span></span>
              <span class="entry-meta">
                <span class="entry-status" :class="{ done: row.passed }">{{ row.status }}</span>
                <span v-if="row.subject" class="entry-subject">{{ row.subject }}</span>
                <time>{{ day(row.at) }}</time>
              </span>
            </span>
            <ChevronRight :size="15" aria-hidden="true" />
          </button>
        </div>
        <div class="source-note">
          <template v-if="synced">
            <span>CF {{ evidence?.attempts.length ?? 0 }} 题 + 站内练习{{ w.sync.truncated ? ' · 历史不完整' : '' }}</span>
            <button v-if="more" class="pp-link" type="button" :disabled="loadingMore" @click="loadEarlier">
              {{ loadingMore ? '加载中…' : '更早的 CF 记录' }}
            </button>
          </template>
          <button v-else class="text-button" type="button" @click="emit('settings')">同步 CF 提交 <ArrowRight :size="13" /></button>
        </div>
      </div>

      <article v-if="current" ref="detail" tabindex="-1" class="case-detail" aria-label="本题复盘">
        <div class="case-heading">
          <div class="crumbs">
            <b class="mono">{{ current.problem?.platform }} {{ current.code }}</b>
            <span v-if="current.problem?.rating" class="mono">{{ current.problem.rating }} 分</span>
            <span v-if="current.subject">{{ current.subject }}</span>
            <a v-if="current.problem?.url" :href="current.problem.url" target="_blank" rel="noopener noreferrer">原题 <ArrowUpRight :size="13" /></a>
          </div>
          <h2>{{ current.title }}</h2>
        </div>
        <div class="pp-data">
          <div v-if="verdictTrail.length" class="trail-line">
            <span class="evidence-name">{{ current.run ? 'CF 判题' : '本次判题' }}</span>
            <div class="trail" aria-label="判题顺序">
              <span v-if="totalSteps > verdictTrail.length" class="faded">前 {{ totalSteps - verdictTrail.length }} 次已收起</span>
              <template v-for="(v, i) in verdictTrail" :key="i">
                <ArrowRight v-if="i" :size="12" aria-hidden="true" />
                <b class="mono" :class="{ ok: v === 'OK' }">{{ verdicts[v] || v }}</b>
              </template>
            </div>
            <span class="faded">{{ current.run?.accepted ? '截至首次 AC' : '共 ' + totalSteps + ' 次' }}</span>
          </div>
          <div v-if="review" class="trail-line">
            <span class="evidence-name">站内复盘</span>
            <strong>{{ outcomeLabel(review.outcome) }}</strong>
            <span>{{ review.minutes }} 分钟</span>
            <time>{{ day(review.createdAt) }}</time>
            <button class="pp-link" type="button" @click="emit('journal', current.id)">查看记录{{ current.feedback.length > 1 ? ' × ' + current.feedback.length : '' }}</button>
          </div>
          <div v-else-if="!current.run || current.inProgress" class="trail-line">
            <span class="evidence-name">站内练习</span><strong>{{ current.status }}</strong><time>{{ day(current.at) }}</time>
          </div>
        </div>

        <div v-if="!draft && pinned && pinned.problemId === current.id && pinned.taskId !== (current.sessions[0]?.key || '')" class="flex-title">
          <span>{{ day(pinned.updated) }} 的调试线索</span>
          <button type="button" class="pp-link" @click="pinned = undefined">返回最近练习</button>
        </div>
        <DiagnosisCard v-if="!draft && !state.demo && current.problem" :key="current.id"
          :problem-id="current.id" :task-id="reviewTask" :username="state.username"
          :ai-configured="state.aiConfigured" :refresh-key="refreshKey"
          @status="onDiagnosis" @changed="emit('diagnosed')" />
        <div v-if="!draft" class="experience">
          <div class="flex-title">
            <h3><PencilLine :size="15" />{{ current.memo ? '我的卡点' : causeText(review) ? '复盘中的错因' : '补充记录（选填）' }}</h3>
            <button v-if="current.problem" type="button" class="pp-link" @click="editNote">
              {{ current.memo ? '编辑卡点' : '记下卡点' }}
            </button>
          </div>
          <p v-if="current.memo?.text">{{ current.memo.text }}</p>
          <p v-else-if="current.memo?.sample">这里记录了当时的输入和输出，具体原因仍待核对。</p>
          <p v-else-if="causeText(review)">{{ causeText(review) }}</p>
          <p v-else-if="review?.mistakeNote"><span class="pending">待核对</span>{{ review.mistakeNote }}</p>
          <p v-else-if="review?.note && review.confirmedCause == null">{{ review.note }}</p>
          <p v-else-if="!hasDiagnosis && current.run?.errors && !review">CF 记录了 {{ current.run.errors }} 次未通过{{ current.run.accepted ? '，随后通过' : '' }}。具体原因还需要结合代码确认。</p>
          <p v-else-if="!hasDiagnosis && current.inProgress">这道题还在练习中。回到陪练可以继续调试，保留原来的计时和记录。</p>
          <p v-else-if="!hasDiagnosis && current.run?.accepted && !review">CF 已通过，是否借助过提示尚不清楚。</p>

          <small v-if="saved === current.id" class="saved" role="status"><Check :size="13" />已保存到本题</small>
          <details v-if="current.memo && (causeText(review) || review?.mistakeNote || review?.note)">
            <summary>查看原复盘</summary><p>{{ causeText(review) || review?.mistakeNote || review?.note }}</p>
          </details>
          <div v-if="current.memo?.sample" class="sample-case">
            <div class="flex-title">
              <strong>我的出错样例</strong>
              <button type="button" class="pp-link" @click="replay"><Terminal :size="15" />带样例去对拍</button>
            </div>
            <div class="sample-io">
              <div><span>出错输入</span><pre>{{ current.memo.sample.input }}</pre></div>
              <div><span>预期输出</span><pre>{{ current.memo.sample.expected }}</pre></div>
              <div v-if="current.memo.sample.actual"><span>当时的输出</span><pre>{{ current.memo.sample.actual }}</pre></div>
            </div>
          </div>
          <details v-if="signal" class="clue">
            <summary>陪练分析 · 待核对{{ signal.findings?.[0]?.line ? ' · 第 ' + signal.findings[0].line + ' 行' : '' }}</summary>
            <p>{{ signal.findings?.[0]?.observation || signal.diagnosis }}</p>
            <p v-if="signal.findings?.[0]?.nextCheck">{{ signal.findings[0].nextCheck }}</p>
          </details>
        </div>
        <form v-else :key="current.id" class="annotation" @submit.prevent="saveNote()">
          <label>这次实际卡在哪里？
            <textarea ref="noteBox" v-model="draft.text" rows="2" maxlength="400" :disabled="!!saving"
              placeholder="例如：用错了 upper_bound，等于预算的那一件没算进去" />
          </label>
          <p>可以只写一句，或只留样例。可识别的错因会关联教练记忆，成绩和训练时长不变。</p>
          <details class="sample-case" :open="!!current.memo?.sample">
            <summary>保留一组出错样例（选填）</summary>
            <p>请用小输入复现，每项最多 4096 字。样例不会随「问教练」发送。</p>
            <div class="sample-io">
              <label>出错输入<textarea v-model="draft.sample.input" rows="3" :disabled="!!saving" maxlength="4096" spellcheck="false" /></label>
              <label>预期输出<textarea v-model="draft.sample.expected" rows="3" :disabled="!!saving" maxlength="4096" spellcheck="false" /></label>
              <label>当时的输出（选填）<textarea v-model="draft.sample.actual" rows="3" :disabled="!!saving" maxlength="4096" spellcheck="false" /></label>
            </div>
            <button v-if="hasSample" type="button" class="pp-link remove" :disabled="!!saving" @click="draft.sample = emptySample()">清空样例</button>
          </details>
          <div class="editor-actions">
            <select v-if="(current.problem?.tags.length ?? 0) > 1" v-model="draft.topic" aria-label="卡点专题" :disabled="!!saving">
              <option value="">根据题目判断</option>
              <option v-for="tag in current.problem?.tags" :key="tag" :value="tag">{{ tag }}</option>
            </select>
            <button class="button primary compact-btn" type="submit" :disabled="busy || !!saving || (!draft.text.trim() && !hasSample)">
              {{ saving ? '保存中…' : '保存卡点' }}
            </button>
            <button type="button" class="text-button" :disabled="!!saving" @click="delete drafts[current.id]">取消</button>
            <button v-if="current.memo" type="button" class="text-button remove" :disabled="busy || !!saving" @click="saveNote(true)">移除</button>
          </div>
          <p v-if="draft.error" role="alert">{{ draft.error }}</p>
        </form>

        <div v-if="!draft && (!hasDiagnosis || current.memo?.sample || (review?.confirmedCause != null && review.note))" class="next-action">
          <div class="flex-title">
            <h3><Target :size="16" />{{ review?.confirmedCause != null && review.note ? '我写的下次检查' : '下一步怎么查' }}</h3>
            <span v-if="pattern && pattern.problemCount > 1">同类错因出现于 {{ pattern.problemCount }} 题</span>
          </div>
          <p>{{ checkText }}</p>
        </div>
        <div v-if="!draft && related.length" class="related">
          <span>同专题回看</span>
          <button v-for="row in related" :key="row.id" class="related-item" type="button"
            :title="row.title" @click="select(row.id, true)">
            <b class="mono">{{ row.code }}</b>
            <span>{{ row.status }}</span>
          </button>
        </div>
        <div v-if="!draft" class="actions">
          <button v-if="current.problem" class="button primary" type="button" :disabled="busy" @click="emit('practice', current.id)">
            <Code2 :size="16" />{{ current.inProgress ? '继续练习' : current.passed ? '重练原题' : '去调试' }}
          </button>
          <button v-if="current.problem" class="button outline" type="button" :disabled="busy"
            title="进入单题陪练的对拍与压测，不会自动运行程序" @click="emit('practice', current.id, true)">
            <Terminal :size="15" />对拍排查
          </button>
          <button class="button outline" type="button" @click="discuss">
            <MessageCircle :size="15" />问教练
          </button>
          <button v-if="current.subject" class="pp-link" type="button" @click="emit('browse', current.subject)">
            同专题练习 <ArrowRight :size="14" />
          </button>
        </div>
        <p v-if="!current.problem" class="faded">题库没有收录这道题，仍可带着判题记录问教练。</p>
        <button type="button" class="to-list pp-link" @click="showList">返回题目列表</button>
      </article>
      <article v-else class="no-results">
        <Search :size="20" /><strong>{{ searching ? '正在查找这道题…' : '没有匹配的记录' }}</strong>
        <button v-if="query.trim() && mode !== 'all'" type="button" class="pp-link" @click="filter = 'all'">在全部记录中查找</button>
        <button type="button" class="pp-link" @click="query = ''; filter = 'all'">查看全部记录</button>
      </article>
    </section>


    <div class="pp-lower">
      <section class="panel follow" aria-label="换题验证">
        <div class="flex-title">
          <h2><ListRestart :size="18" />换题验证</h2>
          <button type="button" class="pp-link" @click="emit('memory')">教练记忆 <ArrowRight :size="14" /></button>
        </div>
        <p v-if="!patterns.length" class="helper">确认一次错因后，可以在不同题里检查它还会不会出现。暂时没有待验证的错因。</p>
        <template v-else>
          <p class="helper">相同专题和错因按题合并。换题独立通过并核对后才计入进度。</p>
          <div v-for="o in patterns.slice(0, showAllPatterns ? patterns.length : 3)" :key="o.id" class="follow-row">
            <div>
              <strong>{{ o.topic || '综合' }} · {{ o.cause }}</strong>
              <span class="progress" :aria-label="'独立验证 ' + o.validations + ' 次'">
                <i v-for="step in 2" :key="step" :class="{ filled: step <= o.validations }" />{{ o.validations }}/2
              </span>
            </div>
            <div class="pp-info">
              <span>{{ o.problemCount }} 道题</span><span>{{ o.due ? '已到期' : o.dueOn.slice(5) + ' 起复测' }}</span>
              <button v-for="e in lastExamples(o)" :key="e.feedbackId" type="button"
                class="pp-link mono" @click="select(e.problemId, true)">{{ e.code }}</button>
            </div>
            <button v-if="chosenCheck(o.id)" class="button outline compact-btn row-action" type="button" :disabled="busy"
              @click="emit('practice', chosenCheck(o.id)!.problemId)">开始复测</button>
            <button v-else-if="o.due" class="button outline compact-btn row-action" type="button" :disabled="busy"
              @click="emit('retest', o.id)">安排复测</button>
            <button v-else class="pp-link row-action" type="button" @click="emit('browse', o.topic)">同类练习</button>
          </div>
          <button v-if="patterns.length > 3" class="pp-link more" type="button" :aria-expanded="showAllPatterns" @click="showAllPatterns = !showAllPatterns">
            {{ showAllPatterns ? '收起' : '展开全部 ' + patterns.length + ' 项' }}
          </button>
        </template>
      </section>

      <section class="panel follow" aria-label="本地代码线索">
        <div class="flex-title">
          <h2><FileCode2 :size="18" />本地代码线索</h2>
          <button v-if="code" type="button" class="pp-link" @click="emit('code', true)">查看报告 <ArrowRight :size="14" /></button>
        </div>
        <template v-if="code">
          <p class="helper">{{ day(code.analyzedAt) }} 扫描 {{ code.files }} 个文件。<template v-if="code.clues.length">以下位置值得核对，未计入错题。</template></p>
          <p v-if="!code.clues.length" class="helper">暂无明确的异常位置。能找到实现的专题只代表接触过。</p>
          <div v-if="code.topics?.length" class="related code-topics">
            <button v-for="t in code.topics" :key="t.name" class="related-item" type="button"
              :title="'找一道' + t.name + '题，用实际编码验证'" @click="emit('browse', t.name)">
              <b>{{ t.name }}</b>{{ t.files }} 个文件 <ArrowRight :size="12" />
            </button>
          </div>
          <div v-for="(clue, i) in code.clues" :key="i" class="code-clue">
            <div>
              <b>{{ clue.kind }}</b>
              <code>{{ clue.file }}:{{ clue.line }}</code>
              <span v-if="clue.affectedFiles > 1">同类线索涉及 {{ clue.affectedFiles }} 个文件</span>
            </div>
            <p>{{ clue.observation }}</p>
          </div>
        </template>
        <template v-else>
          <p class="helper">选一个 C/C++ 目录，扫描后可在这里查看可能溢出的运算、越界访问等线索及对应行号。</p>
          <button class="button outline" type="button" @click="emit('code', false)"><FolderOpen :size="15" />选择本地目录</button>
        </template>
      </section>
    </div>
    <details class="scope">
      <summary><HelpCircle :size="14" /> 这些记录怎么算？</summary>
      <p>本页按题号合并站内练习和复盘。CF 每次读取最近 30 道题，可加载更早的记录。输入完整 CF 题号（如 706B）可直接查找本机已同步的历史，其他关键词筛选已加载的记录。CF 按提交时间排到首次 AC，最多展示最后 12 个有效判定，待判与系统异常不计入。站内结果与 CF 判题分别保留。</p>
      <p>「值得回看」包含练习中、曾有未通过提交、使用过帮助、待确认和写过卡点的题。「待解决」只保留还在练习或最近未见通过的题。系统会核对本题最近一次陪练的代码改动、测试摘要与判题结果。单凭 WA 无法定位错因，确认教练的推测只会更新记忆，不增加成绩。</p>
    </details>
  </div>
</template>

<style scoped>
.practice-profile {
  --pp-ink: #086859;
  --pp-ok: #13795d;
  --pp-warn: #a14a0e;
  --pp-fill: #e9f7f3;
  --pp-light: #f1faf7;
  --pp-amber: #fff1e5;
  --pp-edge: #b6dfd5;
  display: grid; gap: 16px; min-width: 0; color: var(--ink-soft);
  font-size: 14px; line-height: 1.6; overflow-wrap: anywhere;
}
:global(:root[data-theme=dark] .practice-profile) {
  --pp-ink: #7ddaca; --pp-ok: #77dfbc; --pp-warn: #ffc488;
  --pp-fill: #153937; --pp-light: #112d31; --pp-amber: #412d23; --pp-edge: #285954;
}
.pp-inbox,.pp-inbox button { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.pp-inbox { padding: 12px 16px; color: var(--pp-ink); background: var(--pp-light); border: 1px solid var(--pp-edge); border-radius: 14px; }
.pp-inbox strong { margin-right: 4px; font-size: 13px; }
.pp-inbox button { border: 1px solid var(--pp-edge); border-radius: 8px; padding: 5px 10px; background: var(--surface); color: inherit; cursor: pointer; font-size: 13px; }
.pp-inbox button[aria-pressed=true],.pp-inbox button:hover { background: var(--pp-fill); border-color: var(--pp-ink); }
.practice-profile :where(h2,h3) { color: var(--ink); font-weight: 700; }
.practice-profile h2 { font-size: 17px; line-height: 1.45; }
.practice-profile h3 { font-size: 14px; line-height: 1.5; }
.practice-profile :where(h2,h3,.pp-link,.actions,.flex-title,.nav-head,.case-filters,.entry-title,.entry-meta,
  .trail-line,.trail,.saved,.pp-info,.editor-actions,.crumbs,.crumbs a,.progress,.scope summary) {
  display: flex; gap: 7px; align-items: center;
}
.practice-profile :where(.flex-title,.nav-head) { justify-content: space-between; }
.practice-profile :where(.actions,.flex-title,.trail-line,.trail,.pp-info,.editor-actions,.crumbs) { flex-wrap: wrap; }
.practice-profile :where(.faded,.helper,.source-note,.nav-head span,.pp-info,.scope,.flex-title span) {
  color: var(--muted); font-size: 12.5px;
}
.practice-profile .pp-link { color: var(--pp-ink); font-size: 13px; font-weight: 650; gap: 4px; }
.practice-profile .pp-link:hover { text-decoration: underline; text-underline-offset: 3px; }
.practice-profile button:focus-visible, .scope summary:focus-visible { outline: 2px solid var(--pp-ink); outline-offset: 2px; }
.practice-profile .actions { gap: 10px; }
.actions .pp-link { padding: 6px 3px; margin-left: 3px; }
.practice-placeholder { min-height: 320px; padding: 28px; }
.pp-empty { display: flex; padding: clamp(20px, 4vw, 44px); gap: 18px; align-items: flex-start; }
.pp-empty h2 { font-size: 21px; }
.pp-empty p { max-width: 540px; margin: 8px 0 20px; color: var(--muted); }
.empty-mark { display: grid; place-items: center; width: 50px; height: 50px; flex-shrink: 0; background: var(--pp-fill); color: var(--pp-ink); border-radius: 14px; }
.pp-board { display: grid; grid-template-columns: clamp(295px, 34%, 410px) minmax(0, 1fr); overflow: hidden; }
.case-nav {
  min-width: 0; display: flex; flex-direction: column; gap: 11px; padding: 20px 0 13px;
  background: color-mix(in srgb, var(--surface-subtle) 65%, transparent); border-right: 1px solid var(--border);
}
.nav-head,.case-filters,.pp-search,.source-note,.code-query { margin: 0 18px; }
.code-query { justify-content: space-between; }
.pp-search {
  display: flex; align-items: center; gap: 7px; padding: 0 10px; color: var(--muted); border-radius: 9px;
  background: var(--surface); border: 1px solid var(--border-strong);
}
.pp-search:focus-within { border-color: var(--pp-ink); box-shadow: 0 0 0 2px var(--pp-edge); }
.pp-search input { min-width: 0; flex: 1; padding: 8px 0; color: var(--ink); background: transparent; border: 0; outline: none; font-size: 13px; box-shadow: none; }
.case-filters { justify-content: space-between; gap: 3px; }
.case-filters button { font-size: 12.5px; padding: 4px 6px; color: var(--muted); border-radius: 6px; }
.case-filters i { font-style: normal; font-size: 12px; }
.case-filters button[aria-pressed=true] { color: var(--pp-ink); background: var(--pp-fill); font-weight: 700; }
.case-list { max-height: 282px; overflow-y: auto; overscroll-behavior: contain; scrollbar-width: thin; padding: 2px 9px; }
.case-item {
  display: flex; align-items: center; gap: 8px; width: 100%; min-width: 0; text-align: left; padding: 11px 10px;
  border: 1px solid transparent; color: var(--ink-soft); border-radius: 10px; transition: background .14s;
}
.case-item + .case-item { margin-top: 2px; }
.case-item:hover { background: var(--accent-soft); }
.case-item[aria-pressed=true] { color: var(--pp-ink); background: var(--pp-fill); border-color: var(--pp-edge); }
.case-item > svg { flex-shrink: 0; color: var(--muted); opacity: 0.55; }
.case-item[aria-pressed=true] > svg { color: var(--pp-ink); opacity: 1; }
.entry-main { flex: 1; min-width: 0; }
.entry-title { font-size: 13.5px; font-weight: 600; }
.entry-title span,.entry-subject { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.entry-title b { flex-shrink: 0; font-size: 13px; }
.entry-meta { margin-top: 5px; color: var(--muted); font-size: 12px; gap: 9px; }
.entry-meta time { margin-left: auto; flex-shrink: 0; }
.entry-status { color: var(--pp-warn); flex-shrink: 0; font-weight: 600; }
.done { color: var(--pp-ok); }
.source-note { margin-top: auto; display: flex; gap: 4px 8px; align-items: center; justify-content: space-between; flex-wrap: wrap; }
.case-detail,.no-results { scroll-margin-top: 76px; padding: clamp(20px, 2.1vw, 32px); display: flex; flex-direction: column; gap: 17px; min-width: 0; }
.case-detail .actions { margin-top: 5px; }
.related { font-size: 12.5px; display: flex; align-items: center; flex-wrap: wrap; gap: 9px; color: var(--muted); }
.related-item { background: var(--surface-subtle); border: 1px solid var(--border); border-radius: 7px; padding: 5px 8px; display: inline-flex; gap: 6px; align-items: baseline; }
.code-topics { margin-top: 12px; }
.related-item b { color: var(--ink-soft); }
.related-item:hover { border-color: var(--pp-edge); color: var(--pp-ink); background: var(--pp-light); }
.no-results { align-items: center; justify-content: center; min-height: 180px; }
.crumbs { font-size: 13px; color: var(--muted); gap: 12px; }
.crumbs b { color: var(--pp-ink); background: var(--pp-fill); border-radius: 6px; padding: 2px 8px; }
.crumbs a { margin-left: auto; gap: 2px; text-decoration: none; color: var(--muted); }
.crumbs a:hover { color: var(--pp-ink); }
.case-heading h2 { display: block; font-size: clamp(20px, 2vw, 25px); line-height: 1.35; margin-top: 9px; letter-spacing: -0.02em; }
.pp-data { display: grid; gap: 9px; font-size: 13px; padding: 13px 0; border-block: 1px solid var(--border); }
.trail-line { gap: 9px; }
.trail-line .pp-link { margin-left: auto; }
.evidence-name { width: 63px; color: var(--muted); }
.trail { gap: 5px; font-size: 12px; color: var(--muted); }
.trail b { color: var(--pp-warn); background: var(--pp-amber); padding: 2px 7px; border-radius: 5px; }
.trail b.ok { color: var(--pp-ok); background: var(--pp-fill); }
.experience p,.next-action p,.code-clue p { margin-top: 5px; white-space: pre-wrap; line-height: 1.7; }
.next-action { padding: 14px 16px; background: var(--pp-light); border: 1px solid var(--pp-edge); border-radius: 12px; }
.next-action h3,.saved { color: var(--pp-ink); }
.pending { font-size: 12px; color: var(--pp-warn); margin-right: 7px; }
.experience details { margin-top: 8px; color: var(--muted); font-size: 13px; }
.practice-profile summary { cursor: pointer; }
.sample-case { min-width: 0; background: var(--surface-subtle); border: 1px solid var(--border); border-radius: 12px; padding: 10px 12px; font-size: 13px; }
.experience .sample-case { margin-top: 10px; }
.sample-case summary { cursor: pointer; font-weight: 600; color: var(--pp-ink); }
.sample-case p { margin-top: 8px; }
.sample-case .remove { margin-top: 10px; }
.sample-io { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(125px,100%),1fr)); gap: 10px; margin-top: 10px; }
.sample-io > * { min-width: 0; font-size: 12.5px; }
.sample-io span { color: var(--muted); }
.sample-io pre { max-height: 115px; padding: 7px 9px; border-radius: 6px; background: var(--surface); white-space: pre; overflow: auto; margin: 4px 0 0; }
.annotation .sample-io textarea { display: block; min-width: 0; width: 100%; font-family: monospace; padding: 6px 8px; }
.annotation { display: grid; grid-template-columns: minmax(0,1fr); gap: 9px; }
.annotation label { display: grid; gap: 6px; font-weight: 650; }
.annotation textarea { resize: vertical; line-height: 1.6; padding: 10px 12px; font-weight: 400; min-height: 78px; }
.annotation p { color: var(--muted); font-size: 13px; }
.annotation p[role=alert],.annotation .remove { color: var(--pp-warn); }
.annotation select { max-width: 100%; min-width: 0; width: auto; font-size: 13px; }
.editor-actions { gap: 12px; }
.pp-lower { display: grid; gap: 16px; grid-template-columns: 1.2fr 1fr; align-items: start; }
.follow { min-width: 0; padding: 20px 22px; }
.follow h2 svg { color: var(--pp-ink); }
.follow .helper { margin-top: 8px; font-size: 13px; line-height: 1.7; }
.follow .helper + button { margin-top: 14px; }
.follow-row,.code-clue { border-top: 1px solid var(--border); padding-top: 13px; margin-top: 13px; }
.follow-row { display: grid; grid-template-columns: minmax(0,1fr) auto; gap: 5px 9px; }
.row-action { grid-column: 2; grid-row: 1 / 3; align-self: center; }
.progress { display: inline-flex !important; gap: 3px; color: var(--muted); font-size: 12px; margin-left: 7px; }
.progress i { width: 14px; height: 6px; border-radius: 3px; background: var(--border-strong); }
.progress .filled { background: var(--pp-ok); }
.pp-info { gap: 9px; }
.more { margin-top: 17px; }
.code-clue div { display: flex; gap: 8px; align-items: baseline; flex-wrap: wrap; color: var(--muted); font-size: 12px; }
.code-clue b { color: var(--pp-warn); }
.code-clue code { color: var(--ink); }
.code-clue p { font-size: 13px; }
.scope summary { width: fit-content; }
.scope p { margin-top: 8px; }
.to-list,.mobile-cases { display: none !important; }
@media (max-width: 980px) {
  .pp-lower { grid-template-columns: minmax(0,1fr); }
  .case-detail { gap: 14px; }
}
@media (max-width: 840px) {
  .pp-board { grid-template-columns: minmax(0,1fr); }
  .case-nav { scroll-margin-top: 80px; border-right: 0; border-bottom: 1px solid var(--border); gap: 8px; padding: 8px 0; }
  .case-nav:not(.list-open) > :not(.nav-head),.wide-only { display: none; }
  .mobile-cases { display: inline-flex !important; min-height: 36px; padding-inline: 6px; }
  .case-list { max-height: 200px; }
  .case-filters { justify-content: flex-start; gap: 12px; }
  .case-item { padding: 8px 10px; }
  .case-detail { padding: 18px; }
  .to-list { display: inline-flex !important; align-self: flex-start; }
  .source-note { margin-top: 0; }
}
@media (max-width: 540px) {
  .pp-empty { flex-direction: column; }
  .case-filters { gap: 2px; justify-content: space-between; }
  .case-detail,.follow { padding: 16px; }
  .sample-io { grid-template-columns: minmax(0,1fr); }
  .follow-row { grid-template-columns: minmax(0,1fr); }
  .row-action { grid-column: 1; grid-row: auto; justify-self: start; }
  .trail-line .pp-link { margin-left: 0; }
  .crumbs { gap: 7px; }
  .entry-meta { gap: 7px; }
  .next-action { padding: 12px; }
}
</style>

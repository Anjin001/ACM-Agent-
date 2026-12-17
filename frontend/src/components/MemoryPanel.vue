<script setup lang="ts">
import { computed, ref } from 'vue'
import type { MemoryEvent, Observation, RecallTrack } from '../types'

const props = defineProps<{
  observations: Observation[]
  tracks?: RecallTrack[]
  events: MemoryEvent[]
  busy?: string
  scheduled: string[]
}>()
const emit = defineEmits<{
  correct: [id: string, statement: string | undefined, active: boolean]
  retest: [id: string]
  locate: [problemId: string]
  remove: [id: string]
  add: [kind: string, statement: string]
  refresh: []
}>()

const kindLabels: Record<string, string> = {
  goal: '训练目标',
  exposure: '接触过的专题 · 独立能力待验证',
  constraint: '约束',
  error_pattern: '易错点',
  code_issue: '代码问题',
  strength: '优势',
}
const kindOrder = ['error_pattern', 'constraint', 'goal', 'strength', 'exposure', 'code_issue']
const tracksById = computed(() => new Map((props.tracks || []).map(t => [t.key, t])))
const scope = ref('all')
const search = ref('')
const selectedCause = ref('')
const filters = [
  { key: 'all', text: '全部' },
  { key: 'due', text: '待复测' },
  { key: 'stable', text: '已稳定' },
  { key: 'off', text: '已停用' },
]
function matches(o: Observation, key: string) {
  if (key === 'off') return !o.active
  if (key === 'due') return o.active && o.due && !props.scheduled.includes(o.id)
  if (key === 'stable') return o.active && o.status === 'stable'
  return true
}
const labels = { recorded:'已记录', observing:'待观察', recurring:'需要巩固', improving:'正在改善', stable:'已稳定 · 暂停提醒' }
const editing = ref('')
const draft = ref('')
const newKind = ref('error_pattern')
const newStatement = ref('')

// Use distinct problems, not saves or visits. Dates follow the training calendar in Shanghai.
const trends = computed(() => {
  const rows = new Map<string, { now: Set<string>, before: Set<string>, claims: Set<string> }>()
  const calendarDay = (ms: number) => Math.floor((ms + 8 * 3600000) / 86400000)
  const today = calendarDay(Date.now())
  for (const o of props.observations) {
    if (!o.active || !o.cause) continue
    for (const e of o.evidence) {
      if (e.role !== 'example') continue
      const ago = today - calendarDay(Date.parse(e.createdAt))
      if (!Number.isFinite(ago) || ago < 0 || ago >= 60) continue
      const row = rows.get(o.cause) ?? { now: new Set<string>(), before: new Set<string>(), claims: new Set<string>() }
      row.claims.add(o.id)
      const windowSet = ago < 30 ? row.now : row.before
      windowSet.add(e.problemId)
      rows.set(o.cause, row)
    }
  }
  return [...rows].map(([cause,row]) => ({ cause, count:row.now.size, previous:row.before.size, claims:row.claims }))
    .sort((a,b) => b.count - a.count || b.previous - a.previous)
})
const trendMax = computed(() => Math.max(1, ...trends.value.flatMap(t => [t.count, t.previous])))
function filterCause(cause: string) {
  scope.value = 'all'
  search.value = ''
  selectedCause.value = selectedCause.value === cause ? '' : cause
}
function evidenceTitle(role: string) {
  return role === 'verified' ? '独立验证' : role === 'assisted' ? '暂未验证' : '复盘'
}

const selectedTrend = computed(() => trends.value.find(t => t.cause === selectedCause.value))
const filtered = computed(() => props.observations.filter(item =>
  (!selectedTrend.value || selectedTrend.value.claims.has(item.id)) &&
  [item.statement, item.detail, item.topic, item.cause, ...item.evidence.map(e => e.code)]
    .join(' ').toLowerCase().includes(search.value.trim().toLowerCase()),
))
const grouped = computed(() =>
  kindOrder
    .map((kind) => ({
      kind,
      label: kindLabels[kind] || kind,
      items: filtered.value.filter(item => item.kind === kind && matches(item, scope.value)),
    }))
    .filter((group) => group.items.length),
)

function startEdit(item: Observation) {
  editing.value = item.id
  draft.value = item.statement
}
function commit(item: Observation) {
  const text = draft.value.trim()
  if (!text) return
  emit('correct', item.id, text, item.active)
  editing.value = ''
}
function toggle(item: Observation) {
  emit('correct', item.id, undefined, !item.active)
}
function addObservation() {
  const text = newStatement.value.trim()
  if (!text) return
  emit('add', newKind.value, text)
  newStatement.value = ''
}
function formatDate(value: string) {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value.slice(0, 10)
  return new Intl.DateTimeFormat('zh-CN', { month: 'numeric', day: 'numeric' }).format(date)
}
</script>

<template>
  <section class="panel mem-panel">
    <div class="mem-head">
      <div>
        <h2>教练记忆<span class="count-label">{{ observations.filter((item) => item.active).length }}</span></h2>
        <p v-if="tracks && !observations.some(o => o.active && o.cause)" class="mem-sub">还没有已确认的易错点。在复盘里确认错因后，这里会显示出现次数和对应题目。</p>
        <p v-else class="mem-sub">最近一次失误 3 天后换题验证。独立通过并确认检查项后，间隔 4 天再验证一次。两次都通过，教练就会暂停提醒。</p>
      </div>
      <button class="mem-refresh" :disabled="busy === 'memory'" @click="emit('refresh')">
        刷新
      </button>
    </div>

    <section v-if="trends.length" class="trend-box" aria-label="近 30 天易错点变化">
      <header>
        <strong>易错点变化</strong>
        <span>按题号去重 · 选择错因查看记录</span>
        <span class="keys"><i />近 30 天 <i class="previous" />前 30 天</span>
      </header>
      <div class="trend-list">
        <button v-for="row in trends" :key="row.cause" type="button"
          :aria-label="row.cause + '，近 30 天 ' + row.count + ' 题，前 30 天 ' + row.previous + ' 题'"
          :aria-pressed="row.cause === selectedTrend?.cause" @click="filterCause(row.cause)">
          <span>{{ row.cause }}</span>
          <span class="trend-bars">
            <i :style="{width: 100*row.count/trendMax+'%'}" />
            <i class="previous" :style="{width: 100*row.previous/trendMax+'%'}" />
          </span>
          <span class="mono">{{ row.count }} / {{ row.previous }} 题</span>
        </button>
      </div>
    </section>
    <div class="mem-controls">
      <button v-if="selectedTrend" class="clear-cause" type="button" @click="filterCause(selectedTrend.cause)">
        {{ selectedTrend.cause }} · 清除筛选 ×
      </button>
      <nav class="review-filters" aria-label="记忆筛选">
        <button v-for="tab in filters" :key="tab.key" :class="{ chosen: scope === tab.key }"
          :aria-pressed="scope === tab.key" @click="scope = tab.key">
          {{ tab.text }} {{ filtered.filter(o => matches(o,tab.key)).length }}
        </button>
      </nav>
      <input v-model="search" type="search" aria-label="搜索教练记忆" placeholder="搜索专题、题号、记忆内容" />
    </div>
    <p v-if="!grouped.length && observations.length" class="mem-empty">当前筛选下没有记忆。</p>
    <p v-if="!observations.length" class="mem-empty">
      还没有沉淀观察。记录一次复盘，或在下面手动补充一条，教练下次排计划时会用上。
    </p>

    <div v-for="group in grouped" :key="group.kind" class="mem-group">
      <div class="mem-group-title">{{ group.label }}<span>{{ group.items.length }}</span></div>
      <div class="memory-grid">
      <article v-for="item in group.items" :key="item.id" class="mem-item" :class="{ off: !item.active }">
        <div class="mem-item-main">
          <template v-if="editing === item.id">
            <input v-model="draft" class="mem-input" maxlength="400" @keyup.enter="commit(item)" />
          </template>
          <p v-else class="mem-statement">{{ item.statement }}</p>
          <div class="mem-meta">
            <span class="mem-source">{{ item.sourceType === 'manual' ? '手动补充' : item.sourceType === 'feedback' ? '来自复盘' : item.sourceType === 'review' ? '来自代码审查' : item.sourceType === 'code_folder' ? '来自整目录扫描' : item.sourceType === 'code_workspace' ? '来自代码教练对话' : '来自设置' }}</span>
            <span v-if="item.detail && !item.evidence.length" class="mem-detail">{{ item.detail }}</span>
            <span class="mem-weight">{{ item.active ? labels[item.status] : '已停用' }}</span>
            <span v-if="item.problemCount">{{ item.problemCount }} 道题 · {{ item.practiceCount }} 次练习</span>
          </div>
          <div v-if="item.cause && item.active" class="checkline">
            <span class="steps" :aria-label="'独立验证 ' + item.validations + ' 次'">
              <i v-for="idx in 2" :key="idx" :class="{ filled: item.validations >= idx }" />
            </span>
            <b>换题验证 {{ item.validations }}/2</b>
            <span v-if="item.dueOn">{{ item.due ? '已到期' : '建议 ' + item.dueOn + ' 再练' }}</span>
            <span v-if="item.reminder && item.status !== 'stable'" class="mem-tip">
              下次检查 · {{ tracksById.get(item.id)?.cue || item.reminder }}
            </span>
          </div>
          <details v-if="item.evidence.length" class="evidence-list">
            <summary>查看练习依据 · {{ item.evidence.length }}</summary>
            <button v-for="e in [...item.evidence].reverse()" :key="e.feedbackId" type="button" @click="emit('locate', e.problemId)">
              <strong>{{ e.code }}</strong><time>{{ formatDate(e.createdAt) }}</time><b>{{ evidenceTitle(e.role) }}</b>
              <span>{{ e.detail }} ↗</span>
            </button>
          </details>
          <div v-if="item.dueOn && item.active" class="mem-actions retest">
            <button v-if="scheduled.includes(item.id)" disabled>已排入本周</button>
            <button v-else :disabled="!!busy" @click="emit('retest', item.id)">安排换题复测</button>
          </div>
        </div>
        <div class="mem-actions">
          <template v-if="editing === item.id">
            <button @click="commit(item)">保存</button>
            <button @click="editing = ''">取消</button>
          </template>
          <template v-else>
            <button @click="startEdit(item)">更正</button>
            <button @click="toggle(item)">{{ item.active ? '停用' : '恢复' }}</button>
            <button class="danger" @click="emit('remove', item.id)">删除</button>
          </template>
        </div>
      </article>
      </div>
    </div>

    <form class="mem-add" @submit.prevent="addObservation">
      <select v-model="newKind" aria-label="观察类型">
        <option value="error_pattern">易错点</option>
        <option value="goal">训练目标</option>
        <option value="constraint">约束条件</option>
        <option value="strength">优势</option>
      </select>
      <input v-model="newStatement" maxlength="200" placeholder="例如：遇到 1e9 数据规模要先想 O(n log n)" />
      <button type="submit" :disabled="!newStatement.trim()">补充</button>
    </form>

    <details v-if="events.length" class="mem-events">
      <summary class="mem-group-title">最近训练事件<span>{{ events.length }}</span></summary>
      <ol>
        <li v-for="event in events" :key="event.id">
          <span class="mem-event-date">{{ formatDate(event.createdAt) }}</span>
          <span>{{ event.summary }}</span>
        </li>
      </ol>
    </details>
  </section>
</template>

<style scoped>
.mem-panel {
  padding: 20px 22px;
}
.mem-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.mem-head h2 { font-size: 16.5px; font-weight: 650; display: flex; align-items: center; gap: 8px; color: var(--ink); }
.mem-sub { margin: 4px 0 0; font-size: 13.5px; color: var(--muted); line-height: 1.6; }
.mem-refresh { font-size: 13px; font-weight: 500; color: var(--ink-soft); border: 1px solid var(--border-strong); border-radius: 7px; padding: 6px 12px; background: #ffffff; white-space: nowrap; flex: none; }
.mem-refresh:hover { border-color: #111827; color: #111827; }
.mem-empty { margin: 14px 0 6px; font-size: 13.5px; color: var(--muted); line-height: 1.7; }
.mem-group { margin-top: 16px; }
.mem-group-title { display: flex; align-items: center; gap: 6px; font-size: 12px; font-weight: 650; color: var(--muted); margin-bottom: 6px; }
.mem-group-title span { color: #9ca3af; }
.mem-item { display: flex; gap: 10px; align-items: flex-start; justify-content: space-between; padding: 10px 0; border-top: 1px solid var(--border); }
.mem-item.off .mem-statement { color: #9ca3af; text-decoration: line-through; }
.mem-item-main { min-width: 0; }
.mem-statement { margin: 0; font-size: 14px; line-height: 1.65; color: var(--ink); }
.mem-meta { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 4px; font-size: 12px; color: var(--muted); }
.mem-detail { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 260px; }
.mem-weight { color: #15803d; font-weight: 600; }
.mem-actions { display: flex; gap: 5px; flex-shrink: 0; }
.mem-actions button { font-size: 12px; font-weight: 500; color: var(--ink-soft); background: #f3f4f6; border-radius: 5px; padding: 4px 8px; }
.mem-actions button:hover { background: #e5e7eb; color: var(--ink); }
.mem-actions button.danger { color: #dc2626; background: #fef2f2; }
.mem-input { width: 100%; min-width: 180px; border: 1px solid var(--border-strong); border-radius: 6px; padding: 6px 10px; font-size: 13.5px; }
.mem-add { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 16px; padding-top: 14px; border-top: 1px solid var(--border); }
.mem-add select, .mem-add input { border: 1px solid var(--border-strong); border-radius: 7px; padding: 8px 10px; font-size: 13.5px; background: #ffffff; min-width: 0; }
.mem-add select { max-width: 110px; }
.mem-add input { flex: 1 1 160px; }
.mem-add button { flex-shrink: 0; font-size: 13.5px; font-weight: 600; color: #ffffff; background: #111827; border-radius: 7px; padding: 8px 16px; }
.mem-add button:disabled { background: #e5e7eb; color: #9ca3af; }
.mem-events { margin-top: 18px; }
.mem-events ol { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 7px; }
.mem-events li { display: flex; gap: 10px; font-size: 12.5px; color: var(--ink-soft); line-height: 1.6; }
.mem-event-date { color: var(--muted); flex-shrink: 0; width: 48px; }
@media (max-width: 700px) {
  .mem-item {
    flex-direction: column;
  }
  .mem-actions {
    align-self: flex-end;
  }
  .mem-add {
    flex-wrap: wrap;
  }
  .mem-add input {
    flex-basis: 100%;
  }
}
.mem-controls,.checkline { display:flex; align-items:center; gap:12px; flex-wrap:wrap; }
.mem-controls { justify-content:space-between; margin:16px 0; }
.mem-controls input { max-width:310px; }
.clear-cause {font-size:13px; color:var(--ink); border:1px solid #17ac9260; background:#10b98114; padding:7px 12px; border-radius:10px;}
.checkline,.evidence-list { font-size:12px; color:var(--muted); margin-top:8px; }
.mem-statement { overflow-wrap:anywhere; }
.mem-item { padding:16px 0; gap:12px; }
.mem-actions { flex-wrap:wrap; }
.mem-actions button,.mem-refresh { background:var(--bg); color:var(--ink-soft); min-height:30px; padding:5px 10px; }
.mem-actions .danger { color:#d55757; }
.mem-actions.retest button { background:#136c5c; color:white; margin-top:10px; }
.steps { display:flex; gap:4px; }
.steps i { height:6px; width:22px; border-radius:12px; background:var(--border-strong); }
.steps i.filled { background:#0eb783; }
.evidence-list summary,.mem-events summary { cursor:pointer; }
.evidence-list button { display:block; text-align:left; color:var(--ink-soft); padding:6px 0; }
.evidence-list time { margin:0 8px; }
@media(max-width:680px) { .mem-item {flex-direction:column;} .mem-item-main {width:100%;} .mem-controls input {max-width:none;} .mem-panel {padding:14px;} }
.trend-box { padding:16px; background:linear-gradient(120deg,#26bd910e,#4ca7ea09); border:1px solid #269e8429; border-radius:15px; margin-top:16px; }
.trend-box header,.trend-box .keys {display:flex;align-items:center;flex-wrap:wrap;gap:10px;color:var(--muted);font-size:12px;}
.trend-box header strong {color:var(--ink);font-size:15px;}
.trend-box .keys {margin-left:auto;gap:6px;}
.trend-box i {display:block;height:7px;border-radius:6px;background:#15997f;}
.trend-box .keys i {width:15px;}
.trend-box .previous {background:#96acc7;}
.trend-list {display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,265px),1fr));gap:8px 20px;margin-top:12px;}
.trend-list button {display:grid;grid-template-columns:4em minmax(0,1fr) auto;align-items:center;gap:12px;text-align:left;color:var(--ink-soft);font-size:13px;padding:8px;border:1px solid transparent;border-radius:9px;}
.trend-list button:hover,.trend-list button[aria-pressed=true] {border-color:#21ae9070;background:var(--surface);}
.trend-bars {display:grid;gap:4px;}
.mem-group-title {font-size:14px;color:var(--ink-soft); margin:19px 0 10px;}
.memory-grid {display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:13px;}
.memory-grid .mem-item {display:flex;flex-direction:column;align-items:stretch;justify-content:flex-start;gap:10px;min-width:0;border:1px solid var(--border);border-radius:14px;padding:17px;}
.mem-statement {font-weight:650; font-size:15px;}
.mem-meta {align-items:center;gap:7px;margin-top:8px;}
.mem-weight {background:#1cba9218;color:var(--ink-soft);border-radius:7px;padding:3px 6px;}
.mem-tip {width:100%;font-size:13px;color:var(--ink-soft);}
.mem-detail {max-width:100%;overflow:visible;white-space:normal;overflow-wrap:anywhere;}
.checkline {gap:7px;margin:12px 0;line-height:1.6;}
.steps i.filled {background:#189f82;}
.mem-actions:not(.retest) {align-self:stretch;justify-content:flex-end;margin-top:auto;}
.mem-actions.retest {max-width:100%;}
.mem-actions button.danger {background:#de545415;color:#d54949;}
.mem-actions button {font-size:12px;border-radius:8px;}
.evidence-list summary {padding:5px 0; color:var(--ink-soft);font-size:13px;}
.evidence-list button {width:100%; border-left:2px solid #16a08556; padding:7px 12px; margin-top:4px;overflow-wrap:anywhere;line-height:1.55;}
.evidence-list button span {display:block;color:var(--muted);}
.evidence-list button:hover {background:var(--bg);}
.mem-add input,.mem-add select {background:var(--surface);color:var(--ink);}
.mem-events li {overflow-wrap:anywhere;}
@media(max-width:1020px){.memory-grid {grid-template-columns:minmax(0,1fr);}}
@media(max-width:470px){
  .mem-actions.retest {margin:0;max-width:100%;}
  .mem-actions.retest button {width:100%;}
  .trend-box .keys {margin-left:0;}
  .memory-grid .mem-item {padding:13px;}
}
</style>

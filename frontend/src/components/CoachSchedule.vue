<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ArrowRight, CalendarDays, Check, ChevronRight, LoaderCircle, RefreshCw, Undo2 } from 'lucide-vue-next'
import type { Plan, Problem, Proposal, Task } from '../types'

const props = defineProps<{
  plan?: Plan | null
  proposal?: Proposal | null
  problems: Record<string, Problem>
  instruction: string
  stale: boolean
  busy: string
  canUndo: boolean
  level: number
  topics: string[]
}>()
const emit = defineEmits<{ preview: []; discard: []; accept: [persist: boolean]; undo: []; settings: []; practice: [task: Task] }>()
const persist = ref(false)
const days = ['一', '二', '三', '四', '五', '六', '日']
const shown = computed(() => props.proposal?.plan ?? props.plan)
const pending = (plan?: Plan | null) => plan?.tasks.filter(t => t.status === 'todo') ?? []
const before = computed(() => pending(props.plan))
const after = computed(() => pending(shown.value))
const minutes = (tasks: Task[]) => tasks.reduce((sum,t) => sum + t.minutes, 0)
const removed = computed(() => before.value.filter(t => !after.value.some(n => n.problemId === t.problemId)))
const blocked = computed(() => props.proposal?.applyBlockedReason)
const changed = computed(() => !!props.proposal && (props.stale || props.instruction.trim() !== props.proposal.instruction))
function change(t: Task) {
  const old = before.value.find(p => p.problemId === t.problemId)
  if (!old) return '新增'
  return old.day !== t.day || old.minutes !== t.minutes ? '改期' : '保留'
}
watch(() => props.proposal?.id, () => { persist.value = false })
</script>

<template>
  <aside class="plan-sheet panel" aria-label="训练计划预览">
    <header>
      <span><CalendarDays :size="17" />{{ proposal ? '计划草稿' : '本周计划' }}</span>
      <button v-if="proposal" class="text-button" :disabled="!!busy" @click="emit('discard')">放弃草稿</button>
      <button v-else class="text-button" type="button" @click="emit('settings')">起点 {{ level }} <ChevronRight :size="14" /></button>
    </header>
    <div class="sheet-summary">
      <div class="sheet-label">待做任务</div>
      <div class="sheet-values">
        <template v-if="proposal">
          <span>{{ before.length }} 题 · {{ minutes(before) }} 分钟</span><ArrowRight :size="15" />
        </template>
        <strong>{{ after.length }} 题 · {{ minutes(after) }} 分钟</strong>
      </div>
      <p>{{ shown?.requestedTopics?.join(' · ') || topics.join(' · ') }}</p>
    </div>
    <div v-if="busy === 'adjust'" class="sheet-busy" role="status">
      <LoaderCircle :size="18" class="spinning" />正在核对专题、记忆和每天的可用时间…
    </div>
    <template v-else>
      <p v-if="shown?.timeEcho" class="sheet-echo">{{ shown.timeEcho }}</p>
      <p v-if="shown?.constraintNotice && !blocked" class="sheet-warning">{{ shown.constraintNotice }}</p>
      <p v-if="!shown">写下你这周想练的专题和可用时间，点「预览计划」。也可以直接用当前设置排一周。</p>
      <div v-else class="sheet-explain">
        <p v-if="!blocked">{{ shown.explanation }}</p>
        <p v-if="shown.engine !== 'model' && shown.modelMessage?.includes('本次使用规则方案')" class="sheet-warning">{{ shown.modelMessage }}</p>
        <details v-if="shown.basis?.length || shown.context?.length || shown.modelMessage">
          <summary>{{ shown.engine === 'model' ? 'AI 模型' : '本地规则' }} · 查看排题依据</summary>
          <p>{{ shown.modelMessage }}</p>
          <strong>采用的依据</strong>
          <p v-if="!shown.basis?.length">本次未返回可核验的引用。</p>
          <p v-for="line in shown.basis" :key="line">· {{ line }}</p>
          <strong v-if="shown.context?.length">提供的记忆背景</strong>
          <p v-for="line in shown.context" :key="line">· {{ line }}</p>
        </details>
      </div>
      <div v-if="after.length" class="sheet-tasks">
        <details v-for="t in after" :key="t.id">
          <summary>
            <span>周{{ days[t.day] }}</span>
            <span class="task-title"><b>{{ problems[t.problemId]?.code }} {{ problems[t.problemId]?.title ?? t.problemId }}</b>
              <small><template v-if="t.reviewClaimId">换题复测 · </template>{{ problems[t.problemId]?.rating ? 'CF ' + problems[t.problemId].rating : '未评分' }}
                <template v-if="proposal"> · {{ change(t) }}</template>
              </small>
            </span>
            <span>{{ t.minutes }} 分钟</span>
          </summary>
          <p>{{ t.reason }}</p>
          <button v-if="!proposal" class="text-button" @click="emit('practice', t)">开始陪练 <ArrowRight :size="14" /></button>
        </details>
      </div>
      <details v-if="removed.length" class="sheet-removed">
        <summary>将移出 {{ removed.length }} 道待做题</summary>
        <p v-for="t in removed" :key="t.id">{{ problems[t.problemId]?.code }} {{ problems[t.problemId]?.title }}</p>
      </details>
    </template>
    <footer v-if="proposal || canUndo">
      <p v-if="changed" class="sheet-warning" role="status">要求或记忆已更新，重新预览后才能应用。</p>
      <p v-else-if="blocked" class="sheet-warning" role="alert">{{ blocked }}</p>
      <label v-if="proposal && !changed && !blocked" class="persist-budget">
        <input v-model="persist" type="checkbox" />同时更新每周默认时间
      </label>
      <div class="sheet-actions">
        <button v-if="canUndo && !proposal" type="button" class="button outline" :disabled="!!busy" @click="emit('undo')">
          <Undo2 :size="14" />撤销
        </button>
        <button v-if="proposal" type="button" class="button" :class="!changed && !blocked ? 'outline' : 'primary'"
          :disabled="!!busy" @click="emit('preview')">
          <RefreshCw :size="14" />重新预览
        </button>
        <button v-if="proposal" type="button" class="button primary" :disabled="!!busy || changed || !!blocked" @click="emit('accept', persist)">
          <Check :size="14" />{{ blocked ? '暂无可用题单' : persist ? '应用并存为默认' : '仅应用本周' }}
        </button>
      </div>
    </footer>
  </aside>
</template>

<style scoped>
.plan-sheet { min-width:0; display:flex; flex-direction:column; gap:14px; padding:20px; font-size:13px; line-height:1.65; color:var(--ink-soft); overflow-wrap:anywhere; }
header, header > span, .sheet-actions, .sheet-values, .sheet-busy, .persist-budget { display:flex; gap:8px; align-items:center; flex-wrap:wrap; }
header { justify-content:space-between; color:var(--ink); font-size:17px; font-weight:750; }
.sheet-summary { padding:14px 16px; background:linear-gradient(115deg,#112641,#104645); border-radius:15px; color:#e5f7fa; }
.sheet-summary p,.sheet-values span,.sheet-label { color:#bdd4dc; font-size:12px; }
.sheet-label { letter-spacing:1px; }
.sheet-values strong { font-size:18px; }
.sheet-echo { font-weight:600; color:var(--ink); }
.sheet-warning { border-left:3px solid #efad45; padding:7px 10px; background:#f59e0b15; }
.sheet-explain { display:grid; gap:6px; }
.sheet-explain details { font-size:12px; color:var(--muted); }
summary { cursor:pointer; color:var(--ink-soft); font-size:13px; font-weight:600; }
.sheet-tasks { display:grid; gap:0; }
.sheet-tasks details { border-top:1px solid var(--border); padding:9px 0; }
.sheet-tasks summary { display:grid; align-items:center; grid-template-columns:auto minmax(0,1fr) auto; gap:12px; }
.sheet-tasks summary > span:first-child { border-radius:8px; padding:5px 8px; background:var(--bg); }
.task-title { display:grid; min-width:0; color:var(--ink); }
.task-title b { white-space:nowrap; overflow:hidden; text-overflow:ellipsis; }
.task-title small { font-size:11px; font-weight:500; color:var(--muted); }
.sheet-tasks p, .sheet-explain details p { margin:6px 0; }
footer { display:grid; margin-top:auto; gap:9px; padding-top:10px; border-top:1px solid var(--border); }
.persist-budget { margin:0; font-size:13px; color:var(--ink-soft); font-weight:500; }
.persist-budget input { width:16px; height:16px; flex-shrink:0; }
.sheet-actions button { flex:1; white-space:nowrap; }
.sheet-tasks details[open] .task-title b {white-space:normal;}
.sheet-tasks summary:hover .task-title b { text-decoration:underline; text-underline-offset:3px; }
@media(max-width:560px) { .plan-sheet { padding:15px; } .sheet-actions button {font-size:12px;padding:9px 10px;} }
</style>

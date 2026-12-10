<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ArrowUpRight,
  CheckCircle2,
  Clock3,
  Flag,
  Lightbulb,
  Play,
  Plus,
  Sparkles,
  Terminal,
  Trophy,
  XCircle,
} from 'lucide-vue-next'
import { api } from '../api'
import { useCoachStore } from '../stores/coach'
import type { ContestDto, ContestsPayload } from '../types'

const store = useCoachStore()
const router = useRouter()

const data = ref<ContestsPayload | null>(null)
const loading = ref(false)
const actionBusy = ref('')
const selectedHistory = ref<ContestDto | null>(null)
const nowSec = ref(Math.floor(Date.now() / 1000))
let timer: ReturnType<typeof setInterval> | undefined

const remainingSec = computed(() => {
  if (!data.value?.active) return 0
  return Math.max(0, data.value.active.endsAt - nowSec.value)
})

function formatClock(totalSeconds: number) {
  const h = Math.floor(totalSeconds / 3600)
  const m = Math.floor((totalSeconds % 3600) / 60)
  const s = totalSeconds % 60
  return [h, m, s].map((v) => String(v).padStart(2, '0')).join(':')
}

async function loadContests() {
  loading.value = true
  try {
    data.value = await api<ContestsPayload>('/contests')
    if (!selectedHistory.value && data.value.history.length) {
      selectedHistory.value = data.value.history[0]
    }
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '虚拟赛场加载失败', true)
  } finally {
    loading.value = false
  }
}

async function startPreset(mode: string, durationMinutes: number, count: number) {
  if (actionBusy.value) return
  actionBusy.value = mode
  try {
    await api<ContestDto>('/contests', 'POST', { mode, durationMinutes, count })
    await loadContests()
    store.notify('虚拟赛已开始，计时启动！')
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '无法开启虚拟赛', true)
  } finally {
    actionBusy.value = ''
  }
}

async function markProblem(problemId: string, action: 'wrong' | 'solved') {
  const active = data.value?.active
  if (!active || actionBusy.value) return
  actionBusy.value = `${problemId}-${action}`
  try {
    const updated = await api<ContestDto>(`/contests/${active.id}/mark`, 'POST', {
      problemId,
      action,
    })
    if (data.value) data.value.active = updated
    store.notify(action === 'solved' ? '已记录 AC！' : '已记录一次罚时提交 (+20m)')
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '操作失败', true)
  } finally {
    actionBusy.value = ''
  }
}

async function finishContest() {
  const active = data.value?.active
  if (!active || actionBusy.value) return
  if (!window.confirm('结束本次虚拟赛并生成赛后复盘？')) return
  actionBusy.value = 'finish'
  try {
    const finished = await api<ContestDto>(`/contests/${active.id}/finish`, 'POST')
    selectedHistory.value = finished
    await loadContests()
    store.notify('虚拟赛已结算，赛后复盘报告已生成')
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '结算失败', true)
  } finally {
    actionBusy.value = ''
  }
}

function adoptFollowUp(topics: string[]) {
  if (!topics.length || !store.workspace) return
  const merged = [...new Set([...store.workspace.profile.topics, ...topics])]
  void store.setTopics(merged)
}

onMounted(() => {
  void loadContests()
  timer = setInterval(() => {
    nowSec.value = Math.floor(Date.now() / 1000)
  }, 1000)
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
})
</script>

<template>
  <div class="page-heading">
    <div>
      <h1>虚拟赛场与赛后复盘。</h1>
      <p>按梯度自动组卷并按 ICPC 罚时计时，完赛后生成用时分配、卡点分析与估算表现分。</p>
    </div>
  </div>

  <div v-if="loading && !data" class="empty-state">正在加载虚拟赛场…</div>

  <template v-else-if="data">
    <section v-if="data.active" class="panel active-contest">
      <div class="contest-top">
        <div>
          <span class="quiet-badge">进行中 · {{ data.active.category }}</span>
          <h2>{{ data.active.title }}</h2>
        </div>
        <div class="clock-box">
          <Clock3 :size="18" />
          <strong class="mono">{{ formatClock(remainingSec) }}</strong>
          <button
            class="button primary"
            :disabled="actionBusy === 'finish'"
            @click="finishContest"
          >
            <Flag :size="15" />{{ actionBusy === 'finish' ? '正在结算…' : '交卷并复盘' }}
          </button>
        </div>
      </div>

      <div class="scoreboard">
        <article
          v-for="(item, idx) in data.active.problems"
          :key="item.problem.id"
          class="score-row"
          :class="{ solved: item.solved }"
        >
          <span class="prob-letter mono">{{ String.fromCharCode(65 + idx) }}</span>
          <div class="prob-info">
            <a :href="item.problem.url" target="_blank" rel="noopener noreferrer" class="task-title">
              {{ item.problem.title }}<ArrowUpRight :size="14" />
            </a>
            <div class="task-meta">
              <span class="mono">{{ item.problem.code }}</span>
              <span v-if="item.problem.rating" class="mono">CF {{ item.problem.rating }}</span>
              <span>{{ item.problem.tags.slice(0, 2).join(' / ') }}</span>
            </div>
          </div>
          <div class="prob-score mono">
            <span v-if="item.solved" class="verdict-pill AC">
              AC · {{ Math.floor((item.solvedAtSeconds ?? 0) / 60) }}m (+{{ item.wrongAttempts }})
            </span>
            <span v-else-if="item.wrongAttempts > 0" class="verdict-pill WA">
              -{{ item.wrongAttempts }} 次罚时
            </span>
            <span v-else class="muted">未提交</span>
          </div>
          <div class="prob-actions">
            <button
              class="mini-btn"
              @click="router.push({ path: '/judge', query: { problemId: item.problem.id } })"
            >
              <Terminal :size="13" />本地跑
            </button>
            <button
              class="mini-btn"
              @click="store.openHints(item.problem.id, item.problem.title)"
            >
              <Lightbulb :size="13" />提示
            </button>
            <button
              v-if="!item.solved"
              class="mini-btn warn"
              :disabled="!!actionBusy"
              @click="markProblem(item.problem.id, 'wrong')"
            >
              <XCircle :size="13" />记 WA
            </button>
            <button
              v-if="!item.solved"
              class="mini-btn ok"
              :disabled="!!actionBusy"
              @click="markProblem(item.problem.id, 'solved')"
            >
              <CheckCircle2 :size="13" />标记 AC
            </button>
          </div>
        </article>
      </div>
    </section>

    <section v-else class="preset-grid">
      <article v-for="preset in data.presets" :key="preset.mode" class="panel preset-card">
        <Trophy :size="20" class="preset-icon" />
        <h3>{{ preset.title }}</h3>
        <p class="panel-note">
          自动按你当前的训练等级（{{ store.trainingLevel }}）避开已通过题，生成梯度试卷。
        </p>
        <div class="preset-foot">
          <span class="mono">{{ preset.durationMinutes }} 分钟 · {{ preset.count }} 题</span>
          <button
            class="button primary"
            :disabled="!!actionBusy"
            @click="startPreset(preset.mode, preset.durationMinutes, preset.count)"
          >
            <Play :size="14" />{{ actionBusy === preset.mode ? '组卷中…' : '开始虚拟赛' }}
          </button>
        </div>
      </article>
    </section>

    <div class="history-grid">
      <section class="panel">
        <div class="panel-heading">
          <h2>历史虚拟赛（{{ data.history.length }}）</h2>
        </div>
        <div v-if="data.history.length" class="hist-list">
          <button
            v-for="item in data.history"
            :key="item.id"
            class="hist-item"
            :class="{ active: selectedHistory?.id === item.id }"
            @click="selectedHistory = item"
          >
            <div>
              <strong>{{ item.title }}</strong>
              <small>{{ item.category }} · {{ item.durationMinutes }} 分钟</small>
            </div>
            <div class="mono hist-score">
              <strong>{{ item.solvedCount }}/{{ item.problems.length }} 题</strong>
              <small v-if="item.estimatedPerformance">Perf {{ item.estimatedPerformance }}</small>
            </div>
          </button>
        </div>
        <div v-else class="empty-state">完成第一场虚拟赛后，赛后复盘将自动归档到这里。</div>
      </section>

      <section v-if="selectedHistory" class="panel debrief-panel">
        <div class="panel-heading">
          <div>
            <span class="quiet-badge">赛后复盘</span>
            <h2>{{ selectedHistory.title }}</h2>
          </div>
          <div class="debrief-kpis mono">
            <span>通过 {{ selectedHistory.solvedCount }}/{{ selectedHistory.problems.length }}</span>
            <span>罚时 {{ selectedHistory.totalPenaltyMinutes }}m</span>
            <strong v-if="selectedHistory.estimatedPerformance">
              Perf {{ selectedHistory.estimatedPerformance }}
            </strong>
          </div>
        </div>

        <div v-if="selectedHistory.timeAllocation?.length" class="alloc-list">
          <div v-for="t in selectedHistory.timeAllocation" :key="t.problemId" class="alloc-row">
            <span class="alloc-name">{{ t.title }}</span>
            <div class="alloc-bar">
              <i
                :class="{ solved: t.solved }"
                :style="{ width: `${Math.min(100, (t.minutes / Math.max(1, selectedHistory.durationMinutes)) * 100)}%` }"
              />
            </div>
            <span class="mono small-text">{{ t.minutes }}m {{ t.solved ? 'AC' : '未过' }}</span>
          </div>
        </div>

        <div v-if="selectedHistory.bottlenecks?.length" class="bottleneck-box">
          <strong>本场卡点</strong>
          <ul>
            <li v-for="b in selectedHistory.bottlenecks" :key="b">{{ b }}</li>
          </ul>
        </div>

        <div v-if="selectedHistory.debrief" class="debrief-text">
          <Sparkles :size="15" />
          <p>{{ selectedHistory.debrief }}</p>
        </div>

        <div v-if="selectedHistory.followUpTopics?.length" class="followup-row">
          <span>建议下周补强：{{ selectedHistory.followUpTopics.join('、') }}</span>
          <button class="button outline" @click="adoptFollowUp(selectedHistory.followUpTopics)">
            <Plus :size="14" />加入训练专题
          </button>
        </div>
      </section>
    </div>
  </template>
</template>

<style scoped>
.active-contest {
  border-color: #9fb7f5;
  margin-bottom: 18px;
}
.contest-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}
.clock-box {
  display: flex;
  align-items: center;
  gap: 12px;
}
.clock-box strong {
  font-size: 24px;
  color: var(--cobalt);
}
.scoreboard {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.score-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 14px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
}
.score-row.solved {
  border-color: #b7e4cc;
  background: #f3fbf7;
}
.prob-letter {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  background: #e6ecf7;
  display: grid;
  place-items: center;
  font-weight: 700;
}
.prob-info {
  flex: 1;
  min-width: 200px;
}
.prob-actions {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.mini-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 10px;
  border-radius: 7px;
  border: 1px solid var(--line-strong);
  background: #fff;
  font-size: 12px;
}
.mini-btn.ok {
  border-color: #6bc497;
  color: #0d8a52;
}
.mini-btn.warn {
  border-color: #e48f85;
  color: #c93b2b;
}
.preset-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 18px;
}
.preset-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.preset-icon {
  color: var(--cobalt);
}
.preset-foot {
  margin-top: auto;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.history-grid {
  display: grid;
  grid-template-columns: 320px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.hist-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.hist-item {
  width: 100%;
  text-align: left;
  padding: 11px 13px;
  border-radius: 9px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
  display: flex;
  justify-content: space-between;
  gap: 10px;
}
.hist-item.active {
  border-color: var(--cobalt);
  background: var(--cobalt-soft);
}
.hist-item small {
  display: block;
  color: var(--ink-muted);
  margin-top: 2px;
}
.hist-score {
  text-align: right;
}
.debrief-kpis {
  display: flex;
  gap: 12px;
  align-items: center;
  font-size: 13px;
}
.debrief-kpis strong {
  color: var(--cobalt);
}
.alloc-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 12px 0;
}
.alloc-row {
  display: grid;
  grid-template-columns: 160px 1fr 78px;
  gap: 10px;
  align-items: center;
  font-size: 13px;
}
.alloc-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.alloc-bar {
  height: 9px;
  border-radius: 999px;
  background: #e9eef7;
  overflow: hidden;
}
.alloc-bar i {
  display: block;
  height: 100%;
  background: #c93b2b;
}
.alloc-bar i.solved {
  background: #0d8a52;
}
.bottleneck-box {
  padding: 11px 14px;
  border-radius: 9px;
  background: #fff7eb;
  border: 1px solid #f4d8a8;
  margin-bottom: 12px;
  font-size: 13px;
}
.bottleneck-box ul {
  margin: 6px 0 0;
  padding-left: 18px;
}
.debrief-text {
  display: flex;
  gap: 10px;
  padding: 13px 15px;
  border-radius: 10px;
  background: var(--cobalt-soft);
  line-height: 1.7;
  white-space: pre-wrap;
}
.followup-row {
  margin-top: 14px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
@media (max-width: 980px) {
  .preset-grid,
  .history-grid {
    grid-template-columns: 1fr;
  }
}
</style>

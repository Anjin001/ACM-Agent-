<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ArrowUpRight, CheckCircle2, ChevronDown, ChevronRight, Clock3, Play, RefreshCw } from 'lucide-vue-next'
import { api } from '../api'
import type { Problem, SyncJob } from '../types'
import { cfRank } from '../utils/cf'

const props = defineProps<{
  problems: Record<string, Problem>
  syncJob: SyncJob
  ready?: boolean
  demo: boolean
  refreshWorkspace: () => Promise<void>
}>()
const emit = defineEmits<{ sync: [] }>()
type Result = { problemId: string; status: string; submissions: number; firstAcceptedSeconds: number | null }
type Assessment = {
  id: string
  handle: string
  startedAt: number
  deadline: number
  endedAt: number | null
  cancelled: boolean
  reflection: string
  problemIds: string[]
  results: Result[]
}
type State = { current: Assessment | null; history: Assessment[]; serverTime: number }

const state = ref<State | null>(null)
const busy = ref(false)
const error = ref('')
const reflection = ref('')
const reflectionSaved = ref(false)
const openHistory = ref('')
const time = ref(Date.now())
let serverOffset = 0
let timer: ReturnType<typeof setInterval>
const current = computed(() => state.value?.current)
const canStart = computed(() => !current.value || current.value.cancelled || !!current.value.results.length)
const seconds = computed(() =>
  current.value && !current.value.endedAt
    ? Math.max(0, current.value.deadline - Math.floor(time.value / 1000 + serverOffset))
    : 0,
)
const labels: Record<string, string> = {
  accepted: '已通过',
  unsubmitted: '未提交',
  attempted: '尝试未通过',
}

function duration(value: number) {
  return Math.floor(value / 60) + ':' + String(value % 60).padStart(2, '0')
}
async function update(path = '/assessment', method = 'GET', body?: unknown) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const result = await api<State>(path, method, body)
    serverOffset = result.serverTime - Date.now() / 1000
    // 短测写入会改变工作区版本，新抽到的题目也只在最新工作区中。
    if (method !== 'GET' || result.current?.problemIds.some(id => !props.problems[id])) {
      await props.refreshWorkspace()
    }
    state.value = result
    reflection.value = state.value.current?.reflection ?? ''
    reflectionSaved.value = path.endsWith('/reflection')
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '短测请求失败'
  } finally {
    busy.value = false
  }
}
onMounted(() => {
  void update()
  timer = setInterval(() => {
    time.value = Date.now()
  }, 1000)
})
onUnmounted(() => clearInterval(timer))
</script>

<template>
  <div class="timed-stack">
    <section class="panel assessment">
      <div class="assessment-title">
        <div>
          <h2>60 分钟模拟短测</h2>
          <p>随机抽取 3 道符合当前梯度的 Codeforces 未做题，赛后按提交时间自动对账结算。</p>
        </div>
        <div v-if="current && seconds > 0" class="countdown-box mono">
          <Clock3 :size="16" />{{ duration(seconds) }}
        </div>
      </div>

      <p v-if="error" class="notice error" role="alert">{{ error }}</p>
      <p v-if="demo" class="notice">演示空间可查看短测历史，请登录个人账号后开始短测。</p>
      <p v-else-if="!ready" class="notice">
        需要先绑定并同步 Codeforces 账号，才能按真实提交时间对账结算。
      </p>

      <div v-if="current" class="timed-problems">
        <a
          v-for="(id, idx) in current.problemIds"
          :key="id"
          class="timed-problem-card"
          :href="problems[id]?.url"
          target="_blank"
          rel="noopener noreferrer"
        >
          <span class="timed-idx mono">{{ String.fromCharCode(65 + idx) }}</span>
          <div class="timed-info">
            <strong>{{ problems[id]?.title || id }}</strong>
            <span class="mono muted small-text">{{ problems[id]?.code || id }}</span>
          </div>
          <span
            v-if="problems[id]?.rating"
            class="rating-pill mono"
            :style="{
              color: cfRank(problems[id]?.rating).color,
              background: cfRank(problems[id]?.rating).bg,
              borderColor: cfRank(problems[id]?.rating).border,
            }"
          >
            {{ problems[id]?.rating }}
          </span>
          <ArrowUpRight :size="14" class="muted" />
        </a>
      </div>

      <div v-if="current?.results.length" class="assessment-results">
        <div v-for="result in current.results" :key="result.problemId" class="result-pill-row">
          <strong class="mono">{{ problems[result.problemId]?.code ?? result.problemId }}</strong>
          <span class="status-label" :class="result.status === 'accepted' ? 'independent' : result.status === 'attempted' ? 'editorial' : 'todo'">
            {{ labels[result.status] }}
          </span>
          <span class="mono muted small-text">{{ result.submissions }} 次提交</span>
          <span v-if="result.firstAcceptedSeconds !== null" class="mono small-text">
            首次 AC {{ duration(result.firstAcceptedSeconds) }}
          </span>
        </div>
      </div>

      <form
        v-if="current?.results.length"
        class="assessment-reflection"
        @submit.prevent="update('/assessment/' + current.id + '/reflection', 'PUT', { note: reflection })"
      >
        <label>
          本场复盘笔记
          <textarea
            v-model="reflection"
            maxlength="600"
            rows="2"
            placeholder="记录卡在思路、实现还是调试？会直接供下周计划参考。"
            @input="reflectionSaved = false"
          />
        </label>
        <div class="assessment-actions">
          <button type="submit" class="button outline" :disabled="busy">保存本场复盘</button>
          <span v-if="reflectionSaved" class="saved-tag" role="status"><CheckCircle2 :size="14" />已保存</span>
        </div>
      </form>

      <div class="assessment-actions">
        <template v-if="state && canStart && !demo">
          <button class="button primary" :disabled="busy || syncJob.status === 'running' || !ready" @click="update('/assessment', 'POST')">
            <Play :size="14" />开始新一轮短测
          </button>
          <button class="button outline" :disabled="busy || syncJob.status === 'running'" @click="emit('sync')">
            <RefreshCw :size="14" :class="{ spinning: syncJob.status === 'running' }" />
            {{ syncJob.status === 'running' ? '正在同步' : '同步 CF 提交' }}
          </button>
          <span v-if="current?.cancelled" class="muted small-text">上一场已放弃</span>
        </template>
        <template v-else-if="current && seconds > 0 && !demo">
          <button class="button outline" :disabled="busy" @click="update('/assessment/' + current.id + '/end', 'POST')">
            提前交卷
          </button>
          <button class="button outline" :disabled="busy" @click="update('/assessment/' + current.id + '/cancel', 'POST')">
            放弃本场
          </button>
        </template>
        <template v-else-if="current && !demo">
          <button class="button outline" :disabled="busy || syncJob.status === 'running'" @click="emit('sync')">
            <RefreshCw :size="14" :class="{ spinning: syncJob.status === 'running' }" />同步 {{ current.handle }} 提交
          </button>
          <button class="button primary" :disabled="busy || syncJob.status === 'running'" @click="update('/assessment/' + current.id + '/settle', 'POST')">
            结算短测成绩
          </button>
          <button class="button outline" :disabled="busy" @click="update('/assessment/' + current.id + '/cancel', 'POST')">
            放弃本场
          </button>
        </template>
      </div>
    </section>

    <section v-if="state?.history.length" class="panel history-panel">
      <h3>历次短测记录</h3>
      <div class="history-cards">
        <div v-for="test in state.history" :key="test.id" class="hist-card">
          <button type="button" class="hist-head" @click="openHistory = openHistory === test.id ? '' : test.id">
            <span>
              <strong class="mono">{{ new Date(test.startedAt * 1000).toLocaleDateString('zh-CN') }}</strong>
              <span class="status-label" :class="test.cancelled ? 'todo' : test.results.filter(r => r.status === 'accepted').length >= 2 ? 'independent' : 'editorial'">
                {{ test.cancelled ? '已放弃' : `${test.results.filter(r => r.status === 'accepted').length} / 3 通过` }}
              </span>
            </span>
            <ChevronDown v-if="openHistory === test.id" :size="15" />
            <ChevronRight v-else :size="15" />
          </button>
          <div v-if="openHistory === test.id" class="hist-body">
            <div v-for="res in test.results" :key="res.problemId" class="result-pill-row">
              <strong class="mono">{{ problems[res.problemId]?.code ?? res.problemId }}</strong>
              <span class="muted small-text">{{ labels[res.status] }}</span>
              <span v-if="res.firstAcceptedSeconds !== null" class="mono small-text">AC {{ duration(res.firstAcceptedSeconds) }}</span>
            </div>
            <p v-if="test.reflection" class="hist-note">复盘：{{ test.reflection }}</p>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.timed-stack { display: grid; gap: 16px; }
.assessment, .history-panel { padding: 22px; display: grid; gap: 14px; }
.assessment-title { display: flex; justify-content: space-between; align-items: flex-start; gap: 14px; flex-wrap: wrap; }
.assessment-title h2, .history-panel h3 { font-size: 16px; font-weight: 600; color: var(--ink); }
.assessment-title p { color: var(--muted); font-size: 12.5px; margin-top: 4px; }
.countdown-box {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 8px 14px;
  border-radius: 9px;
  background: #0f131a;
  color: #fff;
  font-size: 18px;
  font-weight: 700;
}
.timed-problems { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; }
.timed-problem-card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 14px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: #fbfcfe;
}
.timed-problem-card:hover { border-color: var(--accent); background: #fff; }
.timed-idx {
  width: 24px;
  height: 24px;
  border-radius: 5px;
  background: #111111;
  color: #ffffff;
  font-weight: 700;
  font-size: 11.5px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
}
.timed-info { min-width: 0; flex: 1; display: grid; gap: 2px; }
.timed-info strong { font-size: 13px; color: var(--ink); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.assessment-results { display: grid; gap: 8px; }
.result-pill-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; font-size: 12.5px; }
.assessment-reflection { display: grid; gap: 10px; }
.assessment-reflection label { display: grid; gap: 6px; font-size: 12px; font-weight: 500; color: var(--ink-soft); }
.assessment-actions { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; }
.saved-tag { display: inline-flex; align-items: center; gap: 4px; font-size: 12px; color: #047857; }
.history-cards { display: grid; gap: 8px; }
.hist-card { border: 1px solid var(--border); border-radius: 9px; overflow: hidden; }
.hist-head {
  width: 100%;
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 11px 14px;
  background: #fff;
}
.hist-head > span { display: inline-flex; align-items: center; gap: 10px; }
.hist-body { padding: 10px 14px; background: #f8fafc; border-top: 1px solid var(--border); display: grid; gap: 6px; }
.hist-note { font-size: 12px; color: var(--ink-soft); margin-top: 4px; }
@media (max-width: 820px) { .timed-problems { grid-template-columns: 1fr; } }
</style>

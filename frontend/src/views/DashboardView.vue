<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ArrowRight,
  ArrowUpRight,
  BookOpen,
  CalendarDays,
  CheckCircle2,
  ChevronRight,
  Clock3,
  Flame,
  Lightbulb,
  Link2,
  Plus,
  RefreshCw,
  Sparkles,
  Target,
  Terminal,
} from 'lucide-vue-next'
import TaskList from '../components/TaskList.vue'
import { api } from '../api'
import { useCoachStore, WEEKDAYS } from '../stores/coach'
import type { ReviewDue, Task } from '../types'

const store = useCoachStore()
const router = useRouter()
const selectedDay = ref(-1)
const checkingIn = ref('')

const visibleTasks = computed(() =>
  selectedDay.value < 0
    ? store.tasks
    : store.tasks.filter((task) => task.day === selectedDay.value),
)

const heroTitle = computed(() =>
  store.workspace?.profile.topics.length
    ? `这一周，专注${store.workspace.profile.topics.slice(0, 2).join('与')}。`
    : '为下一次进步，留出时间。',
)

function openHint(task: Task) {
  store.openHints(task.problemId, store.problemMap[task.problemId]?.title, task.id)
}

function goJudge(task: Task) {
  void router.push({ path: '/judge', query: { problemId: task.problemId, taskId: task.id } })
}

async function quickCheckin(problemId: string, outcome: 'remembered' | 'fuzzy' | 'forgot') {
  if (checkingIn.value) return
  checkingIn.value = problemId
  try {
    store.dueReviews = await api<ReviewDue>(`/reviews/${encodeURIComponent(problemId)}/checkin`, 'POST', {
      outcome,
      minutes: 10,
    })
    store.notify(
      outcome === 'remembered'
        ? '已打卡复习，遗忘间隔已延长'
        : outcome === 'fuzzy'
          ? '已安排缩短间隔后再次巩固'
          : '已重置为 1 天后优先复习',
    )
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '复习打卡失败', true)
  } finally {
    checkingIn.value = ''
  }
}
</script>

<template>
  <template v-if="store.state && store.workspace">
    <div class="page-heading">
      <div>
        <div class="greeting">{{ store.workspace.profile.name }}，欢迎回来 <span class="wave">✦</span></div>
        <h1>让训练，有迹可循。</h1>
        <p>计划、本地判题对拍、分级提示与间隔复习形成完整成长闭环。</p>
      </div>
      <div class="heading-actions">
        <RouterLink to="/judge" class="button outline">
          <Terminal :size="15" />本地判题对拍
        </RouterLink>
        <button
          class="button outline"
          :disabled="store.syncJob.status === 'running' || !!store.busy"
          @click="store.syncCf('incremental', () => router.push('/cf'))"
        >
          <RefreshCw :size="16" :class="{ spinning: store.syncJob.status === 'running' }" />
          {{ store.syncJob.status === 'running' ? '正在同步' : '同步做题记录' }}
        </button>
      </div>
    </div>

    <div
      v-if="store.syncJob.status === 'running' || store.syncJob.status === 'error'"
      class="notice"
      :class="{ error: store.syncJob.status === 'error' }"
      role="status"
    >
      <RefreshCw :size="16" :class="{ spinning: store.syncJob.status === 'running' }" />
      {{ store.syncJob.message }}
    </div>

    <div v-if="store.plan && !store.currentPlanWeek" class="notice">
      当前展示的是 {{ store.weekLabel }} 的计划。
      <button class="text-button" :disabled="!!store.busy" @click="store.generate()">生成本周安排</button>
    </div>

    <section class="overview-grid">
      <div class="week-hero">
        <div class="hero-copy">
          <span class="section-kicker"><span class="blue-dot" />本周训练方向</span>
          <h2>{{ heroTitle }}</h2>
          <p>{{ store.workspace.profile.goal }}</p>
          <RouterLink to="/plan" class="hero-link">查看完整计划<ArrowRight :size="16" /></RouterLink>
        </div>
        <div class="progress-orbit" :style="{ '--progress': `${store.progress * 3.6}deg` }">
          <div class="orbit-inner">
            <span>
              <strong>{{ store.completed.length }}</strong>
              <em>/ {{ store.tasks.length }}</em>
            </span>
            <small>计划已完成</small>
          </div>
        </div>
        <div class="hero-footer">
          <span><CalendarDays :size="14" />{{ store.weekLabel }}</span>
          <span>
            {{ store.budget }} 分钟可用 <span class="hero-separator">/</span> 已安排
            {{ store.scheduledMinutes }} 分钟
          </span>
        </div>
      </div>

      <div class="coach-card">
        <span class="coach-label">
          <Sparkles :size="17" />{{ store.state.aiConfigured ? 'AI 训练教练' : '规则训练教练' }}
        </span>
        <h2>
          {{
            store.recentFeedback.some((item) => item.outcome !== 'independent')
              ? 'AC 之后，再多问一步。'
              : '下一步，从反馈里找到。'
          }}
        </h2>
        <p>
          {{
            store.recentFeedback.some((item) => item.outcome !== 'independent')
              ? '参考题解完成也是有价值的进展。用苏格拉底提示独立再练一道同类题，把思路留下来。'
              : '记录一次卡点、一次对拍反例或独立完成，系统会据此动态调整你的最近发展区难度带。'
          }}
        </p>
        <div class="coach-card-btns">
          <button @click="store.plan ? (store.modal = 'adjust') : store.generate()">
            {{ store.plan ? '根据反馈调整计划' : '生成第一份计划' }}<ArrowUpRight :size="17" />
          </button>
        </div>
        <span class="coach-card-decoration" aria-hidden="true">↗</span>
      </div>
    </section>

    <section class="metric-strip" aria-label="训练统计">
      <div>
        <span class="metric-icon blue"><CheckCircle2 :size="20" /></span>
        <span>
          <small>当前计划完成</small>
          <strong>{{ store.completed.length }}<em> / {{ store.tasks.length }} 题</em></strong>
        </span>
        <span class="metric-foot">{{ store.progress }}%</span>
      </div>
      <div>
        <span class="metric-icon purple"><Clock3 :size="20" /></span>
        <span>
          <small>已记录训练</small>
          <strong>{{ store.trainedMinutes }}<em> 分钟</em></strong>
        </span>
      </div>
      <div>
        <span class="metric-icon orange"><Target :size="20" /></span>
        <span>
          <small>当前训练起点</small>
          <strong>{{ store.trainingLevel }}<em> CF 难度参考</em></strong>
        </span>
      </div>
      <div>
        <span class="metric-icon teal"><Link2 :size="20" /></span>
        <span>
          <small>CF 已同步通过</small>
          <strong>
            {{
              store.workspace.sync.handle.toLowerCase() === store.workspace.profile.handle.toLowerCase()
                ? store.workspace.sync.solvedCount
                : 0
            }}<em> 题</em>
          </strong>
        </span>
        <span v-if="!store.workspace.sync.syncedAt" class="metric-foot muted">待连接</span>
      </div>
    </section>

    <div class="content-columns">
      <div class="content-primary">
        <section class="panel week-panel">
          <div class="panel-heading">
            <h2>一周训练节奏</h2>
            <RouterLink to="/plan" class="text-button">管理计划<ChevronRight :size="15" /></RouterLink>
          </div>
          <div class="week-days">
            <button
              v-for="(day, index) in WEEKDAYS"
              :key="day"
              class="day-cell"
              :class="{
                today: index === store.todayIndex && store.currentPlanWeek,
                selected: selectedDay === index,
              }"
              @click="selectedDay = selectedDay === index ? -1 : index"
            >
              <span>{{ index === store.todayIndex && store.currentPlanWeek ? '今天' : day }}</span>
              <strong>{{ store.dayDate(index).getDate() }}</strong>
              <div class="day-marks">
                <i
                  v-for="task in store.tasks.filter((item) => item.day === index)"
                  :key="task.id"
                  :class="{ done: ['independent', 'editorial', 'synced'].includes(task.status) }"
                />
                <i v-if="!store.tasks.some((item) => item.day === index)" class="rest" />
              </div>
            </button>
          </div>
          <div class="schedule-legend">
            <span><i />待训练</span>
            <span><i class="done" />已完成</span>
            <span class="legend-end">点击日期查看当天任务</span>
          </div>
        </section>

        <section class="panel tasks-panel">
          <div class="panel-heading">
            <h2>
              {{ selectedDay >= 0 ? `${WEEKDAYS[selectedDay]}的训练` : '本周训练清单' }}
              <span class="count-label">{{ visibleTasks.length }}</span>
            </h2>
            <button class="text-button" :disabled="!!store.busy" @click="store.generate()">
              <Plus :size="15" />生成计划
            </button>
          </div>
          <TaskList
            :tasks="visibleTasks"
            :problems="store.problemMap"
            :show-day="selectedDay < 0"
            @feedback="store.openFeedback"
            @hint="openHint"
            @judge="goJudge"
          />
        </section>
      </div>

      <aside class="content-secondary">
        <section class="panel due-card">
          <div class="panel-heading">
            <h2>
              <Flame :size="16" class="due-icon" />今日待复习
              <span class="count-label">{{ store.dueReviews?.dueCount ?? 0 }}</span>
            </h2>
            <RouterLink to="/review" class="text-button">错题本<ChevronRight :size="14" /></RouterLink>
          </div>
          <div v-if="store.dueReviews?.dueItems?.length" class="due-list">
            <div v-for="item in store.dueReviews.dueItems.slice(0, 3)" :key="item.problem.id" class="due-row">
              <div class="due-head">
                <strong class="mono">{{ item.problem.code }}</strong>
                <span>{{ item.problem.title }}</span>
                <small v-if="item.overdueDays > 0" class="overdue-tag">逾期 {{ item.overdueDays }} 天</small>
              </div>
              <div class="due-meta">
                <span>第 {{ item.stage }} 轮 · 间隔 {{ item.intervalDays }} 天</span>
                <span v-if="item.causes.length">{{ item.causes.slice(0, 2).join('、') }}</span>
              </div>
              <div class="due-btns">
                <button
                  class="mini-check ok"
                  :disabled="checkingIn === item.problem.id"
                  @click="quickCheckin(item.problem.id, 'remembered')"
                >
                  记得
                </button>
                <button
                  class="mini-check mid"
                  :disabled="checkingIn === item.problem.id"
                  @click="quickCheckin(item.problem.id, 'fuzzy')"
                >
                  模糊
                </button>
                <button
                  class="mini-check bad"
                  :disabled="checkingIn === item.problem.id"
                  @click="quickCheckin(item.problem.id, 'forgot')"
                >
                  忘了
                </button>
              </div>
            </div>
          </div>
          <p v-else class="panel-note">
            今天没有到期错题，共已巩固 {{ store.dueReviews?.masteredCount ?? 0 }} 道历史错题。
          </p>
        </section>

        <section class="panel next-panel">
          <span class="section-kicker"><span class="blue-dot" />下一次练习</span>
          <template v-if="store.nextTask && store.nextProblem">
            <div class="next-problem-meta">
              <span class="platform-badge" :class="store.nextProblem.platform">
                {{ store.nextProblem.platform === 'LG' ? '洛谷' : 'CF' }}
              </span>
              <span class="mono">{{ store.nextProblem.code }}</span>
              <span>{{ store.nextProblem.difficulty }}</span>
            </div>
            <h2>{{ store.nextProblem.title }}</h2>
            <p>{{ store.nextTask.reason }}</p>
            <div class="next-bottom">
              <span><Clock3 :size="14" />约 {{ store.nextTask.minutes }} 分钟</span>
              <div class="next-btns">
                <button
                  class="button outline"
                  @click="store.openHints(store.nextTask!.problemId, store.nextProblem!.title, store.nextTask!.id)"
                >
                  <Lightbulb :size="14" />提示
                </button>
                <a
                  :href="store.nextProblem.url"
                  target="_blank"
                  rel="noopener noreferrer"
                  class="button primary"
                >
                  开始练习<ArrowUpRight :size="15" />
                </a>
              </div>
            </div>
          </template>
          <template v-else>
            <h2>{{ store.tasks.length ? '这一轮，完成了。' : '从第一份计划开始。' }}</h2>
            <p>设置可用时间，安排适合自己的练习。</p>
            <button class="button primary" @click="store.generate()">生成周计划</button>
          </template>
        </section>

        <section class="panel topic-panel">
          <div class="panel-heading">
            <h2>专题训练记录</h2>
            <Target :size="17" class="muted" />
          </div>
          <div v-for="item in store.topicStats" :key="item.name" class="topic-stat">
            <div>
              <span>{{ item.name }}</span>
              <small>{{ item.independent }} 独立 / {{ item.attempted }} 次练习</small>
            </div>
            <div class="topic-track">
              <i :style="{ width: `${item.attempted ? (item.independent / item.attempted) * 100 : 0}%` }" />
            </div>
          </div>
          <p class="panel-note">依据已记录的复盘统计，持续训练后会更完整。</p>
        </section>

        <div class="source-note">
          <BookOpen :size="16" />
          <p v-if="store.state.demo">当前为会话隔离的独立演示沙箱，你可以自由体验全部功能而不会污染他人数据。</p>
          <p v-else>训练记录来自 CF / AtCoder 公开数据与个人复盘，洛谷任务通过手动反馈更新。</p>
        </div>
      </aside>
    </div>
  </template>
</template>

<style scoped>
.due-icon {
  color: #c93b2b;
  vertical-align: -2px;
  margin-right: 5px;
}
.due-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.due-row {
  padding: 10px 12px;
  border-radius: 9px;
  border: 1px solid var(--line, #dce4f0);
  background: var(--surface-subtle, #f8fafd);
}
.due-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  font-size: 13px;
}
.overdue-tag {
  margin-left: auto;
  color: #c93b2b;
  font-weight: 600;
  font-size: 11.5px;
}
.due-meta {
  display: flex;
  gap: 10px;
  margin-top: 4px;
  font-size: 12px;
  color: var(--ink-muted, #5c6b82);
}
.due-btns {
  margin-top: 8px;
  display: flex;
  gap: 6px;
}
.mini-check {
  padding: 4px 10px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 600;
  border: 1px solid transparent;
}
.mini-check.ok {
  background: #e6f6ee;
  color: #0d8a52;
}
.mini-check.mid {
  background: #fff4e0;
  color: #b76e00;
}
.mini-check.bad {
  background: #fdeceb;
  color: #c93b2b;
}
.next-btns {
  display: flex;
  gap: 8px;
}
</style>

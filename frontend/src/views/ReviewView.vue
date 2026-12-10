<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  BookOpen,
  CheckCircle2,
  CircleHelp,
  Clock3,
  Flame,
  Lightbulb,
  Sparkles,
  Terminal,
} from 'lucide-vue-next'
import MemoryPanel from '../components/MemoryPanel.vue'
import { api } from '../api'
import { useCoachStore } from '../stores/coach'
import type { ReviewDue, ReviewMistakes } from '../types'

const store = useCoachStore()
const router = useRouter()

const causeFilter = ref('all')
const statusFilter = ref('all')
const mistakes = ref<ReviewMistakes | null>(null)
const loadingMistakes = ref(false)
const checking = ref('')

async function loadMistakes() {
  loadingMistakes.value = true
  try {
    const params = new URLSearchParams({ cause: causeFilter.value, status: statusFilter.value })
    mistakes.value = await api<ReviewMistakes>(`/reviews/mistakes?${params.toString()}`)
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '错题本加载失败', true)
  } finally {
    loadingMistakes.value = false
  }
}

async function checkin(problemId: string, outcome: 'remembered' | 'fuzzy' | 'forgot') {
  if (checking.value) return
  checking.value = problemId
  try {
    store.dueReviews = await api<ReviewDue>(`/reviews/${encodeURIComponent(problemId)}/checkin`, 'POST', {
      outcome,
      minutes: 15,
    })
    await loadMistakes()
    store.notify(
      outcome === 'remembered'
        ? '已巩固复习，推进至下一艾宾浩斯阶段'
        : outcome === 'fuzzy'
          ? '保持当前阶段并缩短复习间隔'
          : '已重置为第 1 轮，明天提醒重做',
    )
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '复习打卡失败', true)
  } finally {
    checking.value = ''
  }
}

watch([causeFilter, statusFilter], () => {
  void loadMistakes()
})

watch(
  () => store.state?.username,
  () => {
    void loadMistakes()
  },
)

onMounted(() => {
  void store.loadDueReviews()
  void loadMistakes()
  if (!store.memoryLoaded) void store.loadMemory()
})
</script>

<template>
  <template v-if="store.state && store.workspace">
    <div class="page-heading">
      <div>
        <h1>错题本、艾宾浩斯复习与复盘。</h1>
        <p>按 1 / 3 / 7 / 14 / 30 天间隔调度历史卡点题，让每一次失误真正转化为稳定得分。</p>
      </div>
      <button v-if="store.plan" class="button primary" @click="store.modal = 'adjust'">
        <Sparkles :size="16" />根据复盘调整计划
      </button>
    </div>

    <section class="review-kpi-strip">
      <div class="panel kpi-box alert">
        <small>今日到期复习</small>
        <strong>{{ store.dueReviews?.dueCount ?? 0 }} <em>题</em></strong>
      </div>
      <div class="panel kpi-box">
        <small>近期计划复习</small>
        <strong>{{ store.dueReviews?.upcomingCount ?? 0 }} <em>题</em></strong>
      </div>
      <div class="panel kpi-box ok">
        <small>已稳定掌握</small>
        <strong>{{ store.dueReviews?.masteredCount ?? 0 }} <em>题</em></strong>
      </div>
    </section>

    <section class="panel mistake-book-panel">
      <div class="panel-heading">
        <h2><Flame :size="17" class="inline-icon" />智能错题本与间隔复习</h2>
        <div class="status-tabs">
          <button :class="{ active: statusFilter === 'all' }" @click="statusFilter = 'all'">全部</button>
          <button :class="{ active: statusFilter === 'active' }" @click="statusFilter = 'active'">待复习</button>
          <button :class="{ active: statusFilter === 'mastered' }" @click="statusFilter = 'mastered'">已巩固</button>
        </div>
      </div>

      <div v-if="mistakes" class="cause-pills">
        <button :class="{ active: causeFilter === 'all' }" @click="causeFilter = 'all'">全部错因</button>
        <button
          v-for="(count, cause) in mistakes.causeCounts"
          :key="cause"
          :class="{ active: causeFilter === cause }"
          @click="causeFilter = cause"
        >
          {{ cause }} ({{ count }})
        </button>
      </div>

      <div v-if="loadingMistakes" class="empty-state">正在加载错题本…</div>
      <div v-else-if="mistakes?.items.length" class="mistake-list">
        <article v-for="item in mistakes.items" :key="item.problem.id" class="mistake-card">
          <div class="mistake-main">
            <div class="mistake-head">
              <a :href="item.problem.url" target="_blank" rel="noopener noreferrer" class="task-title">
                <span class="mono">{{ item.problem.code }}</span> · {{ item.problem.title }}
              </a>
              <span class="quiet-badge">第 {{ item.stage }}/5 轮 · 间隔 {{ item.intervalDays }} 天</span>
              <span v-if="item.status === 'mastered'" class="verified-badge">已掌握</span>
              <span v-else-if="item.overdueDays > 0" class="overdue-pill">逾期 {{ item.overdueDays }} 天</span>
            </div>
            <p class="mistake-note">{{ item.note || '暂无文字备注，点击复盘补充思路与卡点。' }}</p>
            <div class="mistake-meta">
              <span v-for="cause in item.causes" :key="cause" class="cause-chip">{{ cause }}</span>
              <span class="muted small-text">已复习 {{ item.reviewCount }} 次</span>
            </div>
          </div>
          <div class="mistake-actions">
            <button
              class="mini-btn"
              @click="store.openHints(item.problem.id, item.problem.title)"
            >
              <Lightbulb :size="13" />提示
            </button>
            <button
              class="mini-btn"
              @click="router.push({ path: '/judge', query: { problemId: item.problem.id } })"
            >
              <Terminal :size="13" />重测
            </button>
            <button
              class="checkin-btn ok"
              :disabled="checking === item.problem.id"
              @click="checkin(item.problem.id, 'remembered')"
            >
              记得
            </button>
            <button
              class="checkin-btn mid"
              :disabled="checking === item.problem.id"
              @click="checkin(item.problem.id, 'fuzzy')"
            >
              模糊
            </button>
            <button
              class="checkin-btn bad"
              :disabled="checking === item.problem.id"
              @click="checkin(item.problem.id, 'forgot')"
            >
              忘了
            </button>
          </div>
        </article>
      </div>
      <div v-else class="empty-state">当前筛选条件下没有错题记录。</div>
    </section>

    <div class="review-layout">
      <section class="panel review-panel">
        <div class="panel-heading">
          <h2>训练复盘流水<span class="count-label">{{ store.recentFeedback.length }}</span></h2>
          <span class="muted small-text">最近记录在前</span>
        </div>
        <article v-for="item in store.recentFeedback" :key="item.id" class="review-entry">
          <div class="review-status" :class="item.outcome">
            <CheckCircle2 v-if="item.outcome === 'independent'" :size="19" />
            <BookOpen v-else-if="item.outcome === 'editorial'" :size="19" />
            <CircleHelp v-else :size="19" />
          </div>
          <div>
            <div class="review-title">
              <h3>{{ store.problemMap[item.problemId]?.title || item.problemId }}</h3>
              <span class="status-label" :class="item.outcome">
                {{
                  item.outcome === 'independent'
                    ? '独立完成'
                    : item.outcome === 'editorial'
                      ? '参考题解'
                      : '仍在探索'
                }}
              </span>
              <span v-if="item.hintLevelUsed && item.hintLevelUsed > 0" class="quiet-badge">
                用到 L{{ item.hintLevelUsed }} 提示
              </span>
            </div>
            <p>{{ item.note || '这次记录了用时和完成情况。下次可以补充思路与卡点。' }}</p>
            <div v-if="item.causes?.length" class="cause-tags">
              <span v-for="cause in item.causes" :key="cause">{{ cause }}</span>
            </div>
            <div class="task-meta">
              <span class="mono">{{ store.problemMap[item.problemId]?.code || item.problemId }}</span>
              <span class="icon-text"><Clock3 :size="12" />{{ item.minutes }} 分钟</span>
              <time>{{ store.formatDate(item.createdAt) }}</time>
            </div>
          </div>
        </article>
        <div v-if="!store.recentFeedback.length" class="empty-state">
          完成一次练习后，在周计划点击“写复盘”，留下第一条记录。
        </div>
      </section>

      <aside class="panel review-summary">
        <h2>这段训练留下了什么</h2>
        <div class="review-number">
          <strong>{{ store.trainedMinutes }}</strong><span>分钟训练记录</span>
        </div>
        <div class="summary-line">
          <span>独立完成</span>
          <strong>{{ store.recentFeedback.filter((i) => i.outcome === 'independent').length }} 次</strong>
        </div>
        <div class="summary-line">
          <span>参考题解</span>
          <strong>{{ store.recentFeedback.filter((i) => i.outcome === 'editorial').length }} 次</strong>
        </div>
        <div class="summary-line">
          <span>还需探索</span>
          <strong>{{ store.recentFeedback.filter((i) => i.outcome === 'stuck').length }} 次</strong>
        </div>
        <p class="panel-note">每次任务保留最新复盘。撤销计划调整时，已有复盘仍会保留。</p>
      </aside>
    </div>

    <div style="margin-top: 18px">
      <MemoryPanel
        :observations="store.memoryData.observations"
        :events="store.memoryData.events"
        :busy="store.memoryBusy"
        @correct="store.correctMemory"
        @remove="store.removeMemory"
        @add="store.addMemory"
        @refresh="store.loadMemory"
      />
    </div>
  </template>
</template>

<style scoped>
.review-kpi-strip {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 18px;
}
.kpi-box small {
  display: block;
  color: var(--ink-muted);
  margin-bottom: 6px;
}
.kpi-box strong {
  font-size: 28px;
  font-family: var(--font-mono);
}
.kpi-box strong em {
  font-style: normal;
  font-size: 13px;
  font-family: inherit;
  color: var(--ink-muted);
}
.kpi-box.alert strong {
  color: #c93b2b;
}
.kpi-box.ok strong {
  color: #0d8a52;
}
.mistake-book-panel {
  margin-bottom: 18px;
}
.inline-icon {
  color: #c93b2b;
  vertical-align: -2px;
  margin-right: 6px;
}
.status-tabs,
.cause-pills {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.cause-pills {
  margin-bottom: 14px;
}
.status-tabs button,
.cause-pills button {
  padding: 5px 12px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
  font-size: 12.5px;
  color: var(--ink-muted);
}
.status-tabs button.active,
.cause-pills button.active {
  background: var(--cobalt-soft);
  border-color: var(--cobalt);
  color: var(--cobalt);
  font-weight: 600;
}
.mistake-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.mistake-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
  padding: 13px 15px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
}
.mistake-main {
  flex: 1;
  min-width: 260px;
}
.mistake-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.overdue-pill {
  font-size: 11.5px;
  font-weight: 700;
  color: #c93b2b;
  background: #fdeceb;
  padding: 2px 8px;
  border-radius: 999px;
}
.mistake-note {
  margin: 6px 0;
  font-size: 13px;
  color: var(--ink);
}
.mistake-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.cause-chip {
  font-size: 11.5px;
  padding: 2px 8px;
  border-radius: 6px;
  background: #edf1f8;
  color: #41516c;
}
.mistake-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.mini-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 10px;
  border-radius: 7px;
  border: 1px solid var(--line-strong);
  background: #fff;
  font-size: 12px;
}
.checkin-btn {
  padding: 6px 11px;
  border-radius: 7px;
  font-size: 12px;
  font-weight: 600;
}
.checkin-btn.ok {
  background: #e6f6ee;
  color: #0d8a52;
}
.checkin-btn.mid {
  background: #fff4e0;
  color: #b76e00;
}
.checkin-btn.bad {
  background: #fdeceb;
  color: #c93b2b;
}
</style>

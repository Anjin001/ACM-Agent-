<script setup lang="ts">
import { useRouter } from 'vue-router'
import { ArrowUpRight, Download, Plus, Sparkles, Target, Undo2 } from 'lucide-vue-next'
import TaskList from '../components/TaskList.vue'
import { useCoachStore, WEEKDAYS } from '../stores/coach'
import type { Task } from '../types'

const store = useCoachStore()
const router = useRouter()

function openHint(task: Task) {
  store.openHints(task.problemId, store.problemMap[task.problemId]?.title, task.id)
}

function goJudge(task: Task) {
  void router.push({ path: '/judge', query: { problemId: task.problemId, taskId: task.id } })
}
</script>

<template>
  <template v-if="store.state && store.workspace">
    <div class="page-heading">
      <div>
        <h1>把目标，安排进这一周。</h1>
        <p>
          {{ store.weekLabel }}<span v-if="store.plan">　计划版本 v{{ store.plan.version }}</span>
        </p>
      </div>
      <div class="heading-actions">
        <button class="button outline" :disabled="!store.plan" @click="store.exportPlan()">
          <Download :size="16" />导出 JSON
        </button>
        <button class="button primary" :disabled="!!store.busy" @click="store.generate()">
          <Plus :size="16" />{{ store.busy === 'generate' ? '正在生成' : '生成周计划' }}
        </button>
      </div>
    </div>

    <p v-if="store.workspace.profile.competitionDate" class="notice">
      <Target :size="16" />目标比赛日期 {{ store.workspace.profile.competitionDate }}
    </p>

    <section v-if="store.plan?.basis?.some((item) => item.startsWith('训练前检查'))" class="notice">
      <div>
        <strong>训练前检查</strong>
        <ul class="basis-list">
          <li v-for="item in store.plan.basis.filter((b) => b.startsWith('训练前检查'))" :key="item">
            {{ item.replace('训练前检查 · ', '') }}
          </li>
        </ul>
      </div>
    </section>

    <div v-if="store.plan" class="plan-banner">
      <div>
        <Sparkles :size="21" />
        <span>{{
          store.plan.explanation || '先在个人设置填写训练目标和可用时间，生成你的第一份周计划。'
        }}</span>
      </div>
      <div class="heading-actions">
        <button
          v-if="store.workspace.history.length"
          class="text-button"
          :disabled="!!store.busy"
          @click="store.undo()"
        >
          <Undo2 :size="15" />撤销修改
        </button>
        <button class="button outline" @click="store.modal = 'adjust'">
          调整计划<ArrowUpRight :size="15" />
        </button>
      </div>
    </div>

    <p v-if="store.plan?.modelMessage" class="notice" role="status">
      <strong>{{ store.plan.engine === 'model' ? '模型生成' : '规则生成' }}</strong>
      {{ store.plan.modelMessage }}
    </p>

    <section v-if="!store.plan" class="panel empty-plan">
      <h2>还没有周计划</h2>
      <p>先在个人设置确认训练目标和每周可用时间，再按专题、ZPD 难度带与遗忘风险排出这一周。</p>
      <div class="heading-actions">
        <RouterLink to="/settings" class="button outline">检查个人设置</RouterLink>
        <button class="button primary" :disabled="!!store.busy" @click="store.generate()">
          <Plus :size="16" />{{ store.busy === 'generate' ? '正在生成' : '生成第一份计划' }}
        </button>
      </div>
    </section>

    <div v-else class="plan-layout">
      <section
        v-for="(day, index) in WEEKDAYS"
        :key="day"
        class="panel plan-day"
        :class="{ 'is-today': index === store.todayIndex && store.currentPlanWeek }"
      >
        <div class="plan-day-heading">
          <div>
            <span>{{ day }}</span>
            <h2>
              {{ store.dayDate(index).getMonth() + 1 }}.{{
                String(store.dayDate(index).getDate()).padStart(2, '0')
              }}<small v-if="index === store.todayIndex && store.currentPlanWeek">今天</small>
            </h2>
          </div>
          <span>
            {{ store.tasks.filter((task) => task.day === index).reduce((sum, task) => sum + task.minutes, 0) }}
            /
            {{
              (store.plan.dailyMinutes.length
                ? store.plan.dailyMinutes
                : store.workspace.profile.dailyMinutes)[index]
            }}
            分钟
          </span>
        </div>
        <TaskList
          :tasks="store.tasks.filter((task) => task.day === index)"
          :problems="store.problemMap"
          @feedback="store.openFeedback"
          @hint="openHint"
          @judge="goJudge"
        />
      </section>
    </div>
  </template>
</template>

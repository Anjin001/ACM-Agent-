<script setup lang="ts">
import { Check, Clock3, ArrowUpRight, MessageSquare, CircleHelp, Play, Trash2 } from 'lucide-vue-next'
import type { Problem, Task } from '../types'
import { cfRank } from '../utils/cf'

defineProps<{
  tasks: Task[]
  problems: Record<string, Problem>
  showDay?: boolean
  reviewed?: string[]
  practices?: Record<string, { finishedAt: number | null }>
  canRemove?: boolean
}>()
defineEmits<{
  feedback: [task: Task]
  practice: [task: Task]
  remove: [task: Task]
}>()

const days = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const labels: Record<string, string> = {
  independent: '独立完成',
  editorial: '参考题解',
  stuck: '仍在探索',
  assisted: '有帮助通过',
  unverified: '通过 · 待确认',
  synced: 'CF 已通过',
  todo: '待训练',
}
</script>

<template>
  <div class="task-list">
    <article
      v-for="task in tasks"
      :key="task.id"
      class="task-row"
      :class="{ done: ['independent', 'editorial', 'synced', 'assisted'].includes(task.status) }"
    >
      <button
        type="button"
        class="task-check"
        :class="task.status"
        :title="practices?.[task.id] ? '在单题陪练中查看或完成复盘' : task.status === 'todo' ? '点击快速打卡复盘' : '点击修改复盘状态'"
        :aria-label="`打卡复盘 ${problems[task.problemId]?.title || task.problemId}`"
        @click="$emit('feedback', task)"
      >
        <Check v-if="['independent', 'editorial', 'synced', 'assisted'].includes(task.status)" :size="14" />
        <CircleHelp v-else-if="task.status === 'stuck'" :size="14" />
        <Check v-else :size="13" />
      </button>
      <div class="task-content">
        <div class="task-title-line">
          <a
            :href="problems[task.problemId]?.url"
            target="_blank"
            rel="noopener noreferrer"
            class="task-title"
          >
            {{ problems[task.problemId]?.title || task.problemId }}
            <ArrowUpRight :size="14" />
          </a>
          <span
            v-if="problems[task.problemId]?.rating"
            class="rating-pill mono"
            :style="{
              color: cfRank(problems[task.problemId]?.rating).color,
              background: cfRank(problems[task.problemId]?.rating).bg,
              borderColor: cfRank(problems[task.problemId]?.rating).border,
            }"
          >
            {{ problems[task.problemId]?.rating }}
          </span>
          <span v-if="task.status !== 'todo'" class="status-label" :class="task.status">
            {{ labels[task.status] || task.status }}
          </span>
        </div>
        <div class="task-meta">
          <span class="platform-text mono" :class="problems[task.problemId]?.platform">
            {{ problems[task.problemId]?.platform === 'LG' ? '洛谷' : 'CF' }}
            {{ problems[task.problemId]?.code }}
          </span>
          <span v-if="problems[task.problemId]?.tags?.length">
            {{ problems[task.problemId]?.tags.slice(0, 2).join(' / ') }}
          </span>
          <span v-if="showDay">{{ days[task.day] }}</span>
          <span class="icon-text mono"><Clock3 :size="13" />{{ task.minutes }}m</span>
        </div>
      </div>
      <div class="task-actions">
        <button
          v-if="practices?.[task.id] || !reviewed?.includes(task.id)"
          class="task-practice-btn"
          type="button"
          @click="$emit('practice', task)"
        >
          <Play :size="13" />
          <span>{{ practices?.[task.id]?.finishedAt ? '查看练习' : practices?.[task.id] ? '继续陪练' : '单题陪练' }}</span>
        </button>
        <button
          v-if="!practices?.[task.id]"
          class="task-feedback"
          type="button"
          :aria-label="`${task.status === 'todo' || task.status === 'synced' ? '写复盘' : '更新复盘'} ${problems[task.problemId]?.title || task.problemId}`"
          @click="$emit('feedback', task)"
        >
          <MessageSquare :size="14" />
          <span>{{ task.status === 'todo' || task.status === 'synced' ? '复盘' : '改复盘' }}</span>
        </button>
        <button
          v-if="canRemove && task.status === 'todo' && !practices?.[task.id]"
          class="task-remove-btn"
          type="button"
          title="从本周计划移除"
          aria-label="从本周计划移除"
          @click="$emit('remove', task)"
        >
          <Trash2 :size="15" />
        </button>
      </div>
    </article>
    <div v-if="tasks.length === 0" class="empty-state">
      当前没有安排题目，可点击「换一批题」或从题库 / 补题清单加入。
    </div>
  </div>
</template>

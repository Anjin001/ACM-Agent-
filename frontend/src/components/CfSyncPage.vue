<script setup lang="ts">
import { ref, watch } from 'vue'
import { RefreshCw, Link2, CheckCircle2, Square, ArrowUpRight } from 'lucide-vue-next'
import ProblemLibrary from './ProblemLibrary.vue'
import UpsolvingPanel from './UpsolvingPanel.vue'
import type { AppState, SyncJob, UpsolvingItem } from '../types'
import { cfRank } from '../utils/cf'

const props = defineProps<{
  state: AppState
  job: SyncJob
  busy: string
  upsolving: UpsolvingItem[]
  upsolvingLoading?: boolean
  embedded?: boolean
}>()
const emit = defineEmits<{
  connect: [handle: string]
  sync: [mode: string]
  cancel: []
  'add-to-plan': [problemId: string, reason: string]
  'refresh-upsolving': []
}>()

const handle = ref(props.state.workspace.profile.handle)
watch(
  () => props.state.workspace.profile.handle,
  (value) => {
    handle.value = value
  },
)
function date(value: string) {
  return new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' }).format(
    new Date(value),
  )
}
</script>

<template>
  <div v-if="!embedded" class="page-heading">
    <div>
      <h1>Codeforces 同步与补题</h1>
      <p>同步公开提交，自动生成未通过补题清单，并在排期时排除已 AC 题目。</p>
    </div>
    <a
      v-if="state.workspace.profile.handle"
      class="button outline"
      :href="`https://codeforces.com/profile/${encodeURIComponent(state.workspace.profile.handle)}`"
      target="_blank"
      rel="noopener noreferrer"
    >
      CF 主页<ArrowUpRight :size="14" />
    </a>
  </div>

  <section class="panel cf-connect-panel">
    <form class="cf-connect-form" @submit.prevent="emit('connect', handle.trim())">
      <label>
        <span>Codeforces Handle</span>
        <input
          v-model="handle"
          required
          pattern="[A-Za-z0-9_.\-]{1,24}"
          maxlength="24"
          placeholder="输入你的 CF 用户名（如 tourist）"
          aria-label="CF 用户名"
        />
      </label>
      <button class="button primary" :disabled="!!busy" type="submit">
        <Link2 :size="15" />保存并同步
      </button>
    </form>
    <div class="cf-sync-actions">
      <button
        class="button outline"
        :disabled="!state.workspace.profile.handle || job.status === 'running' || !!busy"
        @click="emit('sync', 'incremental')"
      >
        <RefreshCw :size="14" />快速增量同步
      </button>
      <button
        class="button outline"
        :disabled="!state.workspace.profile.handle || job.status === 'running' || !!busy"
        @click="emit('sync', 'full')"
      >
        完整历史重同步
      </button>
      <button v-if="job.status === 'running'" class="text-button" @click="emit('cancel')">
        <Square :size="13" />取消同步
      </button>
      <a
        v-if="embedded && state.workspace.profile.handle"
        class="text-button"
        :href="`https://codeforces.com/profile/${encodeURIComponent(state.workspace.profile.handle)}`"
        target="_blank"
        rel="noopener noreferrer"
      >
        打开 CF 主页<ArrowUpRight :size="13" />
      </a>
    </div>

    <div
      v-if="job.status !== 'idle'"
      class="notice"
      :class="{ error: job.status === 'error' }"
      role="status"
    >
      <RefreshCw v-if="job.status === 'running'" :size="15" class="spinning" />
      <CheckCircle2 v-else :size="15" />
      <span>
        {{ job.message }}
        <small v-if="job.status === 'running'" class="sync-progress mono">
          已拉取 {{ job.pages }} 页 · {{ job.readCount.toLocaleString() }} 条提交
        </small>
      </span>
    </div>

    <div class="cf-stats">
      <div>
        <small>当前账号</small>
        <strong class="mono" :style="{ color: cfRank(state.workspace.sync.rating).color }">
          {{ state.workspace.profile.handle || '未绑定' }}
        </strong>
      </div>
      <div>
        <small>CF Rating</small>
        <strong class="mono" :style="{ color: cfRank(state.workspace.sync.rating).color }">
          {{ state.workspace.sync.rating ?? '—' }}
          <em v-if="state.workspace.sync.rating">{{ cfRank(state.workspace.sync.rating).short }}</em>
        </strong>
      </div>
      <div>
        <small>已通过题目</small>
        <strong class="mono">{{ state.cfSolvedIds.length.toLocaleString() }} <em>题</em></strong>
      </div>
      <div>
        <small>待补题（未 AC）</small>
        <strong class="mono">{{ upsolving.length }} <em>题</em></strong>
      </div>
      <div>
        <small>同步提交总数</small>
        <strong class="mono">
          {{
            state.workspace.sync.handle.toLowerCase() === state.workspace.profile.handle.toLowerCase()
              ? state.workspace.sync.submissionCount.toLocaleString()
              : 0
          }}
          <em>条</em>
        </strong>
      </div>
    </div>
    <p
      v-if="
        state.workspace.sync.syncedAt &&
        state.workspace.sync.handle.toLowerCase() === state.workspace.profile.handle.toLowerCase()
      "
      class="panel-note"
    >
      最近同步 {{ date(state.workspace.sync.syncedAt) }} ·
      {{ state.workspace.sync.fullHistory ? '完整历史已覆盖' : '增量模式（可点击完整历史重同步补全早期记录）' }}
    </p>
  </section>

  <UpsolvingPanel
    :items="upsolving"
    :loading="upsolvingLoading"
    :busy="busy"
    @add-to-plan="(id, reason) => emit('add-to-plan', id, reason)"
    @refresh="emit('refresh-upsolving')"
  />

  <div class="section-heading">
    <h2>CF 已通过题目</h2>
    <span>按最近 AC 时间倒序</span>
  </div>
  <ProblemLibrary :topics="state.topics" :revision="state.revision" accepted-only />
</template>

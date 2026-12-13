<script setup lang="ts">
import { ArrowUpRight, Check, Plus, RotateCw } from 'lucide-vue-next'
import type { UpsolvingItem } from '../types'
import { cfRank, formatRelativeEpoch, verdictInfo } from '../utils/cf'

defineProps<{
  items: UpsolvingItem[]
  loading?: boolean
  busy?: string
  compact?: boolean
}>()

const emit = defineEmits<{
  'add-to-plan': [problemId: string, reason: string]
  refresh: []
  'view-all': []
}>()

function codeOf(item: UpsolvingItem) {
  return item.problem?.code || item.problemId.replace(/^CF-/, '').replace('-', '')
}

function urlOf(item: UpsolvingItem) {
  if (item.problem?.url) return item.problem.url
  const m = item.problemId.match(/^CF-(\d+)-([A-Za-z0-9]+)$/)
  return m ? `https://codeforces.com/contest/${m[1]}/problem/${m[2]}` : 'https://codeforces.com/problemset'
}
</script>

<template>
  <section class="panel upsolving-panel" :class="{ compact }">
    <div class="upsolving-head">
      <div>
        <h3>
          CF 补题清单
          <span class="mono count-neutral" :class="{ warn: items.length > 0 }">{{ items.length }}</span>
        </h3>
        <p>提交过但尚未 AC 的题目，按最近提交排序</p>
      </div>
      <div class="upsolving-actions">
        <button v-if="compact && items.length > 4" class="text-button" type="button" @click="emit('view-all')">
          全部 {{ items.length }} 题
        </button>
        <button class="icon-chip" type="button" :disabled="loading" aria-label="刷新补题清单" @click="emit('refresh')">
          <RotateCw :size="14" :class="{ spinning: loading }" />
        </button>
      </div>
    </div>

    <div v-if="loading && !items.length" class="upsolving-empty">正在读取 CF 未通过提交…</div>
    <div v-else-if="!items.length" class="upsolving-empty">
      暂无待补 CF 题目。绑定并同步 Handle 后，未通过的尝试会自动归集到这里。
    </div>
    <div v-else class="upsolving-list">
      <article
        v-for="item in compact ? items.slice(0, 5) : items"
        :key="item.problemId"
        class="upsolving-row"
      >
        <div class="upsolving-main">
          <div class="upsolving-line">
            <span class="verdict-pill mono" :class="'tone-' + verdictInfo(item.lastVerdict).tone">
              {{ verdictInfo(item.lastVerdict).code }}
            </span>
            <a :href="urlOf(item)" target="_blank" rel="noopener noreferrer" class="upsolving-link">
              <span class="mono code-chip">{{ codeOf(item) }}</span>
              <strong>{{ item.problem?.title || item.problemId }}</strong>
              <ArrowUpRight :size="13" />
            </a>
            <span
              v-if="item.problem?.rating"
              class="rating-pill mono"
              :style="{
                color: cfRank(item.problem.rating).color,
                background: cfRank(item.problem.rating).bg,
                borderColor: cfRank(item.problem.rating).border,
              }"
            >
              {{ item.problem.rating }}
            </span>
          </div>
          <div class="upsolving-meta mono">
            <span>{{ item.attempts }} 发</span>
            <span>{{ formatRelativeEpoch(item.lastSubmittedAt) }}</span>
            <span v-if="item.problem?.tags?.length" class="meta-tags">{{ item.problem.tags.slice(0, 2).join(' / ') }}</span>
          </div>
        </div>
        <button
          class="add-plan-btn"
          :class="{ added: item.inPlan }"
          type="button"
          :disabled="item.inPlan || !!busy || !item.problem"
          @click="emit('add-to-plan', item.problemId, `CF 补题：此前提交 ${item.attempts} 发（${verdictInfo(item.lastVerdict).code}），纳入本周攻克。`)"
        >
          <Check v-if="item.inPlan" :size="14" />
          <Plus v-else :size="14" />
          {{ item.inPlan ? '已在计划' : '加计划' }}
        </button>
      </article>
    </div>
  </section>
</template>

<style scoped>
.upsolving-panel { padding: 20px 22px; display: grid; gap: 14px; }
.upsolving-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; }
.upsolving-head h3 { font-size: 17px; font-weight: 650; color: var(--ink); display: flex; align-items: center; gap: 9px; }
.count-neutral { font-size: 12px; font-weight: 700; padding: 1px 8px; border-radius: 99px; background: #f3f4f6; color: #374151; }
.count-neutral.warn { background: #fef2f2; color: #dc2626; }
.upsolving-head p { margin-top: 3px; font-size: 13.5px; color: var(--muted); }
.upsolving-actions { display: flex; align-items: center; gap: 8px; }
.icon-chip { width: 32px; height: 32px; border-radius: 8px; border: 1px solid var(--border); background: #ffffff; color: var(--muted); display: grid; place-items: center; }
.icon-chip:hover { color: var(--ink); border-color: var(--border-strong); }
.upsolving-empty { font-size: 13.5px; color: var(--muted); padding: 16px; background: #f9fafb; border-radius: 8px; border: 1px dashed var(--border-strong); }
.upsolving-list { display: grid; border: 1px solid var(--border); border-radius: 10px; overflow: hidden; }
.upsolving-row { display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 12px 14px; background: #ffffff; transition: background 0.14s ease; }
.upsolving-row + .upsolving-row { border-top: 1px solid var(--border); }
.upsolving-row:hover { background: #f9fafb; }
.upsolving-main { min-width: 0; display: grid; gap: 4px; }
.upsolving-line { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.verdict-pill { font-size: 11.5px; font-weight: 700; padding: 2px 6px; border-radius: 4px; }
.tone-wa { background: #fef2f2; color: #dc2626; }
.tone-tle { background: #fffbeb; color: #d97706; }
.tone-err { background: #fef2f2; color: #b91c1c; }
.tone-muted { background: #f3f4f6; color: #4b5563; }
.upsolving-link { display: inline-flex; align-items: center; gap: 6px; font-size: 14.5px; color: var(--ink); min-width: 0; }
.upsolving-link strong { font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 240px; }
.upsolving-link:hover { text-decoration: underline; }
.code-chip { font-size: 13px; color: var(--muted); }
.upsolving-meta { display: flex; flex-wrap: wrap; gap: 5px 12px; font-size: 12.5px; color: var(--muted); }
.meta-tags { font-family: inherit; }
.add-plan-btn {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 12px;
  border-radius: 7px;
  font-size: 13px;
  font-weight: 600;
  border: 1px solid var(--border-strong);
  background: #ffffff;
  color: var(--ink);
  white-space: nowrap;
}
.add-plan-btn:hover:not(:disabled) { background: #111827; border-color: #111827; color: #ffffff; }
.add-plan-btn.added { border-color: #bbf7d0; background: #ecfdf5; color: #15803d; opacity: 1; cursor: default; }
@media (max-width: 680px) {
  .upsolving-row { flex-direction: column; align-items: flex-start; }
  .add-plan-btn { align-self: flex-end; }
}
</style>

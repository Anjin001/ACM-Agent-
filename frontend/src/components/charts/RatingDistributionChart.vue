<script setup lang="ts">
import { computed, ref } from 'vue'
import type { RatingBucket } from '../../types'
import { cfRank } from '../../utils/cf'

const props = defineProps<{ buckets: RatingBucket[] }>()
const emit = defineEmits<{
  'select-rating': [rating: number]
}>()

const hovered = ref<RatingBucket | null>(null)
const maxCount = computed(() =>
  Math.max(1, ...(props.buckets || []).map((b) => Math.max(b.attempted, b.accepted))),
)
const totalAccepted = computed(() => (props.buckets || []).reduce((s, b) => s + b.accepted, 0))
</script>

<template>
  <div class="rating-chart">
    <div class="rating-head">
      <div>
        <h3>CF 分值段位通过分布</h3>
        <p class="rating-sub">
          <template v-if="hovered">
            <strong class="mono" :style="{ color: cfRank(hovered.rating).color }">
              {{ hovered.rating }}{{ hovered.rating >= 2400 ? '+' : '' }}
            </strong>
            ({{ cfRank(hovered.rating).label }}) · 通过 <strong class="mono">{{ hovered.accepted }}</strong> 题 / 尝试 <strong class="mono">{{ hovered.attempted }}</strong> 题 · 点击筛选该分值段 →
          </template>
          <template v-else-if="buckets.length">
            按 CF 官方段位着色 · 已匹配通过 <strong class="mono">{{ totalAccepted }}</strong> 题（点击柱条直接刷同段位题）
          </template>
          <template v-else>同步 Codeforces 公开提交后，自动按官方段位绘制你的过题分布。</template>
        </p>
      </div>
    </div>

    <div v-if="buckets.length" class="bars-stage">
      <button
        v-for="bucket in buckets"
        :key="bucket.rating"
        type="button"
        class="bar-col"
        :class="{ active: hovered?.rating === bucket.rating }"
        @mouseenter="hovered = bucket"
        @focus="hovered = bucket"
        @mouseleave="hovered = null"
        @blur="hovered = null"
        @click="emit('select-rating', bucket.rating)"
      >
        <span class="bar-val mono">{{ bucket.accepted }}</span>
        <div class="bar-track">
          <div
            v-if="bucket.attempted > bucket.accepted"
            class="bar-attempted"
            :style="{ height: Math.max(10, (bucket.attempted / maxCount) * 100) + '%' }"
          />
          <div
            class="bar-accepted"
            :style="{
              height: bucket.accepted > 0 ? Math.max(10, (bucket.accepted / maxCount) * 100) + '%' : '0%',
              background: cfRank(bucket.rating).color,
            }"
          />
        </div>
        <span class="bar-label mono">{{ bucket.rating >= 2400 ? '2400+' : bucket.rating }}</span>
      </button>
    </div>
    <div v-else class="bars-empty">暂无 CF 分值段统计数据</div>

    <div v-if="buckets.length" class="rank-legend">
      <span><i style="background:#64748b" />800–1100</span>
      <span><i style="background:#15803d" />1200–1300</span>
      <span><i style="background:#0e7490" />1400–1500</span>
      <span><i style="background:#2563eb" />1600–1800</span>
      <span><i style="background:#9333ea" />1900–2000</span>
      <span><i style="background:#d97706" />2100+</span>
    </div>
  </div>
</template>

<style scoped>
.rating-chart { display: grid; gap: 16px; align-content: start; }
.rating-head h3 { font-size: 16.5px; font-weight: 650; color: var(--ink); }
.rating-sub { margin-top: 4px; font-size: 13.5px; color: var(--muted); min-height: 22px; }
.rating-sub strong { color: var(--ink); }
.bars-stage {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  height: 226px;
  padding: 14px 8px 6px;
  border-bottom: 1px solid var(--border);
  overflow-x: auto;
}
.bar-col {
  flex: 1 0 42px;
  max-width: 62px;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 7px;
  padding: 4px 2px;
  border-radius: 8px;
  cursor: pointer;
}
.bar-col:hover,
.bar-col.active { background: #f9fafb; }
.bar-val { font-size: 13px; font-weight: 700; color: var(--ink-soft); }
.bar-col:hover .bar-val { color: var(--ink); }
.bar-track {
  flex: 1;
  width: 100%;
  max-width: 34px;
  position: relative;
  display: flex;
  align-items: flex-end;
  background: #f3f4f6;
  border-radius: 6px 6px 2px 2px;
  overflow: hidden;
}
.bar-attempted { position: absolute; inset: auto 0 0 0; background: rgba(156, 163, 175, 0.35); border-radius: 6px 6px 0 0; }
.bar-accepted { position: relative; z-index: 1; width: 100%; border-radius: 6px 6px 0 0; transition: filter 0.15s ease, height 0.35s cubic-bezier(0.22, 1, 0.36, 1); }
.bar-col:hover .bar-accepted { filter: brightness(1.08); }
.bar-label { font-size: 12px; font-weight: 600; color: var(--muted); }
.bars-empty { height: 180px; display: grid; place-items: center; font-size: 14px; color: var(--muted); background: #f9fafb; border-radius: 10px; border: 1px dashed var(--border-strong); }
.rank-legend { display: flex; flex-wrap: wrap; gap: 10px 16px; font-size: 12.5px; color: var(--muted); }
.rank-legend span { display: inline-flex; align-items: center; gap: 6px; }
.rank-legend i { width: 10px; height: 10px; border-radius: 3px; display: inline-block; }
</style>

<script setup lang="ts">
import { computed, ref } from 'vue'
import type { AbilityArea } from '../../types'

const props = defineProps<{ areas: AbilityArea[]; highlightedArea?: string | null }>()
const emit = defineEmits<{
  'select-area': [areaName: string]
  'hover-area': [areaName: string | null]
}>()

const activeIdx = ref<number | null>(null)
const effectiveIdx = computed(() => {
  if (activeIdx.value !== null) return activeIdx.value
  if (!props.highlightedArea) return null
  const idx = props.areas.findIndex((a) => a.name === props.highlightedArea)
  return idx >= 0 ? idx : null
})
const size = 320
const cx = size / 2
const cy = size / 2
const radius = 104
const levels = [1, 2, 3, 4, 5]

function point(index: number, count: number, ratio: number) {
  const angle = -Math.PI / 2 + (index * 2 * Math.PI) / count
  return {
    x: cx + Math.cos(angle) * radius * ratio,
    y: cy + Math.sin(angle) * radius * ratio,
  }
}

const axes = computed(() => {
  const count = props.areas.length || 1
  return props.areas.map((area, idx) => {
    const outer = point(idx, count, 1)
    const label = point(idx, count, 1.26)
    const effective = area.level ?? area.cfReferenceLevel ?? 0
    return { area, idx, outer, label, effective }
  })
})

const ringPolygons = computed(() => {
  const count = props.areas.length || 8
  return levels.map((lv) =>
    Array.from({ length: count }, (_, idx) => {
      const p = point(idx, count, lv / 5)
      return `${p.x.toFixed(1)},${p.y.toFixed(1)}`
    }).join(' '),
  )
})

const reviewPolygon = computed(() => {
  const count = props.areas.length
  if (!count) return ''
  return props.areas
    .map((area, idx) => {
      const val = area.level ?? 0
      const p = point(idx, count, Math.max(0.08, val / 5))
      return `${p.x.toFixed(1)},${p.y.toFixed(1)}`
    })
    .join(' ')
})

const cfPolygon = computed(() => {
  const count = props.areas.length
  if (!count) return ''
  return props.areas
    .map((area, idx) => {
      const val = area.cfReferenceLevel ?? area.level ?? 0
      const p = point(idx, count, Math.max(0.08, val / 5))
      return `${p.x.toFixed(1)},${p.y.toFixed(1)}`
    })
    .join(' ')
})

const hasReviewData = computed(() => props.areas.some((a) => a.level !== null))
const hasCfData = computed(() => props.areas.some((a) => a.cfReferenceLevel !== null || a.level !== null))
const activeArea = computed(() => (effectiveIdx.value !== null ? props.areas[effectiveIdx.value] : null))
</script>

<template>
  <div class="radar-wrap">
    <div class="radar-head">
      <div>
        <h3>八维算法能力雷达</h3>
        <p class="radar-sub">
          <template v-if="activeArea">
            <strong>{{ activeArea.name }}</strong> ·
            <template v-if="activeArea.level !== null">站内 Lv.{{ activeArea.level }}</template>
            <template v-else-if="activeArea.cfReferenceLevel !== null">CF 参考 Lv.{{ activeArea.cfReferenceLevel }}</template>
            <template v-else>待积累样本</template>
            · 复盘 {{ activeArea.independent }}/{{ activeArea.samples }} · CF AC {{ activeArea.codeforcesAccepted }}
          </template>
          <template v-else>悬停查看各领域定级，点击任意维度去题库强化练习</template>
        </p>
      </div>
      <div class="radar-legend">
        <span><i class="swatch review" />复盘掌握</span>
        <span><i class="swatch cf" />CF 参考</span>
      </div>
    </div>

    <div class="radar-stage">
      <svg :viewBox="`0 0 ${size} ${size}`" class="radar-svg" role="img" aria-label="八维算法能力雷达图">
        <polygon
          v-for="(pts, idx) in ringPolygons"
          :key="idx"
          :points="pts"
          class="radar-ring"
          :class="{ outer: idx === 4 }"
        />
        <line
          v-for="axis in axes"
          :key="'l-' + axis.area.name"
          :x1="cx"
          :y1="cy"
          :x2="axis.outer.x"
          :y2="axis.outer.y"
          class="radar-axis"
          :class="{ highlighted: effectiveIdx === axis.idx }"
        />
        <polygon v-if="hasCfData" :points="cfPolygon" class="radar-poly-cf" />
        <polygon v-if="hasReviewData" :points="reviewPolygon" class="radar-poly-review" />

        <g
          v-for="axis in axes"
          :key="'p-' + axis.area.name"
          class="radar-node"
          @mouseenter="activeIdx = axis.idx; emit('hover-area', axis.area.name)"
          @mouseleave="activeIdx = null; emit('hover-area', null)"
          @click="emit('select-area', axis.area.name)"
        >
          <circle
            v-if="axis.effective > 0 && effectiveIdx === axis.idx"
            :cx="point(axis.idx, areas.length, axis.effective / 5).x"
            :cy="point(axis.idx, areas.length, axis.effective / 5).y"
            r="10"
            class="dot-halo"
          />
          <circle
            v-if="axis.effective > 0"
            :cx="point(axis.idx, areas.length, axis.effective / 5).x"
            :cy="point(axis.idx, areas.length, axis.effective / 5).y"
            :r="effectiveIdx === axis.idx ? 5.5 : 4"
            :class="axis.area.level !== null ? 'dot-review' : 'dot-cf'"
          />
          <text
            :x="axis.label.x"
            :y="axis.label.y"
            text-anchor="middle"
            dominant-baseline="middle"
            class="radar-label"
            :class="{ highlighted: effectiveIdx === axis.idx }"
          >
            {{ axis.area.name }}
          </text>
        </g>
      </svg>
    </div>
  </div>
</template>

<style scoped>
.radar-wrap { display: grid; gap: 12px; }
.radar-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; flex-wrap: wrap; }
.radar-head h3 { font-size: 16.5px; font-weight: 650; color: var(--ink); }
.radar-sub { margin-top: 4px; font-size: 13.5px; color: var(--muted); min-height: 22px; }
.radar-sub strong { color: var(--ink); }
.radar-legend { display: flex; gap: 12px; font-size: 12.5px; color: var(--muted); }
.radar-legend span { display: inline-flex; align-items: center; gap: 6px; }
.swatch { width: 11px; height: 11px; border-radius: 3px; display: inline-block; }
.swatch.review { background: rgba(22, 163, 74, 0.24); border: 1.5px solid #16a34a; }
.swatch.cf { background: rgba(17, 24, 39, 0.06); border: 1.5px dashed #4b5563; }
.radar-stage { display: grid; place-items: center; }
.radar-svg { width: 100%; max-width: 330px; height: auto; overflow: visible; }
.radar-ring { fill: none; stroke: #e5e7eb; stroke-width: 1; }
.radar-ring.outer { stroke: #d1d5db; }
.radar-axis { stroke: #f3f4f6; stroke-width: 1; transition: stroke 0.14s ease; }
.radar-axis.highlighted { stroke: #86efac; stroke-width: 1.5; }
.radar-poly-cf { fill: rgba(17, 24, 39, 0.06); stroke: #4b5563; stroke-width: 1.5; stroke-dasharray: 4 3; }
.radar-poly-review { fill: rgba(22, 163, 74, 0.2); stroke: #16a34a; stroke-width: 2; }
.dot-halo { fill: rgba(22, 163, 74, 0.18); }
.dot-review { fill: #16a34a; stroke: #ffffff; stroke-width: 1.8; }
.dot-cf { fill: #4b5563; stroke: #ffffff; stroke-width: 1.8; }
.radar-node { cursor: pointer; }
.radar-label { font-size: 12.5px; fill: #4b5563; font-weight: 500; transition: fill 0.12s; }
.radar-label.highlighted { fill: #111827; font-weight: 700; }
</style>

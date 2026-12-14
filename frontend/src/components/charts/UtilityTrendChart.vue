<script setup lang="ts">
import { computed, ref } from 'vue'
import type { UtilityBucket } from '../../types'

const props = defineProps<{ trend: UtilityBucket[] }>()
const hovered = ref<UtilityBucket | null>(null)
const width = 440
const height = 148
const padX = 32
const padY = 20

const points = computed(() => {
  const list = props.trend || []
  if (!list.length) return []
  const step = list.length > 1 ? (width - padX * 2) / (list.length - 1) : 0
  return list.map((b, i) => {
    const x = list.length > 1 ? padX + i * step : width / 2
    const yRate = height - padY - b.independentRate * (height - padY * 2)
    const clampedU = Math.max(-0.5, Math.min(2.0, b.utility))
    const normU = (clampedU + 0.5) / 2.5
    const yUtil = height - padY - normU * (height - padY * 2)
    return { x, yRate, yUtil, bucket: b }
  })
})

const rateLine = computed(() => points.value.map((p) => `${p.x.toFixed(1)},${p.yRate.toFixed(1)}`).join(' '))
const utilLine = computed(() => points.value.map((p) => `${p.x.toFixed(1)},${p.yUtil.toFixed(1)}`).join(' '))
const rateArea = computed(() => {
  if (points.value.length < 2) return ''
  const first = points.value[0]
  const last = points.value[points.value.length - 1]
  return `${first.x},${height - padY} ${rateLine.value} ${last.x},${height - padY}`
})

function shortWeek(weekStart: string) {
  return weekStart.slice(5).replace('-', '/')
}
</script>

<template>
  <div class="trend-wrap">
    <div class="trend-meta">
      <span v-if="hovered">
        <strong class="mono">{{ hovered.weekStart }}</strong> · 独立率 <strong class="mono">{{ Math.round(hovered.independentRate * 100) }}%</strong> · 周均效用 <strong class="mono">{{ hovered.utility >= 0 ? '+' : '' }}{{ hovered.utility.toFixed(2) }}</strong>（{{ hovered.samples }} 题）
      </span>
      <span v-else>周独立完成率（绿实线）与周均训练效用（黑虚线）</span>
    </div>
    <svg :viewBox="`0 0 ${width} ${height}`" class="trend-svg" role="img" aria-label="周训练进度趋势图">
      <line :x1="padX" :y1="padY" :x2="width - padX" :y2="padY" class="grid-line" />
      <line :x1="padX" :y1="height / 2" :x2="width - padX" :y2="height / 2" class="grid-line" />
      <line :x1="padX" :y1="height - padY" :x2="width - padX" :y2="height - padY" class="grid-line base" />
      <polygon v-if="rateArea" :points="rateArea" class="area-rate" />
      <polyline v-if="points.length >= 2" :points="utilLine" class="line-util" />
      <polyline v-if="points.length >= 2" :points="rateLine" class="line-rate" />
      <g
        v-for="p in points"
        :key="p.bucket.weekStart"
        class="trend-point"
        @mouseenter="hovered = p.bucket"
        @mouseleave="hovered = null"
      >
        <circle :cx="p.x" :cy="p.yUtil" :r="hovered?.weekStart === p.bucket.weekStart ? 5 : 3.5" class="pt-util" />
        <circle :cx="p.x" :cy="p.yRate" :r="hovered?.weekStart === p.bucket.weekStart ? 6 : 4.5" class="pt-rate" />
        <text :x="p.x" :y="height - 4" text-anchor="middle" class="x-label">{{ shortWeek(p.bucket.weekStart) }}</text>
      </g>
    </svg>
  </div>
</template>

<style scoped>
.trend-wrap { display: grid; gap: 10px; }
.trend-meta { font-size: 13px; color: var(--muted); min-height: 20px; }
.trend-meta strong { color: var(--ink); }
.trend-svg { width: 100%; height: auto; max-height: 168px; }
.grid-line { stroke: #f3f4f6; stroke-width: 1; }
.grid-line.base { stroke: #d1d5db; }
.area-rate { fill: rgba(22, 163, 74, 0.1); }
.line-rate { fill: none; stroke: #16a34a; stroke-width: 2.2; stroke-linecap: round; stroke-linejoin: round; }
.line-util { fill: none; stroke: #111827; stroke-width: 1.6; stroke-dasharray: 4 3; }
.pt-rate { fill: #16a34a; stroke: #ffffff; stroke-width: 1.8; cursor: pointer; }
.pt-util { fill: #111827; stroke: #ffffff; stroke-width: 1.5; cursor: pointer; }
.x-label { font-size: 11px; fill: #6b7280; }
</style>

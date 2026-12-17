<script setup lang="ts">
import { computed, ref } from 'vue'
import { Flame, CalendarCheck2, X } from 'lucide-vue-next'
import type { ActivityDay } from '../../types'

const props = defineProps<{
  days: ActivityDay[]
  streak?: number
  activeDays?: number
  borderless?: boolean
}>()

const range = ref<'week' | 'half' | 'year'>('week')
const pinned = ref<ActivityDay | null>(null)
const tooltip = ref<{ day: ActivityDay; x: number; y: number } | null>(null)
const stageRef = ref<HTMLElement | null>(null)

const visibleDays = computed(() => {
  const list = props.days || []
  if (range.value === 'week') return list.slice(-7)
  if (range.value === 'half' && list.length > 182) {
    return list.slice(list.length - 182)
  }
  return list
})

const weeks = computed(() => {
  const list = visibleDays.value
  const cols: ActivityDay[][] = []
  for (let i = 0; i < list.length; i += 7) {
    cols.push(list.slice(i, i + 7))
  }
  return cols
})

const rangeActions = computed(() =>
  visibleDays.value.reduce((sum, d) => sum + d.cfSubmissions + d.reviews, 0),
)
const rangeAc = computed(() =>
  visibleDays.value.reduce((sum, d) => sum + d.cfAccepted, 0),
)
const rangeActiveDays = computed(() =>
  visibleDays.value.filter((d) => d.cfSubmissions > 0 || d.reviews > 0).length,
)

function weekday(day: ActivityDay) {
  return '日一二三四五六'[new Date(day.date + 'T00:00:00Z').getUTCDay()]
}

function level(day: ActivityDay): number {
  const score = day.cfAccepted * 2 + (day.cfSubmissions - day.cfAccepted) + day.reviews * 2
  if (score <= 0) return 0
  if (score <= 2) return 1
  if (score <= 4) return 2
  if (score <= 7) return 3
  return 4
}

function monthTag(col: ActivityDay[], idx: number): string {
  if (!col.length) return ''
  const month = Number(col[0].date.slice(5, 7))
  if (idx === 0) return `${month}月`
  const prevMonth = Number(weeks.value[idx - 1][0].date.slice(5, 7))
  return month !== prevMonth ? `${month}月` : ''
}

function showTooltip(day: ActivityDay, event: MouseEvent | FocusEvent) {
  const stage = stageRef.value
  const el = event.currentTarget as HTMLElement | null
  if (!stage || !el) return
  const stageRect = stage.getBoundingClientRect()
  const cellRect = el.getBoundingClientRect()
  const rawX = cellRect.left - stageRect.left + cellRect.width / 2
  const clampedX = Math.max(138, Math.min(stageRect.width - 138, rawX))
  const y = cellRect.top - stageRect.top - 10
  tooltip.value = { day, x: clampedX, y }
}

function hideTooltip() {
  tooltip.value = null
}

function togglePin(day: ActivityDay) {
  pinned.value = pinned.value?.date === day.date ? null : day
}
</script>

<template>
  <section class="heatmap-card" :class="borderless ? 'is-borderless' : 'panel'">
    <slot name="summary" />

    <div class="heatmap-head">
      <div>
        <h3>训练活跃热力图</h3>
        <p class="heatmap-sub">
          {{ range === 'week' ? '近 7 天' : range === 'half' ? '近半年（26 周）' : '近一年（52 周）' }}累计
          <strong class="mono">{{ rangeActions }}</strong> 次提交与复盘，
          <strong class="mono">{{ rangeAc }}</strong> 次 AC，活跃
          <strong class="mono">{{ rangeActiveDays }}</strong> 天
        </p>
      </div>
      <div class="heatmap-controls">
        <div v-if="!borderless" class="heatmap-pills mono">
          <span class="hm-pill"><Flame :size="14" class="flame-ic" />连击 <strong>{{ streak ?? 0 }}</strong> 天</span>
          <span class="hm-pill"><CalendarCheck2 :size="14" class="cal-ic" />近 90 天活跃 <strong>{{ activeDays ?? 0 }}</strong> 天</span>
        </div>
        <div class="range-switch" role="tablist" aria-label="热力图时间范围">
          <button type="button" role="tab" :aria-selected="range === 'week'" :class="{active: range === 'week'}"
            @click="range = 'week'; pinned = null">近 7 天</button>
          <button
            type="button"
            role="tab"
            :aria-selected="range === 'half'"
            :class="{ active: range === 'half' }"
            @click="range = 'half'; pinned = null"
          >
            近半年
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="range === 'year'"
            :class="{ active: range === 'year' }"
            @click="range = 'year'; pinned = null"
          >
            近一年
          </button>
        </div>
      </div>
    </div>

    <div v-if="weeks.length" ref="stageRef" class="heatmap-stage" @mouseleave="hideTooltip">
      <div
        v-if="tooltip"
        class="floating-tip"
        :style="{ left: tooltip.x + 'px', top: tooltip.y + 'px' }"
        role="tooltip"
      >
        <strong class="mono">{{ tooltip.day.date }}</strong>
        <span>
          CF {{ tooltip.day.cfSubmissions }} 提交（AC {{ tooltip.day.cfAccepted }}） · 复盘 {{ tooltip.day.reviews }}
        </span>
      </div>

      <div v-if="range === 'week'" class="heatmap-short">
        <button v-for="day in visibleDays" :key="day.date" type="button" :aria-pressed="pinned?.date === day.date"
          :aria-label="day.date + '，提交 ' + day.cfSubmissions + ' 次，通过 ' + day.cfAccepted + ' 次，复盘 ' + day.reviews + ' 次'"
          @click="togglePin(day)">
          <span>周{{ weekday(day) }}</span><i class="heatmap-cell" :class="'lv-' + level(day)" />
          <b>{{ day.cfSubmissions + day.reviews }}</b>
        </button>
      </div>
      <div v-else class="heatmap-scroll">
        <div class="heatmap-body" :class="{ yearly: range === 'year' }">
          <div class="weekday-axis" aria-hidden="true">
            <span v-for="(day, idx) in weeks[0]" :key="day.date">{{ idx % 2 ? '' : weekday(day) }}</span>
          </div>
          <div class="heatmap-matrix">
            <div
              class="heatmap-months"
              :style="{ gridTemplateColumns: `repeat(${weeks.length}, minmax(${range === 'half' ? '15px' : '11px'}, 1fr))` }"
            >
              <span v-for="(col, idx) in weeks" :key="idx">{{ monthTag(col, idx) }}</span>
            </div>
            <div
              class="heatmap-grid"
              :style="{ gridTemplateColumns: `repeat(${weeks.length}, minmax(${range === 'half' ? '15px' : '11px'}, 1fr))` }"
              role="img"
              aria-label="训练活跃热力图"
            >
              <div v-for="(col, cIdx) in weeks" :key="cIdx" class="heatmap-col">
                <button
                  v-for="day in col"
                  :key="day.date"
                  type="button"
                  class="heatmap-cell"
                  :class="['lv-' + level(day), { pinned: pinned?.date === day.date }]"
                  :aria-label="`${day.date}：CF 提交 ${day.cfSubmissions}，AC ${day.cfAccepted}，复盘 ${day.reviews}`"
                  @mouseenter="showTooltip(day, $event)"
                  @focus="showTooltip(day, $event)"
                  @blur="hideTooltip"
                  @click="togglePin(day)"
                />
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
    <div v-else class="heatmap-empty">同步 Codeforces 或记录复盘后，这里会生成训练活跃矩阵。</div>

    <div v-if="pinned" class="pinned-bar">
      <div class="pinned-info">
        <span class="pinned-date mono">{{ pinned.date }}</span>
        <span>
          CF 提交 <strong class="mono">{{ pinned.cfSubmissions }}</strong> 次 ·
          通过 <strong class="mono ac-num">{{ pinned.cfAccepted }}</strong> 次 ·
          站内复盘 <strong class="mono">{{ pinned.reviews }}</strong> 条
        </span>
      </div>
      <button type="button" class="pinned-close" aria-label="关闭日期详情" @click="pinned = null">
        <X :size="14" />
      </button>
    </div>

    <div class="heatmap-foot">
      <span>{{ range === 'week' ? '数字为每日提交与复盘次数，点击查看详情' : '悬停查看提交与复盘，点击固定明细' }}</span>
      <div class="heatmap-legend">
        <span>少</span>
        <i class="heatmap-cell lv-0" />
        <i class="heatmap-cell lv-1" />
        <i class="heatmap-cell lv-2" />
        <i class="heatmap-cell lv-3" />
        <i class="heatmap-cell lv-4" />
        <span>多</span>
      </div>
    </div>
  </section>
</template>

<style scoped>
.heatmap-card {
  padding: 18px 22px 16px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 13px;
  min-width: 0;
  max-width: 100%;
}
.heatmap-card.is-borderless {
  padding: 0;
  background: transparent;
  border: 0;
  box-shadow: none;
  gap: 10px;
}
.heatmap-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.heatmap-head h3 {
  font-size: 16.5px;
  font-weight: 650;
  color: var(--ink);
}
.heatmap-sub {
  margin-top: 3px;
  font-size: 13px;
  color: var(--muted);
}
.heatmap-sub strong {
  color: var(--ink);
  font-weight: 650;
}
.heatmap-controls {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.heatmap-pills {
  display: inline-flex;
  align-items: center;
  gap: 7px;
}
.hm-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border-radius: 7px;
  background: var(--surface-subtle);
  border: 1px solid var(--border);
  font-size: 12.5px;
  color: var(--ink-soft);
}
.hm-pill strong {
  color: var(--ink);
  font-weight: 700;
}
.flame-ic { color: #16a34a; }
.cal-ic { color: var(--ink-soft); }
.range-switch {
  display: inline-flex;
  padding: 3px;
  border-radius: 8px;
  background: var(--bg);
  gap: 2px;
}
.range-switch button {
  padding: 4px 10px;
  border-radius: 6px;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--muted);
}
.range-switch button:hover { color: var(--ink); }
.range-switch button.active {
  background: var(--surface);
  color: var(--ink);
  font-weight: 650;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}

.heatmap-stage {
  position: relative;
}
.floating-tip {
  position: absolute;
  transform: translate(-50%, -100%);
  z-index: 20;
  pointer-events: none;
  background: #111827;
  color: #f9fafb;
  padding: 7px 11px;
  border-radius: 8px;
  font-size: 12.5px;
  white-space: nowrap;
  box-shadow: 0 10px 24px rgba(15, 23, 42, 0.28);
  display: flex;
  align-items: center;
  gap: 8px;
}
.floating-tip::after {
  content: '';
  position: absolute;
  left: 50%;
  top: 100%;
  transform: translateX(-50%);
  border: 5px solid transparent;
  border-top-color: #111827;
}
.floating-tip strong { color: #86efac; }

.heatmap-scroll {
  overflow-x: auto;
  overflow-y: hidden;
  padding: 6px 8px;
  min-width: 0;
  max-width: 100%;
}
.heatmap-body {
  display: flex;
  align-items: flex-end;
  gap: 9px;
  min-width: 500px;
}
.heatmap-body.yearly {
  min-width: 720px;
}
.weekday-axis {
  display: grid;
  grid-template-rows: repeat(7, 1fr);
  gap: 4px;
  font-size: 11.5px;
  color: var(--muted);
  align-items: center;
  align-self: stretch;
  padding-top: 21px;
}
.heatmap-matrix {
  flex: 1;
  display: grid;
  gap: 5px;
}
.heatmap-months {
  display: grid;
  gap: 4px;
  font-size: 11.5px;
  color: var(--muted);
  height: 16px;
  line-height: 16px;
}
.heatmap-months span {
  white-space: nowrap;
  overflow: visible;
}
.heatmap-grid {
  display: grid;
  gap: 4px;
}
.heatmap-body.yearly .heatmap-grid,
.heatmap-body.yearly .heatmap-col,
.heatmap-body.yearly .heatmap-months,
.heatmap-body.yearly .weekday-axis {
  gap: 3px;
}
.heatmap-col {
  display: grid;
  grid-template-rows: repeat(7, auto);
  gap: 4px;
}
.heatmap-cell {
  width: 100%;
  aspect-ratio: 1;
  border-radius: 3.5px;
  padding: 0;
  border: 1px solid rgba(27, 31, 36, 0.07);
  transition: transform 0.12s cubic-bezier(0.2, 0.8, 0.2, 1), box-shadow 0.12s ease;
}
button.heatmap-cell:hover,
button.heatmap-cell:focus-visible {
  transform: scale(1.32);
  z-index: 2;
  position: relative;
  box-shadow: 0 0 0 2px #0f172a;
}
button.heatmap-cell.pinned {
  box-shadow: 0 0 0 2px #111827, 0 0 0 4px rgba(22, 163, 74, 0.35);
  z-index: 2;
  position: relative;
}
/* 传统 GitHub / AtCoder Problems 经典绿 */
.lv-0 { background: #ebedf0; }
.lv-1 { background: #9be9a8; }
.lv-2 { background: #40c463; }
.lv-3 { background: #30a14e; }
.lv-4 { background: #216e39; }

.pinned-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 9px 13px;
  border-radius: 9px;
  background: #16a34a12;
  border: 1px solid #16a34a55;
  font-size: 13px;
  color: var(--ink-soft);
}
.pinned-info {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.pinned-date {
  font-weight: 700;
  padding: 2px 8px;
  border-radius: 5px;
  background: #ffffff;
  border: 1px solid #bbf7d0;
  color: #166534;
}
.ac-num { color: var(--ink); }
.pinned-close {
  width: 24px;
  height: 24px;
  border-radius: 6px;
  display: grid;
  place-items: center;
  color: var(--ink-soft);
}
.pinned-close:hover { background: rgba(22, 163, 74, 0.12); }

.heatmap-empty {
  font-size: 13.5px;
  color: var(--muted);
  padding: 16px 0;
}
.heatmap-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  font-size: 12.5px;
  color: var(--muted);
  flex-wrap: wrap;
}
.heatmap-legend {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.heatmap-legend .heatmap-cell {
  width: 12px;
  height: 12px;
  display: inline-block;
  border-radius: 3px;
}
.heatmap-short {display:grid; grid-template-columns:repeat(7,minmax(0,1fr));gap:6px;}
.heatmap-short button {display:grid;justify-items:center;gap:7px;padding:9px 0;background:var(--bg);border-radius:10px;border:1px solid transparent;color:var(--ink-soft);font-size:12px;}
.heatmap-short button:hover,.heatmap-short button[aria-pressed=true] {border-color:#139672;}
.heatmap-short i {width:72%;height:7px;min-height:0;aspect-ratio:auto;}
.heatmap-controls,.heatmap-foot,.heatmap-head {flex-wrap:wrap;}
.heatmap-head > * {min-width:0;}
@media(max-width:480px){.heatmap-short{gap:3px;}.heatmap-short button{font-size:11px;}}
</style>

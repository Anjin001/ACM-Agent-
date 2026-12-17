<script setup lang="ts">
import { computed, ref } from 'vue'
import type { AreaDifficultyRow, DifficultyCell } from '../../types'
import { cfRank } from '../../utils/cf'

const props = defineProps<{ rows: AreaDifficultyRow[]; highlightedArea?: string | null }>()
const emit = defineEmits<{
  'drill-down': [payload: { area: string; minRating: number; maxRating: number; completion: string }]
  'hover-area': [areaName: string | null]
}>()

const stageRef = ref<HTMLElement | null>(null)
const tooltip = ref<{ area: string; cell: DifficultyCell; x: number; y: number } | null>(null)

const headers = computed(() =>
  props.rows.length ? props.rows[0].cells.map((c) => ({ band: c.band, minRating: c.minRating })) : [],
)

function bandBounds(cell: DifficultyCell): { minRating: number; maxRating: number } {
  if (cell.minRating <= 800) return { minRating: 800, maxRating: 1100 }
  if (cell.minRating >= 2200) return { minRating: 2200, maxRating: 0 }
  return { minRating: cell.minRating, maxRating: cell.minRating + 100 }
}

const modes = { solved:'全部通过', independent:'独立完成', assisted:'借助提示或题解', unverified:'独立性待确认' }
const mode = ref<keyof typeof modes>('solved')
function count(cell: DifficultyCell): number {
  return mode.value === 'unverified' ? cell.solved - cell.independent - cell.assisted : cell[mode.value]
}
function cellLevel(cell: DifficultyCell): string {
  if (cell.solved === 0) return cell.attempted > 0 ? 'lv-tried' : 'lv-0'
  const n = count(cell)
  if (n === 0) return 'lv-0'
  if (n === 1) return 'lv-1'
  if (n <= 3) return 'lv-2'
  if (n <= 6) return 'lv-3'
  return 'lv-4'
}

function showTip(area: string, cell: DifficultyCell, event: MouseEvent | FocusEvent) {
  const stage = stageRef.value
  const el = event.currentTarget as HTMLElement | null
  if (!stage || !el) return
  const sRect = stage.getBoundingClientRect()
  const cRect = el.getBoundingClientRect()
  const rawX = cRect.left - sRect.left + cRect.width / 2
  const clampedX = Math.max(130, Math.min(sRect.width - 130, rawX))
  tooltip.value = { area, cell, x: clampedX, y: cRect.top - sRect.top - 8 }
}

function hideTip() {
  tooltip.value = null
}

function clickCell(area: string, cell: DifficultyCell) {
  const { minRating, maxRating } = bandBounds(cell)
  emit('drill-down', { area, minRating, maxRating,
    completion: count(cell) ? mode.value : cell.attempted && !cell.solved ? 'attempted' : 'unsolved' })
}
</script>

<template>
  <section class="panel matrix-panel">
    <div class="matrix-head">
      <div>
        <h2>领域 × CF 难度覆盖</h2>
        <p class="matrix-sub">
          颜色越深表示题数越多。点击数字查看对应题目，点击空格找同领域、同分段的练习。
        </p>
      </div>
      <div class="matrix-legend">
        <span><i class="swatch lv-tried" />尝试未过</span>
        <span><i class="swatch lv-1" />1 题</span>
        <span><i class="swatch lv-2" />2–3</span>
        <span><i class="swatch lv-3" />4–6</span>
        <span><i class="swatch lv-4" />7+</span>
      </div>
    </div>

    <nav class="review-filters" aria-label="查看不同完成方式">
      <button v-for="(label, key) in modes" :key="key" type="button" :aria-pressed="key === mode"
        :class="{chosen: mode === key}" @click="mode = key">{{ label }}</button>
    </nav>
    <div v-if="rows.length" ref="stageRef" class="matrix-stage" @mouseleave="hideTip">
      <div
        v-if="tooltip"
        class="matrix-tip"
        :style="{ left: tooltip.x + 'px', top: tooltip.y + 'px' }"
        role="tooltip"
      >
        <div>
          <strong>{{ tooltip.area }}</strong>
          <span class="mono tip-band">{{ tooltip.cell.band }}</span>
        </div>
        <div class="tip-stats">
          已过 <strong class="mono">{{ tooltip.cell.solved }}</strong> / 尝试 <strong class="mono">{{ tooltip.cell.attempted }}</strong>
          <div>独立 {{ tooltip.cell.independent }} · 借助提示或题解 {{ tooltip.cell.assisted }}</div>
          <div>独立性待确认 {{ tooltip.cell.solved - tooltip.cell.independent - tooltip.cell.assisted }}</div>
        </div>
      </div>

      <div class="matrix-scroll">
        <table class="matrix-table">
          <thead>
            <tr>
              <th class="col-area">算法领域</th>
              <th
                v-for="h in headers"
                :key="h.band"
                class="col-band mono"
                :style="{ borderTopColor: cfRank(h.minRating).color }"
              >
                {{ h.band }}
              </th>
              <th class="col-total mono">合计</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="row in rows"
              :key="row.area"
              :class="{ 'row-highlighted': highlightedArea === row.area }"
              @mouseenter="emit('hover-area', row.area)"
              @mouseleave="emit('hover-area', null)"
            >
              <td class="col-area">{{ row.area }}</td>
              <td v-for="cell in row.cells" :key="cell.band" class="matrix-cell-td">
                <button
                  type="button"
                  class="matrix-cell mono"
                  :class="cellLevel(cell)"
                  :aria-label="`${row.area} ${cell.band}：通过 ${cell.solved} 题，独立 ${cell.independent} 题，借助提示或题解 ${cell.assisted} 题，尝试 ${cell.attempted} 题，点击筛选练习题`"
                  @mouseenter="showTip(row.area, cell, $event)"
                  @focus="showTip(row.area, cell, $event)"
                  @blur="hideTip"
                  @click="clickCell(row.area, cell)"
                >
                  <template v-if="cell.solved > 0">{{ count(cell) || '·' }}</template>
                  <template v-else-if="cell.attempted > 0">0/{{ cell.attempted }}</template>
                  <template v-else>·</template>
                </button>
              </td>
              <td class="col-total mono">{{ row.cells.reduce((n,c) => n+count(c),0) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
    <div v-else class="matrix-empty">同步 CF 提交或记录复盘后，这里会显示各领域的难度覆盖。</div>
  </section>
</template>

<style scoped>
.matrix-panel {
  padding: 20px 24px;
  display: grid;
  gap: 16px;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
}
.matrix-panel > * { min-width: 0; }
.matrix-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 14px;
  flex-wrap: wrap;
}
.matrix-head > div { min-width: 0; }
.matrix-head h2 {
  font-size: 17px;
  font-weight: 650;
  color: var(--ink);
}
.matrix-sub {
  margin-top: 4px;
  font-size: 13.5px;
  color: var(--muted);
}
.matrix-legend {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 12px;
  font-size: 12.5px;
  color: var(--muted);
}
.matrix-legend span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.swatch {
  width: 13px;
  height: 13px;
  border-radius: 3px;
  display: inline-block;
  border: 1px solid rgba(0, 0, 0, 0.08);
}
.matrix-stage { position: relative; }
.matrix-tip {
  position: absolute;
  transform: translate(-50%, -100%);
  z-index: 20;
  pointer-events: none;
  background: #111827;
  color: #f9fafb;
  padding: 8px 12px;
  border-radius: 9px;
  font-size: 12.5px;
  white-space: nowrap;
  box-shadow: 0 12px 28px rgba(15, 23, 42, 0.28);
  display: grid;
  gap: 2px;
}
.matrix-tip::after {
  content: '';
  position: absolute;
  left: 50%;
  top: 100%;
  transform: translateX(-50%);
  border: 5px solid transparent;
  border-top-color: #111827;
}
.tip-band { margin-left: 7px; color: #86efac; font-weight: 600; }
.tip-stats { color: #d1d5db; }
.tip-stats strong { color: #ffffff; }
.tip-stats em { font-style: normal; color: #86efac; margin-left: 4px; }
.matrix-scroll { overflow-x: auto; padding: 2px 0; }
.matrix-table { width: 100%; border-collapse: separate; border-spacing: 5px; }
.matrix-table th {
  padding: 9px 8px;
  font-size: 13px;
  font-weight: 700;
  color: var(--ink-soft);
  text-align: center;
  border: 0;
  border-top: 3px solid transparent;
  background: #f9fafb;
  border-radius: 4px 4px 0 0;
}
.matrix-table th.col-area { text-align: left; padding-left: 10px; border-top-color: transparent; background: transparent; width: 130px; }
.matrix-table th.col-total { width: 64px; background: transparent; }
.matrix-table td { padding: 0; border: 0; }
.matrix-table td.col-area { font-size: 14px; font-weight: 600; color: var(--ink); padding: 6px 10px; white-space: nowrap; }
.matrix-table td.col-total { text-align: center; font-size: 14px; font-weight: 700; color: var(--ink-soft); }
.matrix-table tbody tr.row-highlighted td.col-area {
  color: #16a34a;
  background: rgba(22, 163, 74, 0.08);
  border-radius: 7px;
}
.matrix-table tbody tr.row-highlighted td.col-total {
  color: #16a34a;
}
.matrix-cell {
  width: 100%;
  height: 38px;
  border-radius: 6px;
  display: grid;
  place-items: center;
  font-size: 13.5px;
  font-weight: 700;
  cursor: pointer;
  border: 1px solid rgba(0, 0, 0, 0.06);
  transition: transform 0.12s cubic-bezier(0.2, 0.8, 0.2, 1), box-shadow 0.12s ease;
}
.matrix-cell:hover,
.matrix-cell:focus-visible {
  transform: scale(1.06);
  position: relative;
  z-index: 2;
  box-shadow: 0 0 0 2px #111827, 0 4px 12px rgba(15, 23, 42, 0.12);
}
.lv-0 { background: #f3f4f6; color: #64748b; font-weight: 500; }
.lv-0:hover { background: #e5e7eb; color: #6b7280; }
.lv-tried { background: #fffbeb; color: #b45309; border-color: #fcd34d; font-size: 12.5px; }
.lv-1 { background: #dcfce7; color: #166534; }
.lv-2 { background: #86efac; color: #14532d; }
.lv-3 { background: #40c463; color: #062f19; }
.lv-4 { background: #216e39; color: #ffffff; }
.matrix-empty { font-size: 13.5px; color: var(--muted); padding: 16px 0; }
.matrix-stage,.matrix-scroll {min-width:0;}
.matrix-sub {line-height:1.6;}
.tip-stats {display:block;line-height:1.6;}
@media(max-width:580px){.matrix-panel{padding:15px;}}
</style>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { Download, FileText, Printer, Sparkles, TrendingUp } from 'lucide-vue-next'
import { api } from '../api'
import { useCoachStore } from '../stores/coach'
import type { GrowthReport } from '../types'

const store = useCoachStore()
const period = ref<'weekly' | 'monthly'>('weekly')
const report = ref<GrowthReport | null>(null)
const loading = ref(false)

async function loadReport() {
  loading.value = true
  try {
    report.value = await api<GrowthReport>(`/reports/growth?period=${period.value}`)
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '成长报告加载失败', true)
  } finally {
    loading.value = false
  }
}

function downloadMarkdown() {
  if (!report.value) return
  const blob = new Blob([report.value.markdown], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `循练-${period.value === 'weekly' ? '周报' : '月报'}-${report.value.learnerName}.md`
  a.click()
  URL.revokeObjectURL(url)
}

function printPdf() {
  window.print()
}

const radarGeometry = computed(() => {
  const items = report.value?.topicRadar || []
  const cx = 140
  const cy = 130
  const r = 95
  if (!items.length) return { polygon: '', axes: [] }
  const count = items.length
  const axes = items.map((item, i) => {
    const angle = (Math.PI * 2 * i) / count - Math.PI / 2
    const val = Math.max(0.15, ((item.level ?? 0) / 5) || item.independentRate * 0.7)
    return {
      label: item.area,
      x2: cx + Math.cos(angle) * r,
      y2: cy + Math.sin(angle) * r,
      lx: cx + Math.cos(angle) * (r + 22),
      ly: cy + Math.sin(angle) * (r + 16),
      px: cx + Math.cos(angle) * r * val,
      py: cy + Math.sin(angle) * r * val,
    }
  })
  const polygon = axes.map((a) => `${a.px.toFixed(1)},${a.py.toFixed(1)}`).join(' ')
  return { polygon, axes }
})

watch(period, () => {
  void loadReport()
})

watch(
  () => store.state?.username,
  () => {
    void loadReport()
  },
)

onMounted(() => {
  void loadReport()
})
</script>

<template>
  <div class="page-heading no-print">
    <div>
      <h1>成长报告与导出。</h1>
      <p>汇总效用趋势、多平台题量、专题雷达与复盘重点，支持一键下载 Markdown 或打印 PDF。</p>
    </div>
    <div class="heading-actions">
      <div class="mode-switch">
        <button :class="{ active: period === 'weekly' }" @click="period = 'weekly'">周报 (7 天)</button>
        <button :class="{ active: period === 'monthly' }" @click="period = 'monthly'">月报 (30 天)</button>
      </div>
      <button class="button outline" :disabled="!report" @click="downloadMarkdown">
        <Download :size="15" />导出 Markdown
      </button>
      <button class="button primary" :disabled="!report" @click="printPdf">
        <Printer :size="15" />打印 / 存为 PDF
      </button>
    </div>
  </div>

  <div v-if="loading && !report" class="empty-state">正在汇总训练数据…</div>

  <article v-else-if="report" class="report-sheet panel">
    <header class="sheet-head">
      <div>
        <span class="quiet-badge">{{ report.period === 'weekly' ? '每周训练成长报告' : '月度训练成长报告' }}</span>
        <h2>{{ report.learnerName }} · ACM 能力成长档案</h2>
        <p class="muted small-text">生成时间：{{ store.formatDate(report.generatedAt) }}</p>
      </div>
      <div class="sheet-level mono">
        <small>当前训练等级</small>
        <strong>CF {{ report.trainingLevel }}</strong>
      </div>
    </header>

    <section class="report-kpis">
      <div>
        <small>周期完成复盘</small>
        <strong class="mono">{{ report.solvedCount }} 题</strong>
      </div>
      <div>
        <small>累计投入时间</small>
        <strong class="mono">{{ report.trainedMinutes }} 分钟</strong>
      </div>
      <div>
        <small>独立完成率</small>
        <strong class="mono">{{ Math.round(report.independentRate * 100) }}%</strong>
      </div>
      <div>
        <small>效用变化 (TUS)</small>
        <strong class="mono">{{ report.utilityDelta >= 0 ? '+' : '' }}{{ report.utilityDelta.toFixed(2) }}</strong>
      </div>
      <div>
        <small>多平台累计 AC</small>
        <strong class="mono">CF {{ report.cfSolvedTotal }} / AC {{ report.atcoderSolvedTotal }}</strong>
      </div>
    </section>

    <div class="report-visuals">
      <section class="sub-box">
        <h3><TrendingUp :size="15" />能力大类雷达</h3>
        <svg viewBox="0 0 280 260" class="radar-svg" role="img" aria-label="能力大类雷达图">
          <circle cx="140" cy="130" r="95" fill="none" stroke="#dce4f0" />
          <circle cx="140" cy="130" r="63" fill="none" stroke="#e8eef7" />
          <circle cx="140" cy="130" r="32" fill="none" stroke="#eef2f8" />
          <line
            v-for="axis in radarGeometry.axes"
            :key="axis.label"
            x1="140"
            y1="130"
            :x2="axis.x2"
            :y2="axis.y2"
            stroke="#dce4f0"
          />
          <polygon
            v-if="radarGeometry.polygon"
            :points="radarGeometry.polygon"
            fill="rgba(35, 80, 210, 0.18)"
            stroke="#2350d2"
            stroke-width="2"
          />
          <text
            v-for="axis in radarGeometry.axes"
            :key="`lbl-${axis.label}`"
            :x="axis.lx"
            :y="axis.ly"
            text-anchor="middle"
            font-size="10.5"
            fill="#4b5a73"
          >
            {{ axis.label.slice(0, 4) }}
          </text>
        </svg>
      </section>

      <section class="sub-box">
        <h3><Sparkles :size="15" />教练阶段评语</h3>
        <p class="coach-narrative">{{ report.coachSummary }}</p>
        <div class="two-lists">
          <div>
            <h4>本周期亮点</h4>
            <ul>
              <li v-for="h in report.highlights" :key="h">{{ h }}</li>
            </ul>
          </div>
          <div>
            <h4>下阶段重点</h4>
            <ul>
              <li v-for="n in report.nextFocus" :key="n">{{ n }}</li>
            </ul>
          </div>
        </div>
      </section>
    </div>

    <details class="md-preview no-print">
      <summary><FileText :size="15" />预览导出的 Markdown 文本</summary>
      <pre class="mono">{{ report.markdown }}</pre>
    </details>
  </article>
</template>

<style scoped>
.mode-switch {
  display: inline-flex;
  background: #e9eef7;
  padding: 3px;
  border-radius: 10px;
}
.mode-switch button {
  padding: 7px 13px;
  border-radius: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-muted);
}
.mode-switch button.active {
  background: #fff;
  color: var(--cobalt);
}
.report-sheet {
  padding: 26px 28px;
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.sheet-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  border-bottom: 1px solid var(--line);
  padding-bottom: 16px;
}
.sheet-level {
  text-align: right;
}
.sheet-level strong {
  display: block;
  font-size: 24px;
  color: var(--cobalt);
}
.report-kpis {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
}
.report-kpis > div {
  padding: 12px 14px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
}
.report-kpis small {
  display: block;
  color: var(--ink-muted);
  margin-bottom: 4px;
  font-size: 12px;
}
.report-kpis strong {
  font-size: 18px;
}
.report-visuals {
  display: grid;
  grid-template-columns: 310px minmax(0, 1fr);
  gap: 18px;
}
.sub-box {
  padding: 16px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
}
.sub-box h3 {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 15px;
  margin-bottom: 10px;
}
.radar-svg {
  width: 100%;
  max-width: 280px;
  display: block;
  margin: 0 auto;
}
.coach-narrative {
  white-space: pre-wrap;
  line-height: 1.75;
  margin-bottom: 14px;
}
.two-lists {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}
.two-lists h4 {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--cobalt);
}
.two-lists ul {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.7;
}
.md-preview summary {
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
  color: var(--cobalt);
}
.md-preview pre {
  margin-top: 10px;
  padding: 14px;
  border-radius: 9px;
  background: #101726;
  color: #e5edf9;
  font-size: 12px;
  max-height: 320px;
  overflow: auto;
  white-space: pre-wrap;
}
@media (max-width: 980px) {
  .report-kpis {
    grid-template-columns: repeat(2, 1fr);
  }
  .report-visuals,
  .two-lists {
    grid-template-columns: 1fr;
  }
}
</style>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { AlertTriangle, CheckCircle2, ChevronDown, ChevronRight, RefreshCw, TrendingDown, TrendingUp } from 'lucide-vue-next'
import AbilityRadarChart from './charts/AbilityRadarChart.vue'
import RatingDistributionChart from './charts/RatingDistributionChart.vue'
import UtilityTrendChart from './charts/UtilityTrendChart.vue'
import AreaDifficultyMatrix from './charts/AreaDifficultyMatrix.vue'
import type { ProfileModel } from '../types'
import { cfRank } from '../utils/cf'

const props = defineProps<{
  model: ProfileModel | null
  loading: boolean
  error: string
  demo: boolean

}>()
const emit = defineEmits<{
  refresh: []
  openPlan: []
  locate: [problemId: string]
  openSettings: []
  'drill-problems': [payload: { topic?: string; minRating?: number; maxRating?: number; completion?: string; label: string }]
}>()

const activeTab = defineModel<'practice' | 'diagnosis' | 'learning' | 'timed'>('activeTab', { default: 'practice' })
const sections = [
  { key: 'practice', name: '实战复盘' },
  { key: 'diagnosis', name: '专题能力' },
  { key: 'learning', name: '概念快诊' },
  { key: 'timed', name: '限时实战' },
] as const
function moveTab(event: KeyboardEvent, offset: number) {
  const next = sections[(sections.findIndex(s => s.key === activeTab.value) + offset + sections.length) % sections.length]
  activeTab.value = next.key
  const group = event.currentTarget as HTMLElement
  group.querySelector<HTMLButtonElement>('#ability-' + next.key)?.focus()
}
const hoveredArea = ref<string | null>(null)
const openGroup = ref<string>('')
const openEvidence = ref<string>('')
const showFormula = ref(false)

const areas = computed(() => props.model?.abilityAreas ?? [])
const rated = computed(() => areas.value.filter((area) => area.level !== null || area.cfReferenceLevel !== null).length)
const ratingBuckets = computed(() => props.model?.cfRatingBuckets ?? [])
const matrixRows = computed(() => props.model?.areaDifficultyMatrix ?? [])
const totalCfAc = computed(() => ratingBuckets.value.reduce((sum, b) => sum + b.accepted, 0))
const isColdStart = computed(() => !!props.model && props.model.samples === 0 && totalCfAc.value === 0)

function handleMatrixDrill(payload: { area: string; minRating: number; maxRating: number; completion: string }) {
  const topic = 'area:' + payload.area
  const bandLabel = payload.maxRating > 0 ? `${payload.minRating}–${payload.maxRating}` : `${payload.minRating}+`
  emit('drill-problems', {
    topic,
    minRating: payload.minRating,
    maxRating: payload.maxRating,
    completion: payload.completion,
    label: `${payload.area} · CF ${bandLabel}`,
  })
}

function handleRatingSelect(rating: number) {
  const max = rating >= 2400 ? 0 : rating
  emit('drill-problems', {
    topic: 'all',
    minRating: rating,
    maxRating: max,
    label: rating >= 2400 ? 'CF 2400+ 高难段位' : `CF ${rating} 分段位`,
  })
}

function handleAreaSelect(areaName: string) {
  const topic = 'area:' + areaName
  emit('drill-problems', {
    topic,
    minRating: 0,
    maxRating: 0,
    label: `${areaName} · 全部子类`,
  })
}

function toggleGroup(name: string) { openGroup.value = openGroup.value === name ? '' : name }
function toggleEvidence(name: string) { openEvidence.value = openEvidence.value === name ? '' : name }
function pct(value: number) { return `${Math.round(value * 100)}%` }
function fmt(value: number) { return `${value >= 0 ? '+' : ''}${value.toFixed(2)}` }
function outcomeLabel(outcome: string) {
  if (outcome === 'assisted') return '使用提示'
  if (outcome === 'unverified') return '通过待确认'
  return outcome === 'independent' ? '独立完成' : outcome === 'editorial' ? '参考题解' : '仍在探索'
}
function biasText(bias: number) {
  if (bias >= 8) return `慢 ${bias}m`
  if (bias <= -8) return `快 ${-bias}m`
  return '符合预估'
}
</script>

<template>
  <div class="page-heading profile-heading">
    <div>
      <h1>能力画像</h1>
      <p v-if="activeTab === 'practice'">回看提交和调试过程，找到下一次要检查的地方。</p>
      <p v-else-if="activeTab === 'diagnosis'">查看专题覆盖和独立完成情况，点击图表筛选题目。</p>
      <p v-else-if="activeTab === 'learning'">错题和用过提示的题会进入「今日回想」。</p>
      <p v-else>用 60 分钟独立做题，结束后结合 CF 提交复盘。</p>
    </div>
    <div class="profile-tools">
      <div class="subtab-bar" role="tablist" aria-label="能力画像"
        @keydown.left.prevent="moveTab($event, -1)" @keydown.right.prevent="moveTab($event, 1)">
        <button v-for="section in sections" :id="'ability-' + section.key" :key="section.key" type="button" role="tab"
          :aria-selected="activeTab === section.key" :tabindex="activeTab === section.key ? 0 : -1"
          :class="{ active: activeTab === section.key }" @click="activeTab = section.key">
          {{ section.name }}
        </button>
      </div>
      <button v-if="activeTab === 'practice' || activeTab === 'diagnosis'" class="button outline pp-refresh" type="button" aria-label="刷新画像" title="刷新画像"
        :disabled="loading" @click="$emit('refresh')">
        <RefreshCw :size="14" :class="{ spinning: loading }" /><span>刷新</span>
      </button>
    </div>
  </div>

  <p v-if="error && activeTab === 'diagnosis'" class="notice error" role="alert">{{ error }}</p>
  <div v-if="loading && !model && activeTab === 'diagnosis'" class="diag-skeleton-stack" aria-busy="true">
    <div class="skeleton-box sk-strip" />
    <div class="skeleton-box sk-matrix" />
    <div class="diag-charts-grid">
      <div class="skeleton-box sk-chart" />
      <div class="skeleton-box sk-chart" />
    </div>
  </div>

  <template v-if="activeTab === 'practice'">
    <slot name="practice" />
  </template>

  <template v-else-if="activeTab === 'learning'">
    <slot name="learning" />
  </template>

  <template v-else-if="activeTab === 'timed'">
    <slot />
  </template>

  <template v-else-if="model">
    <section v-if="isColdStart" class="panel cold-start-banner">
      <div>
        <strong>你的能力雷达正在等待第一批真实训练证据</strong>
        <p class="muted small-text">同步 Codeforces 提交，或在实战练习后记录独立完成情况。</p>
      </div>
      <div class="cold-start-actions">
        <button type="button" class="button primary compact-btn" @click="$emit('openSettings')">绑定 CF Handle</button>
        <button type="button" class="button outline compact-btn" @click="activeTab = 'practice'">去实战复盘</button>
        <button type="button" class="button outline compact-btn" @click="$emit('openPlan')">回主场生成计划</button>
      </div>
    </section>

    <section class="hairline-strip">
      <div class="hairline-cell">
        <span class="hairline-label">有记录的领域</span>
        <strong class="mono">{{ rated }}<em> / {{ areas.length }}</em></strong>
        <small>含按 CF 通过难度估算的领域</small>
      </div>
      <div class="hairline-cell">
        <span class="hairline-label">独立解决率</span>
        <strong class="mono">{{ model.samples ? pct(model.independentRate) : '—' }}</strong>
        <small>{{ model.samples }} 条有效复盘 · {{ model.trainedMinutes }}m<span v-if="model.pendingConfirmation"> · {{ model.pendingConfirmation }} 条待确认</span></small>
      </div>
      <div class="hairline-cell">
        <span class="hairline-label">CF 匹配通过</span>
        <strong class="mono">{{ totalCfAc }}<em> 题</em></strong>
        <small>{{ ratingBuckets.length ? `覆盖 ${ratingBuckets.length} 个分值段` : '连接 CF 自动统计' }}</small>
      </div>
      <div class="hairline-cell">
        <span class="hairline-label">平均单题效用</span>
        <div class="hairline-val-row">
          <strong class="mono">{{ model.utility?.samples ? fmt(model.utility.avgUtility) : '—' }}</strong>
          <span v-if="model.utility && model.utility.samples >= 2" class="slope-pill" :class="'slope-' + model.utility.slope">
            <TrendingUp v-if="model.utility.slope > 0" :size="12" />
            <TrendingDown v-else-if="model.utility.slope < 0" :size="12" />
            {{ model.utility.slope > 0 ? '上升' : model.utility.slope < 0 ? '回落' : '持平' }}
          </span>
        </div>
        <small>结合难度、进步与用时估算</small>
      </div>
    </section>

    <div class="section-gap">
      <AreaDifficultyMatrix
        :rows="matrixRows"
        :highlighted-area="hoveredArea"
        @hover-area="hoveredArea = $event"
        @drill-down="handleMatrixDrill"
      />
    </div>

    <section class="diag-charts-grid">
      <div class="panel chart-box">
        <AbilityRadarChart
          :areas="areas"
          :highlighted-area="hoveredArea"
          @hover-area="hoveredArea = $event"
          @select-area="handleAreaSelect"
        />
      </div>
      <div class="panel chart-box">
        <RatingDistributionChart :buckets="ratingBuckets" @select-rating="handleRatingSelect" />
      </div>
    </section>

    <section class="panel diag-section">
      <div class="diag-sec-head">
        <div>
          <h2>八大算法领域定级</h2>
          <p>按最新复盘定级。样本不足时，展示同领域 CF 通过题的难度参考。点击卡片可以查看该领域题目。</p>
        </div>
        <div class="diag-sec-actions">
          <button type="button" class="text-button" @click="showFormula = !showFormula">
            {{ showFormula ? '收起说明' : '定级规则' }}
          </button>
          <button v-if="rated < areas.length" class="button outline" type="button" @click="$emit('openPlan')">
            回主场补样本
          </button>
        </div>
      </div>

      <p v-if="showFormula" class="formula-box">
        每题取最新复盘。独立完成比例占 70%，独立完成题的难度贡献占 30%。有效复盘不足 3 题时，如有 3 道已评分的 CF 通过题，按其中位难度显示参考等级。
      </p>

      <div class="area-hairline-grid">
        <button
          v-for="area in areas"
          :key="area.name"
          type="button"
          class="area-cell"
          :class="{ 'is-highlighted': hoveredArea === area.name }"
          @mouseenter="hoveredArea = area.name"
          @mouseleave="hoveredArea = null"
          @click="handleAreaSelect(area.name)"
        >
          <div class="area-top">
            <div>
              <strong>{{ area.name }}</strong>
              <span class="area-tags">{{ area.topics.join(' / ') }}</span>
            </div>
            <span v-if="area.level !== null" class="lv-badge solid mono">Lv.{{ area.level }}</span>
            <span v-else-if="area.cfReferenceLevel !== null" class="lv-badge cf mono">CF Lv.{{ area.cfReferenceLevel }}</span>
            <span v-else class="lv-badge empty">—</span>
          </div>
          <div class="area-bar-track">
            <div
              class="area-bar-fill"
              :class="{ cf: area.level === null && area.cfReferenceLevel !== null }"
              :style="{ width: ((area.level ?? area.cfReferenceLevel ?? 0) * 20) + '%' }"
            />
          </div>
          <div class="area-foot mono">
            <span>复盘 {{ area.independent }}/{{ area.samples }}</span>
            <span>CF {{ area.codeforcesAccepted }}/{{ area.codeforcesAttempted }}</span>
          </div>
        </button>
      </div>
    </section>

    <section class="diag-split-grid">
      <div class="panel diag-section">
        <div class="diag-sec-head">
          <div>
            <h2>训练效用走势</h2>
            <p>{{ model.utility?.receipt || model.summary }}</p>
          </div>
        </div>
        <UtilityTrendChart v-if="model.utility?.trend?.length" :trend="model.utility.trend" />
        <div v-else class="empty-inline">跨两周以上复盘后绘制走势曲线。</div>
        <div v-if="model.utility?.topics?.length" class="utility-chips">
          <span v-for="t in model.utility.topics.slice(0, 6)" :key="t.name" class="utility-chip">
            {{ t.name }}
            <strong class="mono">{{ fmt(t.avgUtility) }}</strong>
          </span>
        </div>
      </div>

      <div class="panel diag-section">
        <div class="diag-sec-head">
          <div>
            <h2>复盘中提到的问题</h2>
            <p>按近 30 条复盘中的描述归类，可回看最近一次记录。</p>
          </div>
        </div>
        <div v-if="!model.recurringMistakes.length" class="empty-inline">
          <CheckCircle2 :size="15" />暂无可归类的记录。
        </div>
        <div v-else class="mistake-list">
          <article v-for="item in model.recurringMistakes" :key="item.name" class="mistake-card">
            <div class="mistake-top">
              <span class="mistake-name"><AlertTriangle :size="14" />{{ item.name }}</span>
              <span class="mono mistake-count">{{ item.count }} 次</span>
            </div>
            <div class="mistake-bar">
              <i :style="{ width: Math.round((item.count / (model.recurringMistakes[0]?.count || 1)) * 100) + '%' }" />
            </div>
            <button type="button" class="mistake-note pp-origin" @click="emit('locate', item.lastProblem)">{{ item.lastProblem }} · {{ item.lastNote }} ↗</button>
            <p class="mistake-tip">自检：{{ item.reminder }}</p>
          </article>
        </div>
      </div>
    </section>

    <section class="panel diag-section">
      <div class="diag-sec-head">
        <div>
          <h2>专题复盘证据链</h2>
          <p>按专题核对用时偏差、平均难度与逐题记录。</p>
        </div>
        <span class="mono muted small-text">{{ model.topics.length }} 专题</span>
      </div>
      <div v-if="!model.topics.length" class="empty-inline">完成练习并保存复盘后展示。</div>
      <div v-else class="topic-evidence-list">
        <div v-for="t in model.topics" :key="t.name" class="te-row">
          <button type="button" class="te-summary" @click="toggleEvidence(t.name)">
            <div class="te-name">
              <ChevronDown v-if="openEvidence === t.name" :size="15" />
              <ChevronRight v-else :size="15" />
              <strong>{{ t.name }}</strong>
              <span class="muted small-text mono">{{ t.samples ? `${t.samples} 题 · 独立 ${pct(t.independentRate)}` : '待积累' }}</span>
            </div>
            <div class="te-metrics mono">
              <span
                v-if="t.avgRating"
                class="rating-pill"
                :style="{
                  color: cfRank(t.avgRating).color,
                  background: cfRank(t.avgRating).bg,
                  borderColor: cfRank(t.avgRating).border,
                }"
              >
                {{ t.avgRating }}
              </span>
              <span v-if="t.samples" class="muted">{{ biasText(t.bias) }}</span>
              <span class="te-dots">
                <i v-for="n in 5" :key="n" :class="{ on: t.level !== null && n <= t.level }" />
              </span>
            </div>
          </button>
          <div v-if="openEvidence === t.name && t.evidence.length" class="te-detail">
            <button type="button" v-for="ev in t.evidence" :key="ev.problemId + ev.date" class="te-ev-row pp-origin" @click="emit('locate', ev.problemId)">
              <span class="mono muted">{{ ev.code }}</span>
              <strong class="te-ev-title">{{ ev.title }}</strong>
              <span class="status-label" :class="ev.outcome">{{ outcomeLabel(ev.outcome) }}</span>
              <span class="mono muted small-text">{{ ev.minutes }}m / 估 {{ ev.estimate }}m ↗</span>
            </button>
          </div>
        </div>
      </div>
    </section>

    <section v-if="model.skillGroups.length" class="panel diag-section">
      <div class="diag-sec-head">
        <div>
          <h2>细分算法 30 天变化</h2>
          <p>对比近 30 天与前 30 天各细分算法独立率与 CF AC 数。</p>
        </div>
      </div>
      <div class="accordion-list">
        <div v-for="group in model.skillGroups" :key="group.name" class="acc-item">
          <button type="button" class="acc-trigger" @click="toggleGroup(group.name)">
            <span>
              <strong>{{ group.name }}</strong>
              <small class="muted mono">{{ group.skills.length }} 项</small>
            </span>
            <ChevronDown v-if="openGroup === group.name" :size="16" />
            <ChevronRight v-else :size="16" />
          </button>
          <div v-if="openGroup === group.name" class="acc-body">
            <div v-for="skill in group.skills" :key="skill.name" class="skill-grid-row">
              <strong>{{ skill.name }}</strong>
              <span class="mono small-text">{{ skill.previousIndependent }}/{{ skill.previous }} → {{ skill.recentIndependent }}/{{ skill.recent }}</span>
              <span class="mono small-text muted">CF AC {{ skill.accepted }}</span>
            </div>
          </div>
        </div>
      </div>
    </section>
  </template>
</template>

<style scoped>
.profile-heading { align-items: center; gap: 12px; }
.profile-tools { display: flex; gap: 10px; align-items: center; max-width: 100%; }
.profile-tools .subtab-bar button { white-space: nowrap; }
.profile-heading p { font-size: 13.5px; }
.pp-origin { display: block; width: 100%; text-align: left; overflow-wrap: anywhere; }
.pp-origin:hover { text-decoration: underline; }
.pp-refresh { height: 36px; }
@media (min-width: 920px) {
  .profile-heading ~ .hairline-strip { grid-template-columns: repeat(4,minmax(0,1fr)); }
  .hairline-cell { gap: 4px; padding: 14px; }
  .hairline-cell strong { font-size: 24px; }
}
@media (max-width: 380px) {
  .profile-tools .subtab-bar { display: grid; grid-template-columns: 1fr 1fr; }
}
@media (max-width: 660px) {
  .profile-tools { width: 100%; gap: 5px; }
  .subtab-bar { flex: 1; min-width: 0; }
  .subtab-bar button { justify-content: center; padding: 7px 3px; font-size: 13px; flex: 1; }
  .pp-refresh { padding: 0 10px; }
  .pp-refresh span { display: none; }
  .profile-heading ~ .hairline-strip { grid-template-columns: repeat(2, minmax(0,1fr)); }
  .hairline-cell { padding: 11px; gap: 5px; }
  .hairline-cell strong { font-size: 20px; }
  .hairline-cell small { font-size: 12px; }
}

.section-gap { margin-bottom: 18px; }
.hairline-val-row { display: flex; align-items: center; gap: 9px; }
.slope-pill { display: inline-flex; align-items: center; gap: 3px; padding: 2px 8px; border-radius: 5px; font-size: 12px; font-weight: 650; }
.slope-1 { background: #ecfdf5; color: #15803d; }
.slope--1 { background: #fef2f2; color: #dc2626; }
.slope-0 { background: #f3f4f6; color: #4b5563; }

.diag-charts-grid { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1.35fr); gap: 18px; margin-bottom: 18px; }
.chart-box { padding: 20px 24px; }
.diag-section { padding: 20px 24px; margin-bottom: 18px; display: grid; gap: 16px; }
.diag-sec-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 14px; flex-wrap: wrap; }
.diag-sec-head h2 { font-size: 17px; font-weight: 650; color: var(--ink); }
.diag-sec-head p { margin-top: 4px; font-size: 13.5px; color: var(--muted); }
.diag-sec-actions { display: flex; align-items: center; gap: 10px; }
.formula-box { padding: 12px 14px; border-radius: 8px; background: var(--surface-subtle); border: 1px solid var(--border); font-size: 13.5px; color: var(--ink-soft); }
.area-hairline-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); border: 1px solid var(--border); border-radius: 10px; overflow: hidden; background: var(--border); gap: 1px; }
.area-cell { background: var(--surface); padding: 16px 18px; display: grid; gap: 10px; text-align: left; }
.area-cell:hover { background: var(--surface-subtle); }
.area-top { display: flex; justify-content: space-between; align-items: flex-start; gap: 8px; }
.area-top strong { display: block; font-size: 15px; color: var(--ink); }
.area-tags { display: block; margin-top: 3px; font-size: 12.5px; color: var(--muted); }
.lv-badge { font-size: 12px; font-weight: 700; padding: 2px 8px; border-radius: 5px; white-space: nowrap; }
.lv-badge.solid { background: #111827; color: #ffffff; }
.lv-badge.cf { background: #f3f4f6; color: #374151; border: 1px solid #d1d5db; }
.lv-badge.empty { color: #9ca3af; }
.area-bar-track { height: 6px; border-radius: 99px; background: #f3f4f6; overflow: hidden; }
.area-bar-fill { height: 100%; background: #16a34a; border-radius: 99px; }
.area-bar-fill.cf { background: #6b7280; }
.area-foot { display: flex; justify-content: space-between; font-size: 12.5px; color: var(--muted); }

.diag-split-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 18px; }
.diag-split-grid .diag-section { margin-bottom: 18px; align-content: start; }
.empty-inline { display: flex; align-items: center; gap: 8px; padding: 14px; border-radius: 8px; background: var(--surface-subtle); border: 1px dashed var(--border-strong); font-size: 13.5px; color: var(--muted); }
.utility-chips { display: flex; flex-wrap: wrap; gap: 7px; }
.utility-chip { display: inline-flex; align-items: center; gap: 6px; font-size: 13px; padding: 4px 10px; border-radius: 6px; background: var(--surface-subtle); border: 1px solid var(--border); color: var(--ink-soft); }
.utility-chip strong { color: var(--ink); }
.mistake-list { display: grid; gap: 10px; }
.mistake-card { padding: 13px 15px; border-radius: 9px; border: 1px solid var(--border); background: var(--surface-subtle); display: grid; gap: 6px; }
.mistake-top { display: flex; justify-content: space-between; align-items: center; }
.mistake-name { display: inline-flex; align-items: center; gap: 7px; font-size: 14.5px; font-weight: 650; color: var(--ink); }
.mistake-name svg { color: #d97706; }
.mistake-count { font-size: 13px; font-weight: 700; color: #b45309; }
.mistake-bar { height: 5px; border-radius: 99px; background: #e5e7eb; overflow: hidden; }
.mistake-bar i { display: block; height: 100%; background: #111827; border-radius: 99px; }
.mistake-note { font-size: 13px; color: var(--muted); }
.mistake-tip { font-size: 13.5px; color: var(--ink-soft); }

.topic-evidence-list { display: grid; border: 1px solid var(--border); border-radius: 10px; overflow: hidden; }
.te-row + .te-row { border-top: 1px solid var(--border); }
.te-summary { width: 100%; display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 13px 16px; background: var(--surface); text-align: left; }
.te-summary:hover { background: var(--surface-subtle); }
.te-name { display: inline-flex; align-items: center; gap: 9px; }
.te-name strong { font-size: 15px; color: var(--ink); }
.te-metrics { display: inline-flex; align-items: center; gap: 12px; font-size: 13px; }
.te-dots { display: inline-flex; gap: 4px; }
.te-dots i { width: 8px; height: 8px; border-radius: 2px; background: #e5e7eb; }
.te-dots i.on { background: #16a34a; }
.te-detail { border-top: 1px solid var(--border); background: var(--surface-subtle); padding: 10px 16px; display: grid; gap: 8px; }
.te-ev-row { display: grid; grid-template-columns: 82px minmax(0, 1fr) auto auto; gap: 12px; align-items: center; font-size: 13.5px; }
.te-ev-title { font-weight: 500; color: var(--ink); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.accordion-list { display: grid; border: 1px solid var(--border); border-radius: 10px; overflow: hidden; }
.acc-item + .acc-item { border-top: 1px solid var(--border); }
.acc-trigger { width: 100%; display: flex; justify-content: space-between; align-items: center; padding: 13px 16px; background: var(--surface); }
.acc-trigger:hover { background: var(--surface-subtle); }
.acc-trigger span { display: inline-flex; align-items: center; gap: 10px; }
.acc-trigger strong { font-size: 15px; color: var(--ink); }
.acc-body { border-top: 1px solid var(--border); background: var(--surface-subtle); padding: 10px 16px; display: grid; gap: 6px; }
.skill-grid-row { display: grid; grid-template-columns: minmax(140px, 1fr) auto auto; gap: 14px; align-items: center; font-size: 13.5px; padding: 5px 0; border-bottom: 1px solid var(--border); }
.skill-grid-row:last-child { border-bottom: 0; }

.cold-start-banner {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  padding: 16px 20px;
  margin-bottom: 14px;
  border-color: rgba(59, 130, 246, 0.3);
  background: linear-gradient(135deg, rgba(59, 130, 246, 0.08), rgba(22, 163, 74, 0.06));
}
.cold-start-banner strong { display: block; font-size: 15px; color: var(--ink); }
.cold-start-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.area-cell.is-highlighted {
  box-shadow: inset 0 0 0 2px #16a34a;
  background: rgba(22, 163, 74, 0.07) !important;
}
.diag-skeleton-stack { display: grid; gap: 16px; }
.sk-strip { height: 96px; border-radius: 16px; }
.sk-matrix { height: 280px; border-radius: 18px; }
.sk-chart { height: 320px; border-radius: 18px; }

@media (max-width: 1000px) {
  .area-hairline-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .diag-charts-grid, .diag-split-grid { grid-template-columns: 1fr; }
}
@media (max-width: 600px) {
  .area-hairline-grid { grid-template-columns: 1fr; }
  .te-ev-row { grid-template-columns: minmax(0,1fr) auto; }
  .te-summary { flex-wrap: wrap; }
  .te-name, .te-metrics { flex-wrap: wrap; }
  .skill-grid-row { grid-template-columns: minmax(0, 1fr) auto; }
  .skill-grid-row strong { grid-column: 1/-1; }
  .diag-section, .chart-box { padding: 14px; }
  .diag-section > *, .diag-charts-grid > * { min-width: 0; }
}
</style>

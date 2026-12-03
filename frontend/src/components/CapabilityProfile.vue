<script setup lang="ts">
import { ref } from 'vue'
import type { ProfileModel } from '../types'

const props = defineProps<{ model: ProfileModel | null; loading?: boolean }>()
const open = ref('')

function toggle(name: string) {
  open.value = open.value === name ? '' : name
}
function pct(value: number) {
  return `${Math.round(value * 100)}%`
}
function outcomeLabel(outcome: string) {
  return outcome === 'independent' ? '独立完成' : outcome === 'editorial' ? '参考题解' : '仍在探索'
}
function biasText(bias: number) {
  if (bias >= 8) return `比预估慢 ${bias} 分钟`
  if (bias <= -8) return `比预估快 ${-bias} 分钟`
  return '与预估接近'
}
function fmt(value: number) {
  return `${value >= 0 ? '+' : ''}${value.toFixed(2)}`
}
function barHeight(value: number) {
  // 将效用映射到 6%~100% 的高度，负效用也有可见高度。
  return Math.max(6, Math.min(100, 50 + value * 40))
}
function weekLabel(weekStart: string) {
  const date = new Date(weekStart + 'T00:00:00')
  return `${date.getMonth() + 1}/${date.getDate()}`
}
</script>

<template>
  <section class="panel cap-panel">
    <div class="cap-head">
      <div>
        <h2>能力画像</h2>
        <p class="cap-sub">等级、样本数与证据都来自真实复盘记录，可逐条核对。</p>
      </div>
      <span v-if="model" class="cap-total">{{ model.samples }} 次记录</span>
    </div>

    <p v-if="loading && !model" class="cap-empty">正在计算画像…</p>
    <p v-else-if="!model || !model.topics.length" class="cap-empty">
      还没有可用的训练记录。完成一次练习并写下复盘后，这里会按专题给出等级与证据。
    </p>

    <template v-else>
      <p class="cap-summary">{{ model.summary }}</p>

      <div v-if="model.utility" class="cap-utility">
        <div class="cap-utility-head">
          <strong>训练效用</strong>
          <span class="cap-utility-badge" :class="'slope-' + model.utility.slope">
            {{ model.utility.slope > 0 ? '上升' : model.utility.slope < 0 ? '回落' : '持平' }}
          </span>
        </div>
        <p class="cap-utility-receipt">{{ model.utility.receipt }}</p>

        <div v-if="model.utility.topics.length" class="cap-utility-topics">
          <span
            v-for="topic in model.utility.topics.slice(0, 6)"
            :key="topic.name"
            class="cap-utility-topic"
          >
            {{ topic.name }}<em>{{ fmt(topic.avgUtility) }}</em>
          </span>
        </div>

        <div v-if="model.utility.trend.length >= 2" class="cap-trend">
          <span class="cap-trend-label">周效用走势</span>
          <div class="cap-trend-bars">
            <div v-for="week in model.utility.trend" :key="week.weekStart" class="cap-trend-col">
              <div class="cap-trend-bar-wrap">
                <div
                  class="cap-trend-bar"
                  :style="{ height: Math.max(6, Math.round(barHeight(week.utility))) + '%' }"
                  :title="`${week.weekStart} · 效用 ${fmt(week.utility)} · ${week.samples} 次`"
                />
              </div>
              <small>{{ weekLabel(week.weekStart) }}</small>
            </div>
          </div>
        </div>
      </div>

      <div class="cap-rows">
        <div v-for="topic in model.topics" :key="topic.name" class="cap-row">
          <div class="cap-name">
            <strong>{{ topic.name }}</strong>
            <small v-if="topic.samples">{{ topic.samples }} 次 · 独立 {{ pct(topic.independentRate) }}</small>
            <small v-else>样本不足</small>
          </div>
          <div class="cap-level" :aria-label="`等级 ${topic.level ?? 0} / 5`">
            <i v-for="n in 5" :key="n" :class="{ on: topic.level !== null && n <= topic.level }" />
          </div>
          <div class="cap-meta">
            <span v-if="topic.avgRating">{{ topic.avgRating }} 分</span>
            <span v-if="topic.samples">{{ biasText(topic.bias) }}</span>
            <span v-else>待观察</span>
          </div>
          <button
            v-if="topic.evidence.length"
            class="cap-evidence-toggle"
            :aria-expanded="open === topic.name"
            @click="toggle(topic.name)"
          >
            证据 {{ topic.evidence.length }}
          </button>
          <span v-else class="cap-no-evidence">—</span>
        </div>
      </div>

      <div v-for="topic in model.topics" :key="`e-${topic.name}`" v-show="open === topic.name" class="cap-evidence">
        <div v-for="item in topic.evidence" :key="item.problemId + item.date" class="cap-evidence-row">
          <span class="cap-code">{{ item.code }}</span>
          <span class="cap-title">{{ item.title }}</span>
          <span class="cap-outcome" :class="item.outcome">{{ outcomeLabel(item.outcome) }}</span>
          <span class="cap-minutes">{{ item.minutes }} / 预估 {{ item.estimate }} 分钟</span>
        </div>
      </div>

      <details v-if="model.codeforcesCoverage.length">
        <summary>Codeforces 专题覆盖</summary>
        <p class="cap-sub">仅统计能匹配题库的已同步题目，按题去重。</p>
        <p v-if="model.codeforcesCoverageTruncated" class="cap-sub">同步有范围限制，较早提交可能缺失。</p>
        <ul>
          <li v-for="item in model.codeforcesCoverage" :key="item.topic">
            {{ item.topic }} · 尝试 {{ item.attempted }} 题 · 通过 {{ item.accepted }} 题
          </li>
        </ul>
      </details>

      <details v-if="model.timedEvidence.length">
        <summary>近期短测证据</summary>
        <ul>
          <li v-for="item in model.timedEvidence" :key="item.problemId + ':' + item.assessedAt">
            {{ new Date(item.assessedAt * 1000).toLocaleDateString() }} · {{ item.title }}
            · {{ item.status === 'accepted' ? '通过' : item.status === 'attempted' ? '尝试未通过' : '未提交' }}
            · {{ item.submissions }} 次提交
            <template v-if="item.firstAcceptedSeconds !== null"> · {{ item.firstAcceptedSeconds }} 秒通过</template>
          </li>
        </ul>
      </details>

      <div v-if="model.buckets.length" class="cap-buckets">
        <span class="cap-bucket-label">难度分布</span>
        <span v-for="bucket in model.buckets" :key="bucket.label" class="cap-bucket">
          {{ bucket.label }}<em>{{ bucket.attempts }} 次 · {{ pct(bucket.rate) }}</em>
        </span>
      </div>
    </template>
  </section>
</template>

<style scoped>
.cap-panel {
  padding: 20px 22px 18px;
}
.cap-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.cap-head h2 {
  font-size: 14px;
  font-weight: 600;
}
.cap-sub {
  margin: 5px 0 0;
  font-size: 11px;
  color: #8793a8;
  line-height: 1.7;
}
.cap-total {
  font-size: 10px;
  color: #6382ce;
  background: #eef3ff;
  border-radius: 20px;
  padding: 4px 9px;
  white-space: nowrap;
}
.cap-empty {
  margin: 16px 0 4px;
  font-size: 12px;
  color: #8793a8;
  line-height: 1.8;
}
.cap-summary {
  margin: 14px 0 4px;
  font-size: 12px;
  line-height: 1.8;
  color: #3d4a61;
}
.cap-utility {
  margin-top: 12px;
  padding: 12px 14px;
  background: #f9fbff;
  border: 1px solid #eef3fb;
  border-radius: 8px;
}
.cap-utility-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.cap-utility-head strong {
  font-size: 12px;
  font-weight: 600;
}
.cap-utility-badge {
  font-size: 10px;
  border-radius: 20px;
  padding: 3px 9px;
  white-space: nowrap;
}
.cap-utility-badge.slope-1 {
  color: #4c8b74;
  background: #e8f5ef;
}
.cap-utility-badge.slope--1 {
  color: #a95a5a;
  background: #fbecec;
}
.cap-utility-badge.slope-0 {
  color: #8793a8;
  background: #eef1f8;
}
.cap-utility-receipt {
  margin: 8px 0 0;
  font-size: 11px;
  line-height: 1.7;
  color: #4d5c76;
}
.cap-utility-topics {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 10px;
}
.cap-utility-topic {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 10px;
  color: #4d5c76;
  background: #f5f8fd;
  border-radius: 4px;
  padding: 4px 7px;
}
.cap-utility-topic em {
  font-style: normal;
  color: #6382ce;
}
.cap-trend {
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid #f2f6fb;
}
.cap-trend-label {
  font-size: 10px;
  color: #93a0b5;
}
.cap-trend-bars {
  display: flex;
  align-items: flex-end;
  gap: 6px;
  margin-top: 8px;
  height: 74px;
}
.cap-trend-col {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  min-width: 0;
}
.cap-trend-bar-wrap {
  flex: 1;
  width: 100%;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.cap-trend-bar {
  width: 60%;
  max-width: 26px;
  background: #3159d9;
  border-radius: 3px 3px 0 0;
  transition: height 0.3s ease;
}
.cap-trend-col small {
  font-size: 9px;
  color: #93a0b5;
  white-space: nowrap;
}
.cap-rows {
  margin-top: 8px;
}
.cap-row {
  display: grid;
  grid-template-columns: minmax(120px, 1.2fr) 74px minmax(110px, 1fr) 62px;
  align-items: center;
  gap: 10px;
  padding: 9px 0;
  border-top: 1px solid #f2f6fb;
}
.cap-name {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.cap-name strong {
  font-size: 12px;
  font-weight: 500;
}
.cap-name small {
  font-size: 10px;
  color: #93a0b5;
}
.cap-level {
  display: flex;
  gap: 3px;
}
.cap-level i {
  width: 11px;
  height: 6px;
  border-radius: 2px;
  background: #edf1f8;
}
.cap-level i.on {
  background: #3159d9;
}
.cap-meta {
  display: flex;
  flex-direction: column;
  gap: 1px;
  font-size: 10px;
  color: #8793a8;
}
.cap-evidence-toggle {
  font-size: 10px;
  color: #3159d9;
  background: #f4f7ff;
  border-radius: 4px;
  padding: 4px 6px;
}
.cap-no-evidence {
  font-size: 10px;
  color: #c3ccda;
  text-align: center;
}
.cap-evidence {
  margin: 2px 0 8px;
  padding: 8px 10px;
  background: #f9fbff;
  border: 1px solid #eef3fb;
  border-radius: 6px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.cap-evidence-row {
  display: grid;
  grid-template-columns: 76px minmax(0, 1fr) 62px 108px;
  gap: 8px;
  align-items: center;
  font-size: 10px;
  color: #5c6b82;
}
.cap-code {
  color: #93a0b5;
}
.cap-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cap-outcome.independent {
  color: #4c8b74;
}
.cap-outcome.editorial {
  color: #9a7b3f;
}
.cap-outcome.stuck {
  color: #a95a5a;
}
.cap-minutes {
  text-align: right;
  color: #93a0b5;
}
.cap-buckets {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid #f2f6fb;
}
.cap-bucket-label {
  font-size: 10px;
  color: #93a0b5;
  margin-right: 2px;
}
.cap-bucket {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 10px;
  color: #4d5c76;
  background: #f5f8fd;
  border-radius: 4px;
  padding: 4px 7px;
}
.cap-bucket em {
  font-style: normal;
  color: #93a0b5;
}
@media (max-width: 700px) {
  .cap-row {
    grid-template-columns: minmax(0, 1fr) 62px;
    row-gap: 6px;
  }
  .cap-meta {
    grid-column: 1;
    flex-direction: row;
    gap: 8px;
  }
  .cap-evidence-toggle,
  .cap-no-evidence {
    justify-self: end;
  }
  .cap-evidence-row {
    grid-template-columns: 68px minmax(0, 1fr);
    row-gap: 3px;
  }
  .cap-minutes {
    text-align: left;
  }
}
</style>

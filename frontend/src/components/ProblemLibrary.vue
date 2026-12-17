<script setup lang="ts">
import { ref, computed, watch, onUnmounted } from 'vue'
import { Search, ArrowUpRight, ChevronLeft, ChevronRight, RefreshCw, Check, Plus } from 'lucide-vue-next'
import { api } from '../api'
import type { Topic, ProblemPage, Problem } from '../types'
import { cfRank } from '../utils/cf'

const props = defineProps<{
  topics: Topic[]
  revision: number
  acceptedOnly?: boolean
  initialTopic?: string
  initialCompletion?: string
  initialMinRating?: number
  initialMaxRating?: number
  drillLabel?: string
  planProblemIds?: string[]
  busy?: string
}>()
const emit = defineEmits<{
  'add-to-plan': [problem: Problem]
  'clear-drill': []
  practice: [problemId: string]
}>()

const query = ref('')
const platform = ref('all')
const topic = ref(props.initialTopic || 'all')
const completion = ref(props.initialCompletion || 'all')
const minRating = ref(props.initialMinRating || 0)
const maxRating = ref(props.initialMaxRating || 0)
const page = ref(1)
const result = ref<ProblemPage>({ items: [], total: 0, page: 1, pageSize: 20, pages: 1 })
const loading = ref(false)
const error = ref('')
const groups = computed(() => [...new Set(props.topics.map((item) => item.category))])
const inPlanSet = computed(() => new Set(props.planProblemIds || []))
let serial = 0
let timer: ReturnType<typeof setTimeout>
const ratings = computed(() => [...new Set([
  ...Array.from({ length: 28 }, (_, i) => 800 + i * 100),
  minRating.value, maxRating.value,
])].filter(Boolean).sort((a,b) => a-b))

async function fetchProblems() {
  const request = ++serial
  loading.value = true
  error.value = ''
  const params = new URLSearchParams({
    q: query.value,
    topic: topic.value,
    page: String(page.value),
    pageSize: '20',
  })
  if (!props.acceptedOnly) {
    params.set('platform', platform.value)
    params.set('completion', completion.value)
    params.set('minRating', String(minRating.value))
    params.set('maxRating', String(maxRating.value))
  }
  try {
    const data = await api<ProblemPage>(
      `${props.acceptedOnly ? '/cf/solved' : '/problems'}?${params}`,
    )
    if (request === serial) result.value = data
  } catch (failure) {
    if (request === serial)
      error.value = failure instanceof Error ? failure.message : '题目读取失败，请重试'
  } finally {
    if (request === serial) loading.value = false
  }
}
watch([query, platform, topic, completion, minRating, maxRating], () => {
  page.value = 1
  serial++
  clearTimeout(timer)
  timer = setTimeout(fetchProblems, 200)
})
watch(
  () => [props.initialTopic, props.initialMinRating, props.initialMaxRating, props.initialCompletion] as const,
  ([nextTopic, nextMin, nextMax, nextCompletion]) => {
    completion.value = nextCompletion || 'all'
    topic.value = nextTopic || 'all'
    if (typeof nextMin === 'number') minRating.value = nextMin
    if (typeof nextMax === 'number') maxRating.value = nextMax
  },
)
function resetAllFilters() {
  query.value = ''
  platform.value = 'all'
  topic.value = 'all'
  completion.value = 'all'
  minRating.value = 0
  maxRating.value = 0
  emit('clear-drill')
}
watch(() => props.revision, fetchProblems)
watch(page, fetchProblems)
fetchProblems()
onUnmounted(() => {
  clearTimeout(timer)
  serial++
})
const labels: Record<string, string> = {
  cf: 'CF 已通过',
  manual: '已完成',
  attempted: '已尝试',
  todo: '未完成',
}
function acceptedDate(seconds: number) {
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(new Date(seconds * 1000))
}
</script>

<template>
  <section class="panel library-panel">
    <div v-if="drillLabel && !acceptedOnly" class="active-drill-banner">
      <span>来自能力画像 · <strong>{{ drillLabel }}</strong></span>
      <button type="button" v-if="initialCompletion !== 'all'" @click="completion = completion === 'unsolved' ? (initialCompletion === 'unsolved' ? 'all' : initialCompletion || 'all') : 'unsolved'">
        {{ completion === 'unsolved' ? (initialCompletion === 'unsolved' ? '查看同类题' : '返回画像记录') : '找同难度新题' }}
      </button>
      <button type="button" @click="resetAllFilters">重置筛选</button>
    </div>
    <div class="library-filters extended-filters">
      <label class="search-box">
        <Search :size="16" />
        <input v-model="query" placeholder="搜索题号、标题、标签（如 1742E、Dijkstra、dp）" aria-label="搜索题目" />
      </label>
      <select v-if="!acceptedOnly" v-model="platform" aria-label="筛选平台">
        <option value="all">全部平台</option>
        <option value="CF">Codeforces</option>
        <option value="LG">洛谷</option>
      </select>
      <select v-model="topic" aria-label="筛选专题">
        <option value="all">全部专题</option>
        <option v-if="initialTopic && initialTopic !== 'all' && !initialTopic.startsWith('area:') && !topics.some(t => t.name === initialTopic)" :value="initialTopic">{{ initialTopic }}</option>
        <option v-if="initialTopic?.startsWith('area:')" :value="initialTopic">{{ initialTopic.slice(5) }} · 全部子类</option>
        <optgroup v-for="group in groups" :key="group" :label="group">
          <option
            v-for="item in topics.filter((t) => t.category === group)"
            :key="item.name"
            :value="item.name"
          >
            {{ item.name }}
          </option>
        </optgroup>
      </select>
      <select v-if="!acceptedOnly" v-model="completion" aria-label="筛选完成状态">
        <option value="all">全部状态</option>
        <option value="independent">独立完成</option>
        <option value="assisted">借助提示或题解</option>
        <option value="unverified">独立性待确认</option>
        <option value="unsolved">未完成</option>
        <option value="solved">已完成</option>
        <option value="attempted">尝试中</option>
      </select>
    </div>
    <div v-if="!acceptedOnly" class="rating-filters">
      <span>CF 难度</span>
      <select v-model.number="minRating" aria-label="最低难度">
        <option :value="0">不限下限</option>
        <option v-for="rating in ratings" :key="rating" :value="rating">{{ rating }}</option>
      </select>
      <span>至</span>
      <select v-model.number="maxRating" aria-label="最高难度">
        <option :value="0">不限上限</option>
        <option v-for="rating in ratings" :key="rating" :value="rating">{{ rating }}</option>
      </select>
      <div class="quick-rating-chips">
        <button
          type="button"
          class="chip-mini"
          :class="{ active: minRating === 800 && maxRating === 1200 }"
          @click="minRating = 800; maxRating = 1200"
        >
          800–1200
        </button>
        <button
          type="button"
          class="chip-mini"
          :class="{ active: minRating === 1200 && maxRating === 1600 }"
          @click="minRating = 1200; maxRating = 1600"
        >
          1200–1600
        </button>
        <button
          type="button"
          class="chip-mini"
          :class="{ active: minRating === 1600 && maxRating === 2000 }"
          @click="minRating = 1600; maxRating = 2000"
        >
          1600–2000
        </button>
        <button
          type="button"
          class="chip-mini clear"
          :disabled="!minRating && !maxRating"
          @click="minRating = 0; maxRating = 0"
        >
          重置
        </button>
      </div>
    </div>
    <div v-if="error" class="notice error" role="alert">
      {{ error }}<button class="text-button" @click="fetchProblems">重试</button>
    </div>
    <div class="table-scroll" :aria-busy="loading">
      <table>
        <thead>
          <tr>
            <th>题目</th>
            <th>算法标签</th>
            <th>{{ acceptedOnly ? '最近通过' : '难度' }}</th>
            <th>状态</th>
            <th class="col-actions">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in result.items" :key="row.problem.id">
            <td>
              <div class="problem-name">
                <span class="platform-badge mono" :class="row.problem.platform">
                  {{ row.problem.platform === 'LG' ? 'LG' : 'CF' }}
                </span>
                <a :href="row.problem.url" target="_blank" rel="noopener noreferrer">
                  <small class="mono">{{ row.problem.code }}</small>
                  <strong>{{ row.problem.title }}</strong>
                </a>
              </div>
            </td>
            <td>
              <div class="tag-row">
                <span v-for="tag in row.problem.tags.slice(0, 3)" :key="tag" class="tag">{{ tag }}</span>
                <span v-if="!row.problem.tags.length" class="muted small-text">—</span>
              </div>
            </td>
            <td>
              <template v-if="acceptedOnly">
                <span class="mono small-text">{{ row.lastAcceptedAt ? acceptedDate(row.lastAcceptedAt) : '已记录' }}</span>
                <span v-if="row.problem.rating" class="rating-pill mono ml-6"
                  :style="{
                    color: cfRank(row.problem.rating).color,
                    background: cfRank(row.problem.rating).bg,
                    borderColor: cfRank(row.problem.rating).border,
                  }"
                >{{ row.problem.rating }}</span>
              </template>
              <template v-else>
                <span
                  v-if="row.problem.rating"
                  class="rating-pill mono"
                  :style="{
                    color: cfRank(row.problem.rating).color,
                    background: cfRank(row.problem.rating).bg,
                    borderColor: cfRank(row.problem.rating).border,
                  }"
                >
                  {{ row.problem.rating }}
                </span>
                <span v-else class="difficulty-fallback">{{ row.problem.difficulty || '精选' }}</span>
              </template>
            </td>
            <td>
              <span class="status-label" :class="row.completion === 'cf' || row.completion === 'manual' ? 'independent' : row.completion === 'attempted' ? 'editorial' : 'todo'">
                <Check v-if="row.completion === 'cf' || row.completion === 'manual'" :size="12" />
                {{ labels[row.completion] || '未完成' }}
              </span>
            </td>
            <td class="col-actions">
              <div class="row-action-group">
                <button v-if="!acceptedOnly" type="button" class="lib-add-btn quick-run" :disabled="!!busy"
                  :aria-label="'练习 ' + row.problem.code" @click="emit('practice', row.problem.id)">练习</button>
                <button
                  v-if="!acceptedOnly"
                  type="button"
                  class="lib-add-btn"
                  :class="{ added: inPlanSet.has(row.problem.id) }"
                  :disabled="inPlanSet.has(row.problem.id) || !!busy"
                  @click="emit('add-to-plan', row.problem)"
                >
                  <Check v-if="inPlanSet.has(row.problem.id)" :size="13" />
                  <Plus v-else :size="13" />
                  {{ inPlanSet.has(row.problem.id) ? '已在计划' : '加计划' }}
                </button>
                <a :href="row.problem.url" target="_blank" rel="noopener noreferrer" class="table-action">
                  原题<ArrowUpRight :size="13" />
                </a>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
      <div v-if="loading && !result.items.length" class="empty-state">
        <RefreshCw :size="15" class="spinning" /> 正在加载题目…
      </div>
      <div v-else-if="!result.items.length" class="empty-state">
        {{ acceptedOnly ? '尚未同步到已通过的 CF 题目。' : '没有符合条件的题目，请调整筛选条件。' }}
      </div>
    </div>
    <div class="table-pagination">
      <span class="mono">共 {{ result.total.toLocaleString() }} 道题目</span>
      <div>
        <button class="icon-button" :disabled="page <= 1 || loading" aria-label="上一页" @click="page--">
          <ChevronLeft :size="16" />
        </button>
        <span class="mono">{{ result.page }} / {{ result.pages }}</span>
        <button class="icon-button" :disabled="page >= result.pages || loading" aria-label="下一页" @click="page++">
          <ChevronRight :size="16" />
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.row-action-group { flex-wrap: wrap; }
.lib-add-btn.quick-run { background: var(--ink); color: var(--surface-subtle); }
</style>

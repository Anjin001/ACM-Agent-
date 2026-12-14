<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { Search, ChevronRight, BookOpen, ArrowRight, Plus, Check } from 'lucide-vue-next'
import ProblemLibrary from './ProblemLibrary.vue'
import type { AppState, Problem } from '../types'

const props = defineProps<{
  state: AppState
  busy: string
  planProblemIds?: string[]
  embedded?: boolean
}>()
const emit = defineEmits<{
  add: [name: string]
  route: [names: string[]]
  browse: [name: string]
  'add-to-plan': [problem: Problem]
}>()

const group = ref('全部')
const query = ref('')
const selected = ref('二分')
const groups = computed(() => ['全部', ...new Set(props.state.topics.map((topic) => topic.category))])
const topics = computed(() =>
  props.state.topics.filter(
    (topic) =>
      (group.value === '全部' || topic.category === group.value) &&
      `${topic.name} ${topic.summary}`.toLowerCase().includes(query.value.toLowerCase()),
  ),
)
const detail = computed(
  () => props.state.topics.find((topic) => topic.name === selected.value) || props.state.topics[0],
)

async function select(name: string) {
  selected.value = name
  await nextTick()
  if (window.innerWidth <= 1100) {
    document.querySelector('.topic-detail')?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }
}

const routes = [
  {
    name: '基础起步 · CF 800–1300',
    text: '从复杂度、模拟与排序开始，逐步进入二分和基础搜索。',
    topics: ['复杂度分析', '模拟', '枚举', '排序', '前缀和与差分', '二分', '搜索'],
  },
  {
    name: '核心进阶 · CF 1300–1800',
    text: '系统训练动态规划、图论最短路、常见数据结构与数论。',
    topics: ['动态规划', '数据结构', '图论', '数学', '字符串'],
  },
  {
    name: '赛场突破 · CF 1800+',
    text: '攻克树链剖分、强连通分量、网络流、数位 DP 与后缀数组。',
    topics: ['树链剖分', '强连通分量', '网络流', '数位DP', '后缀数组'],
  },
]
</script>

<template>
  <div v-if="!embedded" class="page-heading">
    <div>
      <h1>专题与学习路线</h1>
      <p>{{ state.topics.length }} 个算法专题，按前置依赖、检查要点与对应练习组织。</p>
    </div>
  </div>
  <div class="learning-routes">
    <article v-for="route in routes" :key="route.name" class="panel route-card">
      <div class="route-card-top">
        <BookOpen :size="18" />
        <h2>{{ route.name }}</h2>
      </div>
      <p>{{ route.text }}</p>
      <button class="text-button" :disabled="!!busy" @click="emit('route', route.topics)">
        设为训练方向<ArrowRight :size="14" />
      </button>
    </article>
  </div>
  <div class="topic-browser">
    <section class="panel topic-directory">
      <div class="topic-group-tabs">
        <button
          v-for="name in groups"
          :key="name"
          :class="{ active: group === name }"
          @click="group = name"
        >
          {{ name }}
        </button>
      </div>
      <label class="search-box">
        <Search :size="16" />
        <input v-model="query" aria-label="搜索算法专题" placeholder="搜索算法名称或学习内容" />
      </label>
      <div class="topic-directory-grid">
        <button
          v-for="topic in topics"
          :key="topic.name"
          :class="{ active: selected === topic.name }"
          @click="select(topic.name)"
        >
          <span>{{ topic.name }}<small>{{ topic.category }}</small></span>
          <ChevronRight :size="14" />
        </button>
      </div>
      <div v-if="!topics.length" class="empty-state">没有匹配的专题，请调整关键词。</div>
    </section>

    <section v-if="detail" class="panel topic-detail">
      <div class="panel-heading">
        <div>
          <span class="quiet-badge">{{ detail.category }}</span>
          <h2>{{ detail.name }}</h2>
        </div>
        <div class="heading-actions">
          <button class="button outline" @click="emit('browse', detail.name)">
            全部练习<ArrowRight :size="14" />
          </button>
          <button
            class="button primary"
            :disabled="!!busy || state.workspace.profile.topics.includes(detail.name)"
            @click="emit('add', detail.name)"
          >
            <Check v-if="state.workspace.profile.topics.includes(detail.name)" :size="14" />
            <Plus v-else :size="14" />
            {{ state.workspace.profile.topics.includes(detail.name) ? '已在方向中' : '加入训练方向' }}
          </button>
        </div>
      </div>
      <p>{{ detail.summary }}</p>
      <div class="prerequisites">
        <span>前置知识</span>
        <button v-for="name in detail.prerequisites" :key="name" class="tag" @click="select(name)">
          {{ name }}
        </button>
        <span v-if="!detail.prerequisites.length" class="muted">无硬性前置，可直接上手</span>
      </div>
      <div class="study-checklist">
        <h3>实战检查清单</h3>
        <ul>
          <li v-for="step in detail.steps" :key="step">{{ step }}</li>
        </ul>
      </div>
    </section>
  </div>
  <div v-if="detail" class="section-heading">
    <h2>{{ detail.name }} · 对应题库</h2>
    <span>支持直接将题目加入本周训练计划</span>
  </div>
  <ProblemLibrary
    v-if="detail"
    :topics="state.topics"
    :revision="state.revision"
    :initial-topic="detail.name"
    :plan-problem-ids="planProblemIds"
    :busy="busy"
    @add-to-plan="emit('add-to-plan', $event)"
  />
</template>

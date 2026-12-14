<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { Copy, Trash2, Plus, X, Clock3, Target, ArrowUpRight, LoaderCircle, RotateCw } from 'lucide-vue-next'
import { api } from '../api'
import type { PlanTemplate, Problem, TemplateIntent } from '../types'
import { cfRank } from '../utils/cf'

const props = defineProps<{
  demo: boolean
  hasPlan: boolean
  revision: number
  username: string
  problems: Record<string, Problem>
  pendingIntent: TemplateIntent | null
  embedded?: boolean
}>()
const emit = defineEmits<{
  (e: 'use', template: PlanTemplate): void
  (e: 'notify', text: string, error?: boolean): void
  (e: 'login-required', intent: TemplateIntent): void
  (e: 'intent-consumed'): void
}>()

const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const templates = ref<PlanTemplate[]>([])
const loading = ref(false)
const error = ref('')
const busy = ref('')
const query = ref('')
const topic = ref('all')
const sort = ref<'popular' | 'recent'>('popular')
const showSave = ref(false)
const form = ref({ title: '', description: '' })

const topics = computed(() => {
  const set = new Set<string>()
  templates.value.forEach((item) => item.topics.forEach((name) => set.add(name)))
  return [...set]
})
const visible = computed(() => {
  const q = query.value.trim().toLowerCase()
  const result = templates.value.filter((item) => {
    if (topic.value !== 'all' && !item.topics.includes(topic.value)) return false
    if (!q) return true
    return [item.title, item.description, item.author, ...item.topics].some((value) =>
      value.toLowerCase().includes(q),
    )
  })
  return sort.value === 'popular'
    ? [...result].sort((a, b) => b.useCount - a.useCount)
    : result
})
function openSave() {
  if (props.demo) {
    emit('login-required', { type: 'save' })
    return
  }
  if (!props.hasPlan) {
    emit('notify', '请先生成一套训练计划，再保存为共享方案', true)
    return
  }
  showSave.value = !showSave.value
}
function message(err: unknown, fallback: string) {
  return err instanceof Error ? err.message : fallback
}
async function load() {
  loading.value = true
  error.value = ''
  try {
    templates.value = await api<PlanTemplate[]>('/templates')
  } catch (e) {
    error.value = message(e, '方案库加载失败，请重试')
  } finally {
    loading.value = false
  }
}
async function save() {
  const title = form.value.title.trim()
  if (!title) {
    emit('notify', '请填写方案名称', true)
    return
  }
  busy.value = 'save'
  try {
    await api('/templates', 'POST', { title, description: form.value.description.trim() })
    form.value = { title: '', description: '' }
    showSave.value = false
    emit('notify', '方案已保存到方案库')
    await load()
  } catch (e) {
    emit('notify', message(e, '保存方案失败'), true)
  } finally {
    busy.value = ''
  }
}
function apply(item: PlanTemplate) {
  if (props.demo) {
    emit('login-required', { type: 'use', template: item })
    return
  }
  if (!window.confirm(`采用「${item.title}」作为本周训练计划？当前计划会先存入历史，可随时撤销。`)) return
  emit('use', item)
}
async function remove(item: PlanTemplate) {
  if (!window.confirm(`删除你保存的「${item.title}」？`)) return
  busy.value = item.id
  try {
    await api(`/templates/${item.id}`, 'DELETE')
    emit('notify', '方案已删除')
    await load()
  } catch (e) {
    emit('notify', message(e, '删除方案失败'), true)
  } finally {
    busy.value = ''
  }
}
function totalMinutes(item: PlanTemplate) {
  return item.plan.tasks.reduce((sum, task) => sum + task.minutes, 0)
}
function formatDate(value: string) {
  return new Intl.DateTimeFormat('zh-CN', { month: 'short', day: 'numeric' }).format(new Date(value))
}
function taskLabel(item: PlanTemplate, problemId: string) {
  return item.problemTitles?.[problemId] || props.problems[problemId]?.title || problemId
}

watch(() => props.username, () => { void load() })
watch([() => props.demo, () => props.hasPlan], ([demo, hasPlan]) => {
  if (demo || !hasPlan) showSave.value = false
})
watch(
  [() => props.demo, () => props.pendingIntent],
  ([demo, intent]) => {
    if (demo || !intent) return
    if (intent.type === 'save') {
      if (props.hasPlan) {
        showSave.value = true
        emit('notify', '登录成功，填写名称后即可保存当前方案')
      } else {
        emit('notify', '登录成功；请先生成训练计划，再保存为共享方案', true)
      }
    } else {
      apply(intent.template)
    }
    emit('intent-consumed')
  },
  { immediate: true },
)
onMounted(() => { void load() })
</script>

<template>
  <div class="templates-page">
    <div class="templates-toolbar">
      <div v-if="!embedded">
        <h1>精选训练方案库</h1>
        <p>内置经典 ACM 阶梯周训套题，也支持把你打磨好的周计划沉淀为可复用方案。</p>
      </div>
      <div v-else class="templates-inline-intro">
        <strong>经典阶梯题单与共享方案</strong>
        <span>一键导入为本周训练计划，原计划自动存入历史可撤销</span>
      </div>
      <div class="heading-actions">
        <button class="button outline" type="button" :disabled="loading" @click="load">
          <RotateCw v-if="!loading" :size="14" />
          <LoaderCircle v-else :size="14" class="spinning" />刷新
        </button>
        <button class="button primary" type="button" @click="openSave">
          <Plus :size="15" />保存当前周计划
        </button>
      </div>
    </div>

    <section v-if="showSave" class="panel save-panel">
      <div class="panel-heading">
        <h2>保存当前周计划为方案</h2>
        <button class="icon-button" aria-label="收起" @click="showSave = false"><X :size="18" /></button>
      </div>
      <p class="panel-note">仅保存题目与每日排期快照，不会带出你的个人复盘与执行状态。</p>
      <form @submit.prevent="save">
        <label>方案名称<input v-model="form.title" maxlength="60" required placeholder="例如：二分与双指针稳步周训" /></label>
        <label>适用说明（选填）<textarea v-model="form.description" maxlength="500" rows="2"
          placeholder="例如：适合 CF 1200 左右，每天 60 分钟，重点练边界判定。" /></label>
        <div class="save-actions">
          <button class="button primary" type="submit" :disabled="busy === 'save'">
            {{ busy === 'save' ? '正在保存' : '保存到方案库' }}
          </button>
          <button class="button outline" type="button" @click="showSave = false">取消</button>
        </div>
      </form>
    </section>

    <section class="panel filter-panel">
      <div class="filter-grid">
        <label>搜索<input v-model="query" placeholder="按方案名称、说明或作者筛选" /></label>
        <label>专题<select v-model="topic">
          <option value="all">全部专题</option>
          <option v-for="name in topics" :key="name" :value="name">{{ name }}</option>
        </select></label>
        <label>排序<select v-model="sort">
          <option value="popular">按采用热度</option>
          <option value="recent">按最新保存</option>
        </select></label>
      </div>
    </section>

    <div v-if="error" class="notice error" role="alert">{{ error }}</div>
    <div v-else-if="loading" class="panel empty-state">正在加载训练方案…</div>
    <div v-else-if="!visible.length" class="panel empty-state">没有匹配的方案，试试调整筛选条件。</div>

    <div v-else class="template-grid">
      <article v-for="item in visible" :key="item.id" class="panel template-card" :class="{ curated: item.author === '循练精选' }">
        <div class="template-head">
          <div>
            <span v-if="item.author === '循练精选'" class="curated-badge">精选套题</span>
            <span v-else class="shared-badge">共享方案</span>
            <h2>{{ item.title }}</h2>
            <p class="template-author">{{ item.author }} · {{ formatDate(item.createdAt) }}</p>
          </div>
          <span
            v-if="item.level"
            class="rating-pill mono"
            :style="{
              color: cfRank(item.level).color,
              background: cfRank(item.level).bg,
              borderColor: cfRank(item.level).border,
            }"
          >
            {{ item.level }}
          </span>
        </div>
        <p class="template-description">{{ item.description || '展开下方任务列表查看具体题目与时间安排。' }}</p>
        <div v-if="item.topics.length" class="template-topics">
          <span v-for="name in item.topics.slice(0, 5)" :key="name">{{ name }}</span>
        </div>
        <div class="template-meta mono">
          <span><Target :size="13" />{{ item.taskCount }} 题</span>
          <span><Clock3 :size="13" />约 {{ totalMinutes(item) }}m</span>
          <span>采用 {{ item.useCount }} 次</span>
        </div>
        <ul class="template-tasks">
          <li v-for="task in item.plan.tasks.slice(0, 6)" :key="task.id">
            <span>{{ weekdays[task.day] || '待定' }}</span>
            <strong>{{ taskLabel(item, task.problemId) }}</strong>
            <small class="mono">{{ task.minutes }}m</small>
          </li>
          <li v-if="item.plan.tasks.length > 6" class="more">还有 {{ item.plan.tasks.length - 6 }} 题…</li>
        </ul>
        <div class="template-actions">
          <button class="button primary" type="button" :disabled="!!busy" @click="apply(item)">
            <Copy :size="14" />采用为本周计划<ArrowUpRight :size="14" />
          </button>
          <button v-if="item.mine && item.author !== '循练精选'" class="button outline" type="button" :disabled="!!busy" @click="remove(item)">
            <Trash2 :size="14" />删除
          </button>
        </div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.templates-page { display: grid; gap: 16px; align-content: start; }
.templates-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}
.templates-inline-intro {
  display: grid;
  gap: 3px;
}
.templates-inline-intro strong { font-size: 17px; color: var(--ink); }
.templates-inline-intro span { font-size: 13.5px; color: var(--muted); }
.save-panel, .filter-panel { padding: 18px 20px; }
.save-panel form { display: grid; gap: 12px; margin-top: 12px; max-width: 720px; }
.save-panel label, .filter-grid label { display: grid; gap: 6px; font-size: 13.5px; color: var(--ink-soft); font-weight: 500; }
.save-actions { display: flex; gap: 10px; }
.filter-grid { display: grid; grid-template-columns: 2fr 1fr 1fr; gap: 12px; align-items: end; }
.template-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 16px; align-items: stretch; }
.template-card { display: flex; flex-direction: column; gap: 12px; padding: 18px 20px; }
.template-card:hover { box-shadow: var(--shadow-hover); border-color: var(--border-strong); }
.template-card.curated { border-color: #d1d5db; }
.template-head { display: flex; justify-content: space-between; gap: 12px; align-items: flex-start; }
.template-head > div { min-width: 0; }
.curated-badge, .shared-badge { display: inline-flex; align-items: center; font-size: 12px; font-weight: 650; padding: 2px 9px; border-radius: 5px; }
.curated-badge { background: #111827; color: #ffffff; }
.shared-badge { background: #f3f4f6; color: #374151; }
.template-head h2 { margin: 8px 0 4px; font-size: 16.5px; line-height: 1.4; color: var(--ink); }
.template-author { margin: 0; font-size: 13px; color: var(--muted); }
.template-description { margin: 0; line-height: 1.6; color: var(--ink-soft); font-size: 13.5px; min-height: 40px; }
.template-topics { display: flex; flex-wrap: wrap; gap: 6px; }
.template-topics span { padding: 2px 9px; border-radius: 5px; background: #f9fafb; color: var(--ink-soft); font-size: 12.5px; border: 1px solid var(--border); }
.template-meta { display: flex; flex-wrap: wrap; gap: 14px; font-size: 13px; color: var(--muted); }
.template-meta span { display: inline-flex; gap: 5px; align-items: center; }
.template-tasks { list-style: none; padding: 10px 12px; margin: 0; display: grid; gap: 4px; background: #f9fafb; border: 1px solid var(--border); border-radius: 8px; }
.template-tasks li { display: grid; grid-template-columns: 42px minmax(0, 1fr) auto; gap: 8px; align-items: center; font-size: 13.5px; padding: 3px 0; }
.template-tasks li span { color: var(--muted); font-size: 12.5px; }
.template-tasks li strong { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 500; color: var(--ink); }
.template-tasks li small { color: var(--muted); white-space: nowrap; }
.template-tasks li.more { display: block; color: var(--muted); font-size: 12.5px; text-align: center; }
.template-actions { display: flex; gap: 10px; align-items: center; margin-top: auto; padding-top: 12px; border-top: 1px solid var(--border); }
.template-actions .button.primary { flex: 1; }
@media (max-width: 860px) { .filter-grid { grid-template-columns: 1fr; } }
</style>

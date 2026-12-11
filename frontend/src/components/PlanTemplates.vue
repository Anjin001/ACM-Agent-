<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { Bookmark, Copy, Trash2, Search, Plus, X, Clock3, Target, ArrowUpRight, LoaderCircle, RotateCw } from 'lucide-vue-next'
import { api } from '../api'
import type { PlanTemplate, Problem, TemplateIntent } from '../types'

const props = defineProps<{
  demo: boolean
  hasPlan: boolean
  revision: number
  username: string
  problems: Record<string, Problem>
  pendingIntent: TemplateIntent | null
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
const sort = ref<'recent' | 'popular'>('recent')
const showSave = ref(false)
const form = ref({ title: '', description: '' })

const topics = computed(() => {
  const set = new Set<string>()
  templates.value.forEach(item => item.topics.forEach(name => set.add(name)))
  return [...set]
})
const visible = computed(() => {
  const q = query.value.trim().toLowerCase()
  const result = templates.value.filter(item => {
    if (topic.value !== 'all' && !item.topics.includes(topic.value)) return false
    if (!q) return true
    return [item.title, item.description, item.author, ...item.topics]
      .some(value => value.toLowerCase().includes(q))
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

function message(error: unknown, fallback: string) {
  return error instanceof Error ? error.message : fallback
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
    emit('notify', '方案已保存到共享方案库，后来的人也能采用')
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
  if (!window.confirm(`采用「${item.title}」作为本周训练计划？当前计划会先存入历史，可以撤销。`)) return
  emit('use', item)
}
async function remove(item: PlanTemplate) {
  if (!window.confirm(`删除你保存的「${item.title}」？其他学员将无法再采用这套方案。`)) return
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

watch(() => props.username, () => { void load() })
watch([() => props.demo, () => props.hasPlan], ([demo, hasPlan]) => {
  if (demo || !hasPlan) showSave.value = false
})
// 演示空间点击保存/采用时先弹登录框；登录成功后接着执行刚才的动作。
watch([() => props.demo, () => props.pendingIntent], ([demo, intent]) => {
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
}, { immediate: true })
onMounted(() => { void load() })
</script>

<template>
  <div class="templates-page">
    <div class="page-heading">
      <div>
        <h1>把好用的训练安排，留给下一个人。</h1>
        <p>用完后保存方案，后来的人可以直接采用，再从自己的进度开始练。</p>
      </div>
      <div class="heading-actions">
        <button class="button outline" type="button" @click="load" :disabled="loading">
          <RotateCw v-if="!loading" :size="15" />
          <LoaderCircle v-else :size="15" class="spinning" />刷新
        </button>
        <button class="button primary" type="button" @click="openSave">
          <Plus :size="16" />保存当前方案
        </button>
      </div>
    </div>

    <section v-if="showSave" class="panel save-panel">
      <div class="panel-heading">
        <h2>保存当前周计划</h2>
        <button class="icon-button" aria-label="收起" @click="showSave = false"><X :size="18" /></button>
      </div>
      <p class="panel-note">保存的是题目与时间安排的快照。原作者的执行状态、复盘与教练依据不会带过去。</p>
      <form @submit.prevent="save">
        <label>方案名称<input v-model="form.title" maxlength="60" required placeholder="例如：二分与搜索入门四周稳步版" /></label>
        <label>怎么用、适合谁（选填）<textarea v-model="form.description" maxlength="500" rows="3"
          placeholder="例如：每天 60 分钟，先做二分判定再做搜索状态，卡住时先手算样例。" /></label>
        <div class="save-actions">
          <button class="button primary" type="submit" :disabled="busy === 'save'">
            {{ busy === 'save' ? '正在保存' : '保存到方案库' }}
          </button>
          <button class="button outline" type="button" @click="showSave = false">取消</button>
        </div>
      </form>
    </section>

    <div v-if="demo" class="notice">
      <Bookmark :size="16" />演示空间可以浏览共享方案；点击“保存当前方案”或“采用这套方案”会先进入登录，登录后继续。
    </div>
    <div v-else-if="!hasPlan" class="notice">
      <Bookmark :size="16" />先生成一套周训练计划，觉得好用时再保存下来。
    </div>

    <section class="panel filter-panel">
      <div class="filter-grid">
        <label>搜索<input v-model="query" placeholder="按名称、说明或作者查找" /></label>
        <label>专题<select v-model="topic">
          <option value="all">全部专题</option>
          <option v-for="name in topics" :key="name" :value="name">{{ name }}</option>
        </select></label>
        <label>排序<select v-model="sort">
          <option value="recent">最近保存</option>
          <option value="popular">最常被采用</option>
        </select></label>
      </div>
    </section>

    <div v-if="error" class="notice error" role="alert">{{ error }}</div>
    <div v-else-if="loading" class="panel empty-state">正在加载共享方案…</div>
    <div v-else-if="!visible.length" class="panel empty-state">
      还没有符合条件的方案。生成一套训练计划后，把它保存下来吧。
    </div>

    <div v-else class="template-grid">
      <article v-for="item in visible" :key="item.id" class="panel template-card">
        <div class="template-head">
          <div>
            <span class="section-kicker"><Bookmark :size="14" />共享训练方案</span>
            <h2>{{ item.title }}</h2>
            <p class="template-author">{{ item.author }} · {{ formatDate(item.createdAt) }}</p>
          </div>
          <span v-if="item.mine" class="quiet-badge">我保存的</span>
        </div>
        <p class="template-description">{{ item.description || '作者没有填写说明，展开任务看看具体安排。' }}</p>
        <div v-if="item.topics.length" class="template-topics">
          <span v-for="name in item.topics.slice(0, 5)" :key="name">{{ name }}</span>
        </div>
        <div class="template-meta">
          <span><Target :size="14" />{{ item.taskCount }} 个任务</span>
          <span><Clock3 :size="14" />约 {{ totalMinutes(item) }} 分钟</span>
          <span v-if="item.level">起点 {{ item.level }}</span>
          <span>被采用 {{ item.useCount }} 次</span>
        </div>
        <ul class="template-tasks">
          <li v-for="task in item.plan.tasks.slice(0, 5)" :key="task.id">
            <span>{{ weekdays[task.day] || '待定' }}</span>
            <strong>{{ problems[task.problemId]?.title || task.problemId }}</strong>
            <small>{{ task.minutes }} 分钟</small>
          </li>
          <li v-if="item.plan.tasks.length > 5" class="more">还有 {{ item.plan.tasks.length - 5 }} 个任务…</li>
        </ul>
        <div class="template-actions">
          <button class="button primary" type="button" :disabled="!!busy" @click="apply(item)">
            <Copy :size="15" />采用这套方案<ArrowUpRight :size="14" />
          </button>
          <button v-if="item.mine" class="button outline" type="button" :disabled="!!busy" @click="remove(item)">
            <Trash2 :size="15" />删除
          </button>
        </div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.templates-page { display: grid; gap: 18px; align-content: start; }
/* 页面标题与其他页面保持一致：取消与网格间距叠加后过大的空白 */
.templates-page .page-heading { margin-bottom: 0; }
.templates-page .page-heading p { max-width: 720px; }
.heading-actions { gap: 10px; flex-wrap: wrap; }

/* 面板类只提供边框和背景，这里补上和其他页面一致的内边距，避免文字贴边 */
.save-panel, .filter-panel { padding: 22px 23px; }
.save-panel .panel-heading { margin-bottom: 4px; }
.save-panel .panel-heading h2 { font-size: 15px; }
.save-panel .panel-note { margin-top: 6px; }
.save-panel form { display: grid; gap: 14px; margin-top: 16px; max-width: 760px; }
.save-panel label, .filter-grid label { display: grid; gap: 7px; font-size: 12px; color: #5c6b84; font-weight: 500; }
.save-panel label input, .save-panel label textarea, .filter-grid label input, .filter-grid label select { font-size: 12px; }
.save-actions { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }

.filter-grid { display: grid; grid-template-columns: 2fr 1fr 1fr; gap: 16px; align-items: end; }
.templates-page .notice { margin-bottom: 0; }

.template-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 18px; align-items: stretch; }
.template-card { display: flex; flex-direction: column; gap: 14px; padding: 22px 23px; }
.template-head { display: flex; justify-content: space-between; gap: 12px; align-items: flex-start; }
.template-head > div { min-width: 0; }
.template-head h2 { margin: 10px 0 6px; font-size: 16px; line-height: 1.5; color: #202b40; word-break: break-word; }
.template-author { margin: 0; font-size: 12px; color: var(--muted); }
.template-description { margin: 0; line-height: 1.8; color: #61708a; font-size: 12px; min-height: 44px; }
.template-topics { display: flex; flex-wrap: wrap; gap: 7px; }
.template-topics span { padding: 4px 10px; border-radius: 20px; background: #eef3ff; color: #3159d9; font-size: 11px; }
.template-meta { display: flex; flex-wrap: wrap; gap: 14px; font-size: 11px; color: var(--muted); }
.template-meta span { display: inline-flex; gap: 5px; align-items: center; }
.template-tasks { list-style: none; padding: 10px 12px; margin: 0; display: grid; gap: 2px; background: #f7f9fd; border: 1px solid var(--border); border-radius: 8px; }
.template-tasks li { display: grid; grid-template-columns: 40px minmax(0, 1fr) auto; gap: 8px; align-items: center; font-size: 12px; padding: 4px 0; }
.template-tasks li span { color: #6b7c99; }
.template-tasks li strong { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 500; color: #33415c; }
.template-tasks li small { color: var(--muted); white-space: nowrap; }
.template-tasks li.more { display: block; color: var(--muted); font-size: 11px; text-align: center; }
.template-actions { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin-top: auto; padding-top: 14px; border-top: 1px solid var(--border); }
.template-actions .button.primary { flex: 1; }
@media (max-width: 860px) { .filter-grid { grid-template-columns: 1fr; } }
</style>

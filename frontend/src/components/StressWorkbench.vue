<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  CheckCircle2,
  Copy,
  FileCode2,
  FolderUp,
  Play,
  RefreshCw,
  Settings2,
  ShieldCheck,
  Sparkles,
  Square,
  Terminal,
  Wrench,
} from 'lucide-vue-next'
import { api } from '../api'
import { detectEdits } from '../../../desktop/debug-trace.mjs'
import { drinkDemo } from '../stressFixtures'
import CodeEditor from './CodeEditor.vue'
import type { CapturedProblem } from '../desktop'

const props = defineProps<{
  taskId: string
  username: string
  problemCode: string
  problemTitle?: string
  problemUrl?: string
  aiConfigured: boolean
  initialOpen?: boolean
  embedded?: boolean
  allowRecall?: boolean
  demoUser?: boolean
}>()

const emit = defineEmits<{
  'send-to-runner': [payload: CapturedProblem]
  diagnosed: []
  'keep-example': [value: Sample]
}>()

type Parts = { generator: string; reference: string; candidate: string }
type Sample = { input: string; expected: string }
type Draft = { files: Parts; design: string; comparisonNote: string; exactOutput: boolean }
type Template = { name: string; text: string }
type Row = { size: number; samples: number; medianMs: number | null; medianCpuMs: number | null; peakKiB: number | null }

interface Job {
  id: string
  mode: string
  status: string
  done: number
  total: number
  message: string
  events: { step: string; text: string; at: number }[]
  example?: {
    kind: string
    round: number
    seed: number
    size: number
    input: string
    expected: string
    actual: string
    note: string
  }
  rows: Row[]
  trend?: { timeExponent: number | null; memoryExponent: number | null; note: string }
  files: Parts
  settings?: {
    seed: number
    rounds?: number
    size?: number
    scales?: number[]
    sampleCount: number
    customInput?: string
    environment: string
  }
}

const root = '/practice/' + encodeURIComponent(props.taskId) + '/stress'
const editorItems: { role: keyof Parts; title: string; hint: string }[] = [
  { role: 'generator', title: '生成器 gen.cpp', hint: '读取 seed 与 scale，输出合法输入' },
  { role: 'reference', title: '参考程序 std.cpp', hint: '暴力或可信正解（压测可不填）' },
  { role: 'candidate', title: '待测程序 sol.cpp', hint: '你的解法' },
]

const activeEditor = ref<keyof Parts>('candidate')
const showAiDrawer = ref(false)
const showConfigPanel = ref(false)
const showSnapshot = ref(false)

const files = ref<Parts>({ generator: '', reference: '', candidate: '' })
const templates = ref<Template[]>([])
const key = 'xunlian:stress-templates:v1:' + encodeURIComponent(props.username)
const favorite = ref('')
const templateName = ref('')
const style = ref('')
const statement = ref('')
const statementSource = ref('')
const sourceUrl = ref('')
const samples = ref<Sample[]>([])
const useSamples = ref(false)
const includeCandidate = ref(false)
const allowModel = ref(false)
const compareOverride = ref(false)
const draft = ref<Draft>()
const currentDesign = ref('')
let generatedCandidate = ''
function excluded(text: string) {
  const code = text.trim()
  return !code || !!props.demoUser || code === drinkDemo.candidate.trim() || code === generatedCandidate
}
const riskyOutput = ref(false)
const reviewed = ref(false)
const mode = ref<'compare' | 'stress'>('compare')
const rounds = ref(10)
const seed = ref(1)
const size = ref(12)
const scales = ref('500, 1000, 2000, 4000')
const extraInput = ref('')
const working = ref('')
const error = ref('')
const note = ref('')
const status = ref<{ ready: boolean; message: string }>()
const checkingDocker = ref(false)
const job = ref<Job>()

const active = computed(() => job.value?.status === 'queued' || job.value?.status === 'running')
const locked = computed(() => !!working.value || active.value)
const editorEmpty = computed(() => Object.values(files.value).every((v) => !v.trim()))
const hasRequired = computed(
  () =>
    !!(
      files.value.generator.trim() &&
      files.value.candidate.trim() &&
      (mode.value === 'stress' || files.value.reference.trim())
    ),
)
const canRun = computed(
  () =>
    !locked.value &&
    status.value?.ready !== false &&
    reviewed.value &&
    hasRequired.value &&
    (mode.value === 'stress' || !riskyOutput.value || compareOverride.value),
)
const currentEditorMeta = computed(
  () => editorItems.find((item) => item.role === activeEditor.value) || editorItems[2],
)
const snapshotEditorItems = computed(() =>
  editorItems.filter((item) => !!job.value?.files[item.role]),
)

let timer: ReturnType<typeof setTimeout> | undefined
let disposed = false
let initialized = false

watch(
  files,
  () => {
    reviewed.value = false
  },
  { deep: true, flush: 'sync' },
)
watch([mode, useSamples], () => {
  reviewed.value = false
})

function label(v: number | null | undefined) {
  return v == null ? '—' : String(v)
}

async function run(labelText: string, action: () => Promise<void>) {
  if (working.value) return
  working.value = labelText
  error.value = ''
  note.value = ''
  try {
    await action()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '请求未完成'
  } finally {
    working.value = ''
  }
}

function showResult(next: Job | null | undefined) {
  if (disposed || !next?.id) return
  job.value = next
  if (!active.value) emit('diagnosed')
  if (timer) clearTimeout(timer)
  if (active.value) timer = setTimeout(() => void poll(next.id), 600)
}

async function poll(id: string) {
  if (disposed) return
  try {
    showResult(await api<Job>(root + '/jobs/' + encodeURIComponent(id)))
  } catch {
    error.value = '暂时无法获取进度；可以刷新进度，运行不会因此重启。'
  }
}

onUnmounted(() => {
  disposed = true
  if (timer) clearTimeout(timer)
})

function initOnce() {
  if (initialized) return
  initialized = true
  void probe()
  try {
    const saved = JSON.parse(localStorage.getItem(key) ?? '[]')
    if (Array.isArray(saved)) {
      templates.value = saved
        .filter((x: Template) => typeof x?.name === 'string' && typeof x?.text === 'string')
        .slice(0, 8)
    }
  } catch {
    /* optional browser storage */
  }
  void run('恢复进度', async () => {
    const latest = await api<Job | null>(root + '/jobs/latest')
    if (latest?.files && editorEmpty.value) files.value = { ...latest.files }
    showResult(latest)
  })
}

function checkedOpen(event?: Event) {
  if (event && !(event.currentTarget as HTMLDetailsElement).open) return
  initOnce()
}

onMounted(() => {
  if (props.initialOpen || props.embedded) initOnce()
})

// Docker 检查可能较慢，不占用编辑器和 AI 起草的操作锁。
async function probe() {
  if (checkingDocker.value) return
  checkingDocker.value = true
  try {
    status.value = await api(root + '/readiness')
  } catch (e) {
    status.value = { ready: false, message: e instanceof Error ? e.message : '无法检查 Docker 环境' }
  } finally {
    checkingDocker.value = false
  }
}

async function readSource() {
  const v = await api<{ text: string; source: string; url: string; samples: Sample[] }>(root + '/statement')
  statementSource.value = v.source
  sourceUrl.value = v.url
  samples.value = v.samples
  useSamples.value = v.samples.length > 0
  if (!v.text) {
    note.value = '没读到公开题面。可以直接粘贴题意、输入输出和约束。'
    return
  }
  statement.value = v.text
}

function fillStatement() {
  return run('读取题面', readSource)
}

function loadTemplate() {
  const item = templates.value.find((t) => t.name === favorite.value)
  if (item) {
    templateName.value = item.name
    style.value = item.text
  }
}

function saveTemplate() {
  const name = templateName.value.trim()
  if (!name || !style.value.trim()) {
    error.value = '请输入模板名称和内容'
    return
  }
  const next = [{ name, text: style.value }, ...templates.value.filter((t) => t.name !== name)].slice(0, 8)
  try {
    localStorage.setItem(key, JSON.stringify(next))
    templates.value = next
    favorite.value = name
    note.value = '模板已保存到这个浏览器，不会自动发送给 AI。'
  } catch {
    error.value = '浏览器没有保存模板；内容仍在这里，可以复制。'
  }
}

function removeTemplate() {
  const next = templates.value.filter((t) => t.name !== favorite.value)
  try {
    localStorage.setItem(key, JSON.stringify(next))
    templates.value = next
    favorite.value = ''
  } catch {
    error.value = '未能删除本机模板'
  }
}

function generate(fromTemplate: boolean) {
  return run('生成可审查草稿', async () => {
    if (!statement.value.trim()) await readSource()
    if (!statement.value.trim()) return
    draft.value = await api<Draft>(root + '/generate', 'POST', {
      statement: statement.value,
      template: fromTemplate ? style.value : '',
      includeCandidate: includeCandidate.value,
      allowModel: allowModel.value,
    })
    note.value = '生成了草稿，还没有运行，也没有覆盖你现有的程序。'
  })
}

function applyDraft() {
  if (!draft.value) return
  const d = draft.value
  files.value = {
    generator: d.files.generator,
    reference: d.files.reference,
    candidate: d.files.candidate || files.value.candidate,
  }
  if (d.files.candidate) generatedCandidate = d.files.candidate.trim()
  riskyOutput.value = !d.exactOutput
  compareOverride.value = false
  currentDesign.value = [d.design, d.comparisonNote].filter(Boolean).join(' ')
  draft.value = undefined
  reviewed.value = false
  showAiDrawer.value = false
}

function demo() {
  if (!editorEmpty.value) return
  files.value = { ...drinkDemo }
  currentDesign.value = '演示程序故意把等于预算的商店漏掉。生成器会造出等号命中的查询；待测程序不是你的代码。'
}

function start() {
  return run(mode.value === 'stress' ? '启动压测' : '启动对拍', async () => {
    if (!reviewed.value || !hasRequired.value) return
    const sizes = scales.value
      .trim()
      .split(/[\s,，]+/)
      .filter(Boolean)
      .map(Number)
    if (
      mode.value === 'stress' &&
      (sizes.length < 3 ||
        sizes.length > 5 ||
        sizes.some((n, i) => !Number.isInteger(n) || n < 1 || n > 100000 || (i > 0 && n <= sizes[i - 1]!)))
    ) {
      error.value = '请填 3–5 个递增的整数规模，例如 500, 1000, 2000, 4000'
      return
    }
    const previous = job.value?.files?.candidate || ''
    const candidate = files.value.candidate
    showResult(
      await api<Job>(root + '/jobs', 'POST', {
        mode: mode.value,
        files: { ...files.value },
        skipDiagnosis: excluded(candidate),
        changes: excluded(candidate) || excluded(previous) ? [] : detectEdits(previous, candidate, 'cpp'),
        rounds: rounds.value,
        seed: seed.value,
        size: size.value,
        scales: sizes,
        extraInput: extraInput.value,
        samples: useSamples.value ? samples.value : [],
        reviewed: reviewed.value,
      }),
    )
  })
}

function cancel() {
  return run('取消', async () => {
    if (job.value) showResult(await api<Job>(root + '/jobs/' + encodeURIComponent(job.value.id) + '/cancel', 'POST', {}))
  })
}

async function fromFile(role: keyof Parts, event: Event) {
  const field = event.target as HTMLInputElement
  const file = field.files?.[0]
  if (!file) return
  if (file.size > 24_000) {
    error.value = '单个 C++ 文件最多 24 KB'
    field.value = ''
    return
  }
  try {
    files.value[role] = await file.text()
  } catch {
    error.value = '无法读取文件，可以直接粘贴程序'
  } finally {
    field.value = ''
  }
}

async function copy(text: string) {
  try {
    await navigator.clipboard.writeText(text)
    note.value = '已复制'
  } catch {
    note.value = '无法自动复制，可选中内容后按 Ctrl+C'
  }
}

function sendExampleToRunner() {
  const ex = job.value?.example
  if (!ex?.input) return
  emit('send-to-runner', {
    code: props.problemCode,
    source: excluded(files.value.candidate || job.value?.files.candidate || '') ? 'demo' : 'docker',
    name: props.problemTitle || props.problemCode,
    url: props.problemUrl || sourceUrl.value || '',
    codeText: files.value.candidate || job.value?.files.candidate || '',
    tests: [{ input: ex.input, expected: ex.expected || '' }],
  })
}
</script>

<template>
  <component :is="embedded ? 'section' : 'details'" class="stress-shell" :class="{ panel: !embedded }" :open="embedded ? undefined : initialOpen" @toggle="checkedOpen">
    <summary v-if="!embedded" class="stress-summary">
      <div>
        <strong>Docker 隔离对拍与压测</strong>
        <small>先审查程序，再在隔离容器内运行</small>
      </div>
    </summary>

    <div class="stress-body">
      <div class="stress-head-bar">
        <div class="stress-mode-seg" role="tablist" aria-label="对拍模式切换">
          <button
            type="button"
            role="tab"
            :aria-selected="mode === 'compare'"
            :class="{ active: mode === 'compare' }"
            :disabled="locked"
            @click="mode = 'compare'"
          >
            随机对拍抓 Hack
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="mode === 'stress'"
            :class="{ active: mode === 'stress' }"
            :disabled="locked"
            @click="mode = 'stress'"
          >
            多规模压测
          </button>
        </div>

        <div class="stress-toolbar">
          <button class="button outline compact-btn" type="button" :disabled="locked || checkingDocker" @click="probe">
            <ShieldCheck :size="13" />{{ checkingDocker ? '检查中…' : '检查 Docker 环境' }}
          </button>
          <button
            v-if="problemCode === '706B' && editorEmpty"
            class="button outline compact-btn"
            type="button"
            :disabled="locked"
            @click="demo"
          >
            <Sparkles :size="13" />载入反例演示
          </button>
          <button
            type="button"
            class="button outline compact-btn"
            :class="{ 'is-toggled': showAiDrawer }"
            @click="showAiDrawer = !showAiDrawer"
          >
            <Sparkles :size="13" />{{ showAiDrawer ? '收起 AI 起草' : 'AI 起草与模板' }}
          </button>
          <button
            type="button"
            class="button outline compact-btn"
            :class="{ 'is-toggled': showConfigPanel }"
            @click="showConfigPanel = !showConfigPanel"
          >
            <Settings2 :size="13" />运行参数
          </button>
        </div>
      </div>

      <p class="stress-hint">
        {{
          mode === 'compare'
            ? '生成器从 stdin 读入 seed 与 scale 输出合法数据，分别运行参考程序与待测程序并停在首个反例。'
            : '每个规模跑 3 次，在隔离容器内测量待测程序耗时与峰值内存（压测可不填参考程序）。'
        }}
      </p>

      <div v-if="working" class="stress-banner info" role="status">{{ working }}…</div>
      <div v-if="status" class="stress-banner" :class="status.ready ? 'ok' : 'warn'" role="status">
        {{ status.message }}
        <span v-if="!status.ready">仅隔离运行受限。环境就绪后，请点击“检查 Docker 环境”重新检测。</span>
      </div>
      <div v-if="error" class="stress-banner error" role="alert">{{ error }}</div>
      <div v-if="note" class="stress-banner info" role="status">{{ note }}</div>

      <!-- Collapsible AI Drafting & Template Studio -->
      <section v-if="showAiDrawer" class="stress-subcard">
        <div class="subcard-head">
          <strong><Sparkles :size="14" />AI 起草对拍三件套 & 本机模板</strong>
          <div class="subcard-actions">
            <button type="button" class="button outline compact-btn" :disabled="locked" @click="fillStatement">
              读取本题题面
            </button>
            <a
              v-if="sourceUrl"
              class="text-button"
              :href="sourceUrl"
              target="_blank"
              rel="noopener noreferrer"
            >
              {{ statementSource === 'codeforces' ? 'Codeforces 原文' : '题面来源' }} ↗
            </a>
          </div>
        </div>

        <label class="field-stack">
          <span>题意、输入输出与约束</span>
          <textarea
            v-model="statement"
            rows="4"
            maxlength="18000"
            spellcheck="false"
            :disabled="locked"
            placeholder="读取不到时，可直接粘贴题意与数据范围"
          />
        </label>

        <div class="template-mini-grid">
          <label class="field-stack">
            <span>已保存模板</span>
            <select v-model="favorite" :disabled="locked" @change="loadTemplate">
              <option value="">不选</option>
              <option v-for="t in templates" :key="t.name" :value="t.name">{{ t.name }}</option>
            </select>
          </label>
          <label class="field-stack">
            <span>模板名称</span>
            <input v-model="templateName" maxlength="36" :disabled="locked" placeholder="如：树生成器骨架" />
          </label>
        </div>

        <label class="field-stack">
          <span>代码模板或风格示例</span>
          <CodeEditor
            v-model="style"
            :rows="4"
            :maxlength="12000"
            :disabled="locked"
            compact
            language="C++ 模板"
            placeholder="// 例如你的生成器骨架、mt19937 写法"
          />
        </label>

        <div class="stress-row-actions">
          <button type="button" class="button outline compact-btn" :disabled="locked" @click="saveTemplate">
            保存本机模板
          </button>
          <button v-if="favorite" class="text-button" type="button" :disabled="locked" @click="removeTemplate">
            删除选中模板
          </button>
        </div>

        <p v-if="!aiConfigured" class="stress-hint">尚未配置 AI 模型，但仍可直接导入自己的三份程序对拍。</p>
        <div v-else class="ai-consent-block">
          <label class="stress-check">
            <input v-model="allowModel" type="checkbox" :disabled="locked" />
            <span>允许将题面和本次选用的模板发送给已配置的 AI</span>
          </label>
          <label class="stress-check">
            <input v-model="includeCandidate" type="checkbox" :disabled="locked" />
            <span>也让 AI 写一份待测程序（否则保留我当前的代码）</span>
          </label>
          <div class="stress-row-actions">
            <button type="button" class="button primary compact-btn" :disabled="locked || !allowModel" @click="generate(false)">
              AI 生成草稿
            </button>
            <button
              type="button"
              class="button outline compact-btn"
              :disabled="locked || !allowModel || !style.trim()"
              @click="generate(true)"
            >
              按我的模板生成
            </button>
          </div>
        </div>

        <div v-if="draft" class="draft-preview-card">
          <div class="subcard-head">
            <strong>生成草稿就绪（尚未覆盖编辑器）</strong>
            <button type="button" class="button primary compact-btn" :disabled="locked" @click="applyDraft">
              应用到下方编辑器
            </button>
          </div>
          <p>{{ draft.design }}</p>
          <p v-if="draft.comparisonNote" class="muted">{{ draft.comparisonNote }}</p>
          <p v-if="!draft.exactOutput" class="stress-banner warn">
            输出可能不唯一或需要 Special Judge，请谨慎确认逐项比对。
          </p>
        </div>
      </section>

      <!-- Collapsible Run Configuration -->
      <section v-if="showConfigPanel" class="stress-subcard">
        <div class="subcard-head">
          <strong><Wrench :size="14" />运行参数与额外输入</strong>
        </div>
        <div class="config-grid">
          <label class="field-stack">
            <span>起始种子</span>
            <input v-model.number="seed" type="number" min="0" :disabled="locked" />
          </label>
          <label v-if="mode === 'compare'" class="field-stack">
            <span>最多组数</span>
            <input v-model.number="rounds" type="number" min="1" max="30" :disabled="locked" />
          </label>
          <label v-if="mode === 'compare'" class="field-stack">
            <span>规模参数 (scale)</span>
            <input v-model.number="size" type="number" min="1" max="100000" :disabled="locked" />
          </label>
          <label v-else class="field-stack">
            <span>压测规模（递增逗号分隔）</span>
            <input v-model="scales" :disabled="locked" />
          </label>
        </div>
        <label class="field-stack">
          <span>自定义输入（可选，优先运行）</span>
          <textarea v-model="extraInput" rows="3" maxlength="786432" spellcheck="false" :disabled="locked" />
        </label>
        <label v-if="samples.length" class="stress-check">
          <input v-model="useSamples" type="checkbox" :disabled="locked" />
          <span>先核对已读取的 {{ samples.length }} 组公开样例</span>
        </label>
      </section>

      <p v-if="currentDesign" class="stress-banner info">{{ currentDesign }}</p>

      <!-- Unified Tabbed Code Editor -->
      <div class="editor-workbench">
        <div class="editor-tab-header">
          <div class="editor-tabs" role="tablist">
            <button
              v-for="item in editorItems"
              :key="item.role"
              type="button"
              role="tab"
              :aria-selected="activeEditor === item.role"
              class="editor-tab-btn"
              :class="{ active: activeEditor === item.role, filled: !!files[item.role].trim() }"
              @click="activeEditor = item.role"
            >
              <FileCode2 :size="13" />
              <span>{{ item.title }}</span>
              <i class="filled-dot" />
            </button>
          </div>
          <label class="import-file-btn">
            <FolderUp :size="13" />
            <span>导入文件</span>
            <input
              type="file"
              accept=".cpp,.cc,.cxx,.txt"
              :aria-label="'导入' + currentEditorMeta.title"
              :disabled="locked"
              @change="fromFile(activeEditor, $event)"
            />
          </label>
        </div>

        <p class="editor-role-note">{{ currentEditorMeta.hint }}</p>

        <CodeEditor
          v-model="files[activeEditor]"
          :rows="11"
          :maxlength="24000"
          :disabled="locked"
          :language="currentEditorMeta.title"
          placeholder="// 粘贴或导入 C++17 代码"
        />
      </div>

      <!-- Review Confirmation & Run Bar -->
      <div class="stress-run-footer">
        <div class="stress-checks">
          <label v-if="riskyOutput && mode === 'compare'" class="stress-check">
            <input v-model="compareOverride" type="checkbox" :disabled="locked" />
            <span>我已确认本题输出可按逐项相等比较</span>
          </label>
          <label class="stress-check">
            <input v-model="reviewed" type="checkbox" :disabled="locked" />
            <span>我已审查本次要运行的代码与输入输出格式</span>
          </label>
        </div>

        <div class="stress-row-actions">
          <button class="button primary" type="button" :disabled="!canRun" @click="start">
            <Play :size="14" />{{ mode === 'compare' ? '开始隔离对拍' : '开始隔离压测' }}
          </button>
          <button v-if="active" class="button outline" type="button" :disabled="!!working" @click="cancel">
            <Square :size="13" />取消运行
          </button>
          <button v-if="job" class="text-button" type="button" @click="poll(job.id)">
            <RefreshCw :size="13" />刷新进度
          </button>
        </div>
      </div>

      <!-- Result Card -->
      <section v-if="job" class="stress-result-card" role="status">
        <div class="result-top-row">
          <strong class="result-title">
            <CheckCircle2 v-if="job.status === 'passed'" :size="16" class="text-green" />
            {{ job.message }}
          </strong>
          <span class="mono result-count">{{ job.done }} / {{ job.total }}</span>
        </div>

        <div class="result-progress-track">
          <div class="result-progress-fill" :style="{ width: Math.min(100, Math.round((job.done / Math.max(1, job.total)) * 100)) + '%' }" />
        </div>

        <ol v-if="job.events.length" class="event-log-list mono">
          <li v-for="(event, index) in job.events.slice(-6)" :key="event.at + ':' + index">{{ event.text }}</li>
        </ol>

        <div v-if="job.example" class="counterexample-card">
          <div class="subcard-head">
            <div>
              <strong>{{ job.status === 'found' ? '🎯 捕获首个反例' : '停止原因' }}</strong>
              <small v-if="job.example.round" class="mono muted ml-6">
                第 {{ job.example.round }} 组 · seed={{ job.example.seed }} · scale={{ job.example.size }}
              </small>
            </div>
            <div class="subcard-actions">
              <button
                v-if="job.example.input"
                type="button"
                class="button outline compact-btn"
                @click="copy(job.example.input)"
              >
                <Copy :size="12" />复制输入
              </button>
              <button
                v-if="allowRecall && job.status === 'found' && job.example.input && job.example.expected"
                type="button"
                class="button outline compact-btn"
                @click="emit('keep-example', { input: job.example.input, expected: job.example.expected })"
              >带入复盘回想</button>
              <button
                v-if="job.example.input"
                type="button"
                class="button primary compact-btn"
                @click="sendExampleToRunner"
              >
                <Terminal :size="12" />送到本地对拍台复现
              </button>
            </div>
          </div>
          <p class="stress-hint">{{ job.example.note }}</p>
          <div v-if="job.example.input" class="io-compare-grid">
            <div class="io-col">
              <span>反例输入</span>
              <pre class="mono">{{ job.example.input }}</pre>
            </div>
            <div class="io-col">
              <span>参考输出</span>
              <pre class="mono">{{ job.example.expected }}</pre>
            </div>
            <div class="io-col diff">
              <span>你的实际输出</span>
              <pre class="mono">{{ job.example.actual }}</pre>
            </div>
          </div>
        </div>

        <div v-if="job.rows.length" class="stress-subcard">
          <strong>规模与资源测量结果</strong>
          <div class="bench-table">
            <div v-for="r in job.rows" :key="r.size" class="bench-row mono">
              <span>N = {{ r.size }}</span>
              <span>墙钟 {{ label(r.medianMs) }} ms</span>
              <span>CPU {{ label(r.medianCpuMs) }} ms</span>
              <span>峰值 {{ label(r.peakKiB) }} KiB</span>
            </div>
          </div>
          <p v-if="job.trend" class="stress-hint">
            经验指数：时间 <strong>{{ label(job.trend.timeExponent) }}</strong>，内存 <strong>{{ label(job.trend.memoryExponent) }}</strong>。{{ job.trend.note }}
          </p>
        </div>

        <div class="snapshot-toggle-row">
          <button type="button" class="text-button" @click="showSnapshot = !showSnapshot">
            {{ showSnapshot ? '收起本次运行快照' : '查看本次实际运行的代码快照' }}
          </button>
        </div>

        <div v-if="showSnapshot" class="stress-subcard">
          <p v-if="job.settings" class="stress-hint">
            {{ job.settings.environment }} · 起始种子 {{ job.settings.seed }} · {{ job.settings.sampleCount }} 组样例
          </p>
          <div v-for="item in snapshotEditorItems" :key="item.role" class="snap-item">
            <strong class="mono">{{ item.title }}</strong>
            <pre class="mono">{{ job.files[item.role] }}</pre>
          </div>
        </div>
      </section>
    </div>
  </component>
</template>

<style scoped>
.stress-shell {
  display: grid;
  gap: 12px;
}
.stress-summary {
  padding: 14px 18px;
  cursor: pointer;
  list-style: none;
}
.stress-summary strong {
  display: block;
  font-size: 15px;
}
.stress-summary small {
  color: var(--muted);
  font-size: 12.5px;
}
.stress-body {
  display: grid;
  gap: 12px;
}
.stress-head-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.stress-mode-seg {
  display: inline-flex;
  padding: 3px;
  border-radius: 11px;
  background: var(--accent-soft);
  border: 1px solid var(--border);
  gap: 3px;
}
.stress-mode-seg button {
  padding: 6px 12px;
  border-radius: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--muted);
}
.stress-mode-seg button.active {
  background: var(--surface);
  color: var(--ink);
  box-shadow: var(--shadow-sm);
}
.stress-toolbar {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.is-toggled {
  border-color: var(--ink) !important;
  background: var(--accent-soft) !important;
}
.stress-hint {
  font-size: 12.5px;
  color: var(--muted);
  line-height: 1.55;
}
.stress-banner {
  padding: 9px 12px;
  border-radius: 10px;
  font-size: 13px;
  border: 1px solid var(--border);
  background: var(--surface-subtle);
}
.stress-banner.ok {
  border-color: rgba(22, 163, 74, 0.35);
  background: rgba(22, 163, 74, 0.08);
  color: #15803d;
}
.stress-banner.warn {
  border-color: rgba(217, 119, 6, 0.35);
  background: rgba(245, 158, 11, 0.1);
  color: #b45309;
}
.stress-banner.error {
  border-color: rgba(220, 38, 38, 0.35);
  background: rgba(239, 68, 68, 0.09);
  color: #b91c1c;
}
.stress-banner.info {
  border-color: rgba(59, 130, 246, 0.28);
  background: rgba(59, 130, 246, 0.07);
  color: var(--ink-soft);
}
.stress-subcard {
  display: grid;
  gap: 10px;
  padding: 14px;
  border-radius: 14px;
  border: 1px solid var(--border);
  background: var(--surface-subtle);
}
.subcard-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.subcard-head strong {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13.5px;
}
.subcard-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.field-stack {
  display: grid;
  gap: 5px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-soft);
}
.template-mini-grid,
.config-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 10px;
}
.ai-consent-block {
  display: grid;
  gap: 8px;
  padding-top: 4px;
}
.draft-preview-card {
  display: grid;
  gap: 8px;
  padding: 12px;
  border-radius: 12px;
  background: var(--surface);
  border: 1px solid rgba(59, 130, 246, 0.3);
}
.editor-workbench {
  display: grid;
  gap: 8px;
}
.editor-tab-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.editor-tabs {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.editor-tab-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 11px;
  border-radius: 10px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--muted);
  background: var(--surface-subtle);
  border: 1px solid var(--border);
}
.editor-tab-btn.active {
  background: var(--accent);
  color: var(--accent-ink, #ffffff);
  border-color: var(--accent);
}
.editor-tab-btn .filled-dot {
  width: 6px;
  height: 6px;
  border-radius: 99px;
  background: transparent;
}
.editor-tab-btn.filled .filled-dot {
  background: #22c55e;
}
.import-file-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 10px;
  border-radius: 9px;
  border: 1px dashed var(--border-strong);
  font-size: 12px;
  font-weight: 600;
  color: var(--ink-soft);
  cursor: pointer;
}
.import-file-btn input {
  display: none;
}
.editor-role-note {
  font-size: 12px;
  color: var(--muted);
}
.stress-run-footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 14px;
  border-radius: 14px;
  border: 1px solid var(--border);
  background: var(--surface-subtle);
}
.stress-checks {
  display: grid;
  gap: 6px;
}
.stress-check {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
  color: var(--ink-soft);
  cursor: pointer;
}
.stress-check input[type='checkbox'] {
  width: 15px;
  height: 15px;
  margin: 0;
  padding: 0;
  flex-shrink: 0;
}
.stress-row-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.stress-result-card {
  display: grid;
  gap: 12px;
  padding: 16px;
  border-radius: 14px;
  border: 1px solid var(--border-strong);
  background: var(--surface);
}
.result-top-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
}
.result-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 14.5px;
}
.text-green {
  color: #16a34a;
}
.result-count {
  font-size: 12.5px;
  color: var(--muted);
}
.result-progress-track {
  height: 6px;
  border-radius: 99px;
  background: var(--accent-soft);
  overflow: hidden;
}
.result-progress-fill {
  height: 100%;
  border-radius: 99px;
  background: linear-gradient(90deg, #0ea5e9, #16a34a);
  transition: width 0.25s ease;
}
.event-log-list {
  margin: 0;
  padding-left: 18px;
  font-size: 12px;
  color: var(--muted);
  display: grid;
  gap: 3px;
}
.counterexample-card {
  display: grid;
  gap: 10px;
  padding: 13px;
  border-radius: 12px;
  border: 1px solid rgba(245, 158, 11, 0.35);
  background: rgba(245, 158, 11, 0.06);
}
.io-compare-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.io-col {
  display: grid;
  gap: 4px;
}
.io-col span {
  font-size: 11.5px;
  font-weight: 700;
  color: var(--muted);
}
.io-col pre {
  margin: 0;
  padding: 8px;
  border-radius: 8px;
  background: var(--surface);
  border: 1px solid var(--border);
  font-size: 12px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  max-height: 180px;
  overflow: auto;
}
.io-col.diff pre {
  border-color: rgba(239, 68, 68, 0.4);
}
.bench-table {
  display: grid;
  gap: 6px;
}
.bench-row {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  padding: 7px 10px;
  border-radius: 8px;
  background: var(--surface);
  border: 1px solid var(--border);
  font-size: 12px;
}
.snap-item {
  display: grid;
  gap: 4px;
}
.snap-item pre {
  margin: 0;
  padding: 8px;
  border-radius: 8px;
  background: var(--surface);
  border: 1px solid var(--border);
  font-size: 12px;
  max-height: 200px;
  overflow: auto;
}
@media (max-width: 780px) {
  .io-compare-grid {
    grid-template-columns: 1fr;
  }
  .bench-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>

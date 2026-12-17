<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { CalendarDays, FolderOpen, LoaderCircle, Send, Sparkles } from 'lucide-vue-next'
import { api, ApiError } from '../api'

const props = defineProps<{
  aiConfigured: boolean
  demo: boolean
  level: number
  reviewCount: number
  memoryCount: number
  previewing: boolean
  planReply: string
  focusId?: string
  focusCode?: string
}>()
const emit = defineEmits<{
  notify: [text: string, error?: boolean]
  refresh: []
  preview: []
  settings: []
  memory: []
}>()
const question = defineModel<string>('instruction', { required: true })
const associate = ref(false)
const recallQuestion = ref<string | null>(null)
const input = ref<HTMLTextAreaElement>()
const composer = computed({
  get: () => recallQuestion.value ?? question.value,
  set: (text: string) => {
    if (recallQuestion.value === null) question.value = text
    else recallQuestion.value = text
  },
})
const practiceQuestion = ref(false)
const codePanel = ref<'report' | 'folder' | null>(null)
const reportElement = ref<HTMLDetailsElement>()
const folderElement = ref<HTMLDetailsElement>()
function openCodeSection(showReport: boolean) {
  codePanel.value = showReport ? 'report' : 'folder'
  void nextTick(() => {
    const target = showReport ? reportElement.value : folderElement.value
    target?.scrollIntoView({ block: 'center' })
    if (!showReport) folderElement.value?.querySelector('input')?.focus({ preventScroll: true })
  })
}
function discussProblem(text: string) {
  practiceQuestion.value = true
  recallQuestion.value = text
  void nextTick(() => input.value?.focus())
}
function discussRecall(topic: string, cause: string) {
  practiceQuestion.value = false
  const subject = topic ? topic + '的' + cause : cause
  recallQuestion.value = '关于' + subject + '，我真的记住了吗？请对照我的回想首答和换题记录，给我一个下次能执行的检查动作。'
  void nextTick(() => input.value?.focus())
}
defineExpose({ discussRecall, discussProblem, openCodeSection })
const draftHints = ['我的最近几次失误有什么共性？', '哪些我以为会了，换题还会再犯？', '根据我的 CF 记录，我该从多少分练起？', '这周只练字符串，每天 60 分钟']

interface WorkspaceReport {
  id: string
  revision: number
  folder: string
  engine: string
  summary: string
  level: string
  nextQuestion: string
  files: { name: string; lines: number; chars: number }[]
  scannedFiles: number
  skippedFiles: number
  topics: { name: string; files: number }[]
  recurringIssues: { name: string; files: number }[]
  evidence: { topic: string; file: string; line: number; observation: string }[]
  gaps: string[]
  messages: { role: string; text: string; engine: string; remembered: boolean; evidenceUsed?: string[] }[]
}

interface Folder { path: string; files: number }
interface Hit { file: string; line: number; text: string }
interface Source { file: string; firstLine: number; lines: string[]; more: boolean }
interface Job { status: string; processed: number; total: number; message: string; report: WorkspaceReport | null }

const path = ref('')
const folder = ref<Folder | null>(null)
const query = ref('')
const contentSearch = ref(false)
const hits = ref<Hit[]>([])
const offset = ref(0)
const source = ref<Source | null>(null)
const job = ref<Job | null>(null)
let mounted = true
const report = ref<WorkspaceReport | null>(null)
const busy = ref('')
const useModel = ref(true)
const attachSource = ref(false)
const remember = ref(false)
const engineName: Record<string, string> = { model: '模型分析', rules: '本地规则', fallback: '模型未返回可用结果，已使用本地规则' }

async function run(action: string, work: () => Promise<void>) {
  if (busy.value) return
  busy.value = action
  try {
    await work()
  } catch (error) {
    emit('notify', error instanceof Error ? error.message : '操作未完成，请稍后重试', true)
    if (error instanceof ApiError && error.status === 409) {
      try { report.value = (await api<{ report: WorkspaceReport | null }>('/code/workspace')).report } catch { /* retry on reload */ }
    }
  } finally {
    busy.value = ''
  }
}

async function loadHits(page: number) {
  const params = new URLSearchParams({ q: query.value, content: String(contentSearch.value), offset: String(page) })
  hits.value = await api<Hit[]>('/code/local/search?' + params)
  offset.value = page
}

function openFolder() {
  void run('open', async () => {
    folder.value = await api<Folder>('/code/local', 'POST', { path: path.value.trim() })
    path.value = folder.value.path
    source.value = null
    attachSource.value = false
    query.value = ''
    job.value = null
    await loadHits(0)
  })
}

function find(page = 0) {
  void run('search', () => loadHits(page))
}

function view(file: string, line: number) {
  void run('view', async () => {
    source.value = await api<Source>('/code/local/file?' + new URLSearchParams({ file, line: String(line) }))
    if (folderElement.value) folderElement.value.open = true
    await nextTick()
    document.getElementById('workspace-source-preview')?.scrollIntoView({ block: 'nearest' })
  })
}

async function followScan() {
  while (mounted && job.value?.status === 'running') {
    await new Promise((resolve) => setTimeout(resolve, 600))
    if (!mounted) return
    job.value = await api<Job>('/code/local/scan')
  }
  if (!mounted) return
  if (job.value?.status === 'error') throw new Error(job.value.message)
  if (job.value?.report) {
    report.value = job.value.report
    question.value = ''
    remember.value = false
    emit('refresh')
    emit('notify', '扫描完成，已更新报告和教练记忆')
  }
}

function analyze() {
  void run('analyze', async () => {
    if (!folder.value) return
    job.value = await api<Job>('/code/local/scan?useModel=' + (props.aiConfigured && useModel.value), 'POST')
    await followScan()
  })
}

function seeDraft() {
  document.querySelector('.plan-sheet')?.scrollIntoView({block: 'start'})
}
function ask() {
  void run('chat', async () => {
    if (!composer.value.trim()) return
    const note = composer.value.trim()
    const recall = recallQuestion.value !== null
    const keep = !recall && remember.value
    if (keep && note.length > 300) throw new Error('加入教练记忆的自述最多 300 字')
    const result = await api<WorkspaceReport>('/code/workspace/chat', 'POST', {
      problemId: !recall && associate.value ? props.focusId : undefined,
      workspaceId: report.value?.id,
      revision: report.value?.revision ?? 0,
      sourceFile: !recall && attachSource.value ? source.value?.file : undefined,
      sourceLine: !recall && attachSource.value ? source.value?.firstLine : undefined,
      question: note,
      useModel: props.aiConfigured && useModel.value,
      remember: keep,
    })
    if (props.demo && report.value) result.messages = [...report.value.messages, ...result.messages.slice(-2)].slice(-30)
    report.value = result
    if (recall && recallQuestion.value?.trim() === note) recallQuestion.value = null
    if (!recall && question.value.trim() === note) question.value = ''
    if (!recall) attachSource.value = false
    await nextTick()
    const messages = document.querySelector('.workspace-messages')
    if (messages) messages.scrollTop = messages.scrollHeight
    if (keep) emit('refresh')
    if (!recall) remember.value = false
  })
}

function clear() {
  void run('clear', async () => {
    if (!report.value || !window.confirm('清除当前报告和对话？已明确加入教练记忆的自述可以在记忆面板管理。')) return
    await api('/code/workspace/' + report.value.id + '?revision=' + report.value.revision, 'DELETE')
    report.value = null
    question.value = ''
    remember.value = false
  })
}

onBeforeUnmount(() => { mounted = false })
onMounted(() => run('load', async () => {
  const saved = await api<{ report: WorkspaceReport | null }>('/code/workspace')
  report.value = saved.report
  if (codePanel.value === 'report') openCodeSection(!!saved.report?.folder)
  if (props.demo) return
  folder.value = (await api<{ folder: Folder | null }>('/code/local')).folder
  if (folder.value) {
    path.value = folder.value.path
    await loadHits(0)
    job.value = await api<Job | null>('/code/local/scan')
    if (job.value?.status === 'running') await followScan()
  }
}))
</script>

<template>
  <section class="panel workspace">
    <div class="workspace-header chat-head">
      <h2><Sparkles :size="18" /> 教练对话</h2>
      <button class="model-indicator" type="button" @click="emit('settings')">
        {{ demo ? '演示 · 本地教练' : aiConfigured && useModel ? '已配置 AI' : '本地规则 · 模型设置' }}
      </button>
    </div>
    <div class="context-strip">
      <span>训练起点 {{ level }}</span><span>{{ reviewCount }} 份复盘</span>
      <button type="button" @click="emit('memory')">{{ memoryCount }} 条有效记忆 →</button>
    </div>
    <p v-if="demo" class="workspace-hint">演示对话使用示例记录，离开后清空。登录个人空间后可记住自述、分析本机目录。</p>
    <details v-if="report?.folder" ref="reportElement" class="workspace-report" :open="codePanel === 'report'">
      <summary>目录分析报告 · {{ report.folder }}</summary>
      <div class="workspace-header">
        <div>
          <h3>{{ report.folder }} · 分析报告</h3>
          <p>{{ engineName[report.engine] }} · {{ report.scannedFiles || report.files.length }} 个文件
            <template v-if="report.skippedFiles"> · 跳过 {{ report.skippedFiles }} 个</template>
          </p>
        </div>
        <button v-if="!demo" class="button outline" type="button" :disabled="!!busy" @click="clear">清除报告</button>
      </div>
      <p>{{ report.summary }}</p>
      <div v-if="report.topics?.length" class="workspace-topics">
        <span v-for="topic in report.topics" :key="topic.name">{{ topic.name }} · {{ topic.files }} 个文件</span>
      </div>
      <div class="workspace-assessment">
        <div>
          <h4>当前水平线索</h4>
          <p>{{ report.level }}</p>
        </div>
        <div>
          <h4>查漏补缺</h4>
          <ul><li v-for="(gap, index) in report.gaps" :key="index">{{ gap }}</li></ul>
        </div>
      </div>
      <details v-if="report.evidence.length" open>
        <summary>源码证据（{{ report.evidence.length }}）</summary>
        <ul class="workspace-evidence">
          <li v-for="(item, index) in report.evidence" :key="index">
            <strong>{{ item.topic }}</strong>
            <button v-if="folder" type="button" class="workspace-link" :disabled="!!busy"
              title="在当前打开的目录查看对应位置" @click="view(item.file, item.line)">
              <code>{{ item.file }}:{{ item.line }}</code>
            </button>
            <code v-else>{{ item.file }}:{{ item.line }}</code>
            <p>{{ item.observation }}</p>
          </li>
        </ul>
      </details>

    </details>

      <div class="workspace-chat">
        <div v-if="!report?.messages.length && !planReply" class="chat-welcome">
          <strong>今天想从哪里开始？</strong>
          <p>可以先聊一个卡点，或告诉我这周有几天能练。改计划会先给你看草稿。</p>
          <div class="ask-suggestions">
            <button v-for="hint in draftHints" :key="hint" type="button" @click="composer = hint">{{ hint }}</button>
          </div>
        </div>
        <ol v-if="report?.messages.length" class="workspace-messages" aria-live="polite">
          <li v-for="(message, index) in report.messages" :key="index" :class="message.role">
            <strong>{{ message.role === 'user' ? '你' : '教练' }}</strong>
            <small v-if="message.remembered"> · 发送时记入教练记忆</small>
            <small v-else-if="message.engine && message.engine !== 'model'"> · {{ engineName[message.engine] }}</small>
            <details v-if="message.evidenceUsed?.length">
              <summary>分析记录 · {{ message.evidenceUsed.length }} 项</summary>
              <ul><li v-for="item in message.evidenceUsed" :key="item">{{ item }}</li></ul>
            </details>
            <p>{{ message.text }}</p>
          </li>
        </ol>
        <p v-if="busy === 'chat'" role="status">正在查阅 CF、训练记录、教练记忆与可用的代码证据…</p>
        <div v-if="planReply || previewing" class="plan-reply" role="status">
          <strong>{{ previewing ? '正在制定计划' : '教练 · 计划草稿' }}</strong>
          <button v-if="!previewing" type="button" class="text-button inspect-draft" @click="seeDraft">查看变动 ↓</button>
          <p>{{ previewing ? '正在核对可用时间、已做题和专题范围…' : planReply }}</p>
        </div>
    <details v-if="!demo" ref="folderElement" class="workspace-tools" :open="codePanel === 'folder'">
      <summary>{{ folder ? folder.path : '本地目录与源码' }}</summary>
    <form class="workspace-actions" @submit.prevent="openFolder">
      <input v-model="path" class="workspace-path" aria-label="本机目录路径" placeholder="例如 D:\\ACM\\solutions" />
      <button class="button outline" type="submit" :disabled="!!busy || !path.trim()">
        <FolderOpen :size="17" />打开本机目录
      </button>
    </form>
    <p class="workspace-hint">在资源管理器中复制目录路径，粘贴到这里。本机后端直接读取目录，刷新文件清单可重新打开同一路径。</p>
    <div v-if="folder" class="workspace-selection">
      <p><strong>{{ folder.path }}</strong> · {{ folder.files }} 个 C/C++ 文件</p>
      <form class="workspace-actions" @submit.prevent="find()">
        <input v-model="query" class="workspace-path" maxlength="160" aria-label="搜索代码" placeholder="搜索文件名或代码内容" />
        <label><input v-model="contentSearch" type="checkbox" />搜索内容</label>
        <button type="submit" class="button outline" :disabled="!!busy">搜索</button>
      </form>
      <ul class="workspace-files">
        <li v-for="hit in hits" :key="hit.file + ':' + hit.line">
          <button type="button" class="workspace-link" :disabled="!!busy" @click="view(hit.file, hit.line)">
            {{ hit.file }}<template v-if="hit.text">:{{ hit.line }} · {{ hit.text }}</template>
          </button>
        </li>
      </ul>
      <p v-if="!hits.length">当前页没有匹配文件。</p>
      <div class="workspace-actions">
        <button v-if="offset" class="button outline" type="button" :disabled="!!busy" @click="find(offset - 60)">上一页</button>
        <button v-if="hits.length === 60" class="button outline" type="button" :disabled="!!busy" @click="find(offset + 60)">下一页</button>
      </div>
    </div>
    <section v-if="source" id="workspace-source-preview" class="workspace-selection">
      <div class="workspace-header">
        <strong>{{ source.file }}</strong>
        <button class="button outline" type="button" @click="source = null">关闭预览</button>
      </div>
      <pre class="workspace-source"><code><span v-for="(line, index) in source.lines" :key="index">{{ source.firstLine + index }}  {{ line }}{{ '\n' }}</span></code></pre>
      <div class="workspace-actions">
        <button v-if="source.firstLine > 1" class="button outline" type="button" :disabled="!!busy"
          @click="view(source.file, Math.max(1, source.firstLine - 120))">前 120 行</button>
        <button v-if="source.more" class="button outline" type="button" :disabled="!!busy"
          @click="view(source.file, source.firstLine + source.lines.length)">后 120 行</button>
      </div>
    </section>
    <div class="workspace-actions">
      <label v-if="aiConfigured">
        <input v-model="useModel" type="checkbox" :disabled="!!busy" />使用 AI 汇总和回复
      </label>
      <button v-if="folder" class="button primary" type="button" :disabled="!!busy" @click="analyze">扫描整个目录</button>
    </div>
    <div v-if="job?.status === 'running'" class="workspace-progress" role="status">
      <progress :value="job.processed" :max="job.total" aria-label="目录扫描进度" />
      <p><LoaderCircle class="spinning" :size="14" />{{ job.processed === job.total ? '正在生成报告'
        : '正在扫描 ' + job.processed + ' / ' + job.total + ' 个文件' }}</p>
    </div>
    <p class="workspace-hint">扫描在本机后台运行。启用 AI 时，模型服务接收统计、代表证据和教练对话。</p>

    </details>

        <form class="workspace-compose" @submit.prevent="ask">
          <div v-if="recallQuestion !== null" class="recall-consult">
            <span v-if="practiceQuestion">实战追问 · 可修改后发送，保留原草稿。同题求助会计入提示。</span>
            <span v-else>追问回想 · 保留原草稿，不附带自检句、反例或源码</span>
            <button type="button" class="text-button" :disabled="!!busy" @click="recallQuestion = null">返回原草稿</button>
          </div>
          <textarea ref="input" v-model="composer" rows="3" maxlength="1000" aria-label="回复教练"
            placeholder="说说哪里卡住了，或写下排期要求，例如「周六 90 分钟，这周只练二分」"
            @keydown.ctrl.enter.prevent="ask" />
          <div v-if="recallQuestion === null" class="workspace-actions options">
            <label v-if="!demo"><input v-model="remember" type="checkbox" :disabled="!!busy" />记住这句话</label>
            <label v-if="focusId && focusCode"><input v-model="associate" type="checkbox" :disabled="!!busy" />问 {{ focusCode }} 思路</label>
            <label v-if="source && aiConfigured"><input v-model="attachSource" type="checkbox" />附上预览片段</label>
            <button v-if="!demo && !report?.folder && report?.messages.length" class="text-button" type="button" :disabled="!!busy" @click="clear">清空对话</button>
          </div>
          <p v-if="associate && recallQuestion === null" class="workspace-hint">本题通过前的解法提示会记为有帮助。投喂奖励照常发放。</p>
          <div class="workspace-actions send-actions">
            <button v-if="recallQuestion === null" type="button" class="button outline" :disabled="!!busy || previewing" @click="emit('preview')">
              <CalendarDays :size="15" />预览计划
            </button>
            <button class="button primary" :disabled="!!busy || previewing || !composer.trim()" type="submit">
              <Send :size="15" />{{ busy === 'chat' ? '正在回复' : '发送' }}
            </button>
          </div>
        </form>
      </div>
  </section>
</template>

<style scoped>
.recall-consult { display:flex; align-items:center; justify-content:space-between; gap:8px; flex-wrap:wrap; color:var(--ink-soft); font-size:12px; }
.workspace { display:grid; min-width:0; gap:12px; padding:20px; align-content:start; margin:0; grid-template-columns:minmax(0,1fr); }
.workspace h2 {font-size:17px;}
.workspace h3 {font-size:15px;}
.workspace h4 {font-size:13px;margin-bottom:8px;}
.workspace-header,.workspace-actions { display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:12px; }
.workspace-header p,.workspace-hint,.workspace-actions p {color:var(--ink-soft);font-size:12px;margin-top:5px;}
.workspace summary {cursor:pointer;font-weight:600;color:var(--ink-soft);font-size:14px;}
.workspace-report,.workspace-tools,.workspace-selection {padding:12px 14px; border-radius:10px; background:var(--surface-subtle); border:1px solid var(--border);min-width:0;color:var(--ink-soft);}
.workspace-report {line-height:1.55;overflow-wrap:anywhere;}
.workspace-report[open] > summary,.workspace-tools[open] > summary {margin-bottom:10px;}
.workspace-report > :not(summary) + * {margin-top:14px;}
.workspace-assessment {display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,240px),1fr));gap:12px;}
.workspace-assessment > div {padding:13px;border-radius:8px;background:var(--bg);min-width:0;}
.workspace-assessment ul {padding-left:18px;margin:0;}
.workspace-path {flex:1 1 220px;width:auto;min-width:0;}
.workspace-actions {margin-top:10px;}
.workspace-actions label {display:flex;align-items:center;gap:8px;margin:0;font-size:13px;color:var(--ink-soft);}
.workspace input[type='checkbox'] {flex:0 0 auto;width:auto;padding:0;}
.workspace-link {text-align:left;color:var(--ink-soft);overflow-wrap:anywhere;padding:4px 0;text-decoration:underline;}
.workspace-source {max-height:420px;overflow:auto;padding:12px;background:var(--bg);min-width:0;}
.workspace-selection p {margin-bottom:6px;overflow-wrap:anywhere;}
.workspace-progress progress {width:100%;accent-color:#0f927d;}
.workspace-progress p {display:flex;align-items:center;gap:8px;color:var(--muted);font-size:12px;}
.workspace-topics {display:flex;flex-wrap:wrap;gap:6px;margin:10px 0;}
.workspace-topics span {padding:3px 9px;border-radius:5px;background:var(--bg);border:1px solid var(--border);color:var(--ink-soft);font-size:12px;}
.workspace-files,.workspace-evidence,.workspace-messages {list-style:none;padding:0;margin:8px 0 0;display:grid;gap:6px;font-size:13.5px;}
.workspace-files {max-height:210px;overflow:auto;overflow-wrap:anywhere;}
.workspace-evidence li {border-bottom:1px solid var(--border);padding:6px 0;}
.workspace-evidence code {color:var(--muted);font-size:12px;}
.chat-head h2,.context-strip,.ask-suggestions {display:flex;flex-wrap:wrap;align-items:center;gap:8px;}
.model-indicator {font-size:12px;font-weight:650;color:var(--ink);background:var(--bg);padding:6px 9px;border-radius:9px;}
.context-strip span,.context-strip button {font-size:12px;color:var(--muted);}
.context-strip span {padding-right:10px;border-right:1px solid var(--border-strong);}
.context-strip button {color:var(--ink-soft);text-decoration:underline;text-underline-offset:3px;}
.chat-welcome {padding:18px;background:linear-gradient(115deg,#0ab18011,#2685d909);border-radius:14px;}
.chat-welcome strong {font-size:17px;}
.chat-welcome p,.plan-reply p,.workspace-messages p {font-size:14px;color:var(--ink-soft);line-height:1.75;padding-top:5px;}
.ask-suggestions {margin-top:14px;}
.ask-suggestions button {padding:7px 10px;border-radius:9px;background:var(--surface);color:var(--ink-soft);border:1px solid var(--border);font-size:12px;text-align:left;}
.ask-suggestions button:hover,.model-indicator:hover {box-shadow:0 0 0 1px #10b981;}
.workspace-chat {display:grid;grid-template-columns:minmax(0,1fr);gap:14px;}
.workspace-messages {overflow-y:auto;min-height:160px;gap:14px;overscroll-behavior:contain;}
.workspace-messages>li {max-width:95%;width:fit-content;border:1px solid var(--border);border-radius:14px 14px 14px 4px;background:var(--bg);padding:13px 16px;font-size:13px;overflow-wrap:anywhere;}
.workspace-messages>li.user {justify-self:end;border-radius:14px 14px 4px 14px;background:#10b98116;}
.workspace-messages p {white-space:pre-wrap;}
.workspace-messages details {margin-top:4px;font-size:12px;color:var(--muted);}
.plan-reply {border-left:3px solid #16a37a;padding:9px 13px;background:#10b98110;border-radius:4px 12px 12px 4px;font-size:13px;}
.workspace-compose {display:grid;gap:8px;padding:12px;border:1px solid var(--border-strong);border-radius:16px;}
.workspace-compose:focus-within { border-color:#139e80; box-shadow:0 0 0 3px #0ca58110; }
.workspace-compose textarea { padding:5px; border:0; color:var(--ink); line-height:1.6; background:transparent; min-height:68px; resize:vertical; box-shadow:none; }
.workspace-compose textarea:focus { outline:none; box-shadow:none; }
.options { justify-content:flex-start; }
.options label { font-size:12px; }
.send-actions { justify-content:flex-end; }
.workspace-actions button { white-space:normal; }
@media (max-width:560px) { .workspace {padding:14px;} .chat-welcome {padding:13px;} .workspace-compose {padding:10px;} .workspace-actions {gap:7px;} }
.inspect-draft {margin-left:10px;color:var(--ink);}
@media(min-width:941px) {
  .inspect-draft {display:none;}
  .workspace-messages {max-height:clamp(165px,calc(100vh - 535px),430px);}
}
@media(max-width:940px) { .workspace-messages {max-height:270px;} }
.workspace div.plan-reply p {max-height:115px;overflow:auto;overflow-wrap:anywhere;}
.workspace-messages details li {padding:4px 8px;overflow-wrap:anywhere;}
.workspace p,.workspace span,.workspace summary { overflow-wrap:anywhere; }
</style>

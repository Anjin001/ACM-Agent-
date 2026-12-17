<script setup lang="ts">
import { ref, computed, watch, nextTick, onUnmounted } from 'vue'
import {
  Zap,
  X,
  ArrowUpRight,
  Sparkles,
  Terminal,
  Flame,
  Bookmark,
  Code2,
  Plus,
  Check,
  LoaderCircle,
} from 'lucide-vue-next'
import { api } from '../api'
import { cfRank } from '../utils/cf'
import type { CapturedProblem } from '../desktop'
import type { Problem, ProblemPage, UpsolvingItem } from '../types'

const props = defineProps<{
  open: boolean
  problems: Problem[]
  upsolving: UpsolvingItem[]
  planProblemIds?: string[]
  desktopMode: boolean
  shortcutLabel: string
}>()

const emit = defineEmits<{
  close: []
  openDrawer: [kind: 'upsolving' | 'runner' | 'coach' | 'templates' | 'settings']
  switchView: [view: 'home' | 'library' | 'ability']
  togglePet: []
  'add-to-plan': [problem: Problem]
  'send-to-runner': [problem: CapturedProblem]
}>()

const inputRef = ref<HTMLInputElement | null>(null)
const query = ref('')
const asking = ref(false)
const hintReply = ref('')
const hintCheck = ref('')

const remoteResults = ref<Problem[]>([])
const searching = ref(false)
const selectedIndex = ref(-1)
let searchTimer: ReturnType<typeof setTimeout> | undefined
let searchSeq = 0

watch(
  () => props.open,
  async (val) => {
    if (val) {
      query.value = ''
      remoteResults.value = []
      selectedIndex.value = -1
      await nextTick()
      inputRef.value?.focus()
    }
  },
)

watch(query, (val) => {
  selectedIndex.value = -1
  clearTimeout(searchTimer)
  const trimmed = val.trim()
  if (trimmed.length < 2) {
    remoteResults.value = []
    searching.value = false
    return
  }
  searching.value = true
  const seq = ++searchSeq
  searchTimer = setTimeout(async () => {
    try {
      const page = await api<ProblemPage>(
        `/problems?q=${encodeURIComponent(trimmed)}&page=1&pageSize=6`,
      )
      if (seq === searchSeq) {
        remoteResults.value = (page.items || []).map((row) => row.problem)
      }
    } catch {
      if (seq === searchSeq) remoteResults.value = []
    } finally {
      if (seq === searchSeq) searching.value = false
    }
  }, 180)
})

onUnmounted(() => {
  clearTimeout(searchTimer)
})

const matchedProblems = computed(() => {
  const q = query.value.trim().toLowerCase()
  if (q.length < 2) return []
  if (remoteResults.value.length) return remoteResults.value
  return props.problems
    .filter((p) => `${p.code} ${p.title} ${(p.tags || []).join(' ')}`.toLowerCase().includes(q))
    .slice(0, 6)
})

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    event.preventDefault()
    emit('close')
    return
  }
  const list = matchedProblems.value
  if (event.key === 'ArrowDown' && list.length) {
    event.preventDefault()
    selectedIndex.value = (selectedIndex.value + 1) % list.length
    return
  }
  if (event.key === 'ArrowUp' && list.length) {
    event.preventDefault()
    selectedIndex.value = selectedIndex.value <= 0 ? list.length - 1 : selectedIndex.value - 1
    return
  }
  if (event.key === 'Enter') {
    event.preventDefault()
    if (selectedIndex.value >= 0 && list[selectedIndex.value]) {
      sendProblemToRunner(list[selectedIndex.value])
    } else {
      void askMaoGuai()
    }
  }
}

function sendProblemToRunner(p: Problem) {
  emit('send-to-runner', {
    id: p.id,
    code: p.code,
    name: p.title,
    url: p.url,
    tests: [],
  })
  emit('close')
}

function addProblem(p: Problem) {
  emit('add-to-plan', p)
}

function inPlan(id: string) {
  return !!props.planProblemIds?.includes(id)
}

async function askMaoGuai() {
  const q =
    query.value.trim() ||
    (props.upsolving[0]?.problem?.code ? `${props.upsolving[0].problem.code} 怎么切入？` : 'TLE 怎么排查？')
  asking.value = true
  hintReply.value = '毛怪戴上眼镜帮你看切入点…'
  hintCheck.value = ''
  try {
    const res = await api<{ reply: string; nextCheck?: string }>('/pet/hint', 'POST', { question: q })
    hintReply.value = res.reply
    hintCheck.value = res.nextCheck || ''
  } catch {
    hintReply.value = '暂时没连上后端服务，请稍后再试。'
  } finally {
    asking.value = false
  }
}
</script>

<template>
  <Teleport to="body">
    <div v-if="open" class="cmd-backdrop" @click.self="emit('close')">
      <section class="cmd-dialog" role="dialog" aria-modal="true" aria-label="快捷指令岛">
        <header class="cmd-input-bar">
          <span class="cmd-bolt"><Zap :size="15" /></span>
          <input
            ref="inputRef"
            v-model="query"
            type="text"
            placeholder="搜全库 11,582 题（如 1324D / 二分）、向毛怪提问，或按 ↑↓ 选择…"
            @keydown="onKeydown"
          />
          <LoaderCircle v-if="searching" :size="15" class="spinning muted" />
          <span class="cmd-kbd mono">{{ desktopMode ? shortcutLabel : 'Ctrl+K' }}</span>
          <button type="button" class="cmd-close" aria-label="关闭" @click="emit('close')">
            <X :size="16" />
          </button>
        </header>

        <div v-if="hintReply" class="cmd-hint-card">
          <div class="cmd-hint-head">
            <span><Sparkles :size="13" /> 毛怪不剧透思路</span>
            <button type="button" @click="hintReply = ''; hintCheck = ''">清除</button>
          </div>
          <p>{{ hintReply }}</p>
          <small v-if="hintCheck">自检：{{ hintCheck }}</small>
        </div>

        <div class="cmd-body">
          <template v-if="matchedProblems.length">
            <div class="cmd-group-label">
              全量题库匹配（↑↓ 切换，Enter 直接打开对拍）
            </div>
            <div class="cmd-matches">
              <div
                v-for="(p, idx) in matchedProblems"
                :key="p.id"
                class="cmd-match-row"
                :class="{ selected: idx === selectedIndex }"
                @mouseenter="selectedIndex = idx"
              >
                <div class="match-info">
                  <strong class="mono">{{ p.code }}</strong>
                  <span class="match-title">{{ p.title }}</span>
                  <span
                    v-if="p.rating"
                    class="match-rating mono"
                    :style="{ color: cfRank(p.rating).color }"
                  >
                    {{ p.rating }}
                  </span>
                </div>
                <div class="match-actions">
                  <button
                    type="button"
                    class="match-btn"
                    :class="{ done: inPlan(p.id) }"
                    :disabled="inPlan(p.id)"
                    @click="addProblem(p)"
                  >
                    <Check v-if="inPlan(p.id)" :size="12" />
                    <Plus v-else :size="12" />
                    {{ inPlan(p.id) ? '已在计划' : '加计划' }}
                  </button>
                  <button type="button" class="match-btn accent" @click="sendProblemToRunner(p)">
                    <Terminal :size="12" />对拍
                  </button>
                  <a
                    :href="p.url"
                    target="_blank"
                    rel="noopener noreferrer"
                    class="match-btn"
                    title="打开原题"
                    @click="emit('close')"
                  >
                    原站<ArrowUpRight :size="12" />
                  </a>
                </div>
              </div>
            </div>
          </template>

          <div class="cmd-group-label">快捷工作台</div>
          <div class="cmd-grid">
            <button type="button" class="cmd-tile" :disabled="asking" @click="askMaoGuai">
              <Sparkles :size="16" class="c-emerald" />
              <div>
                <strong>{{ query.trim() ? `向毛怪提问：「${query.trim()}」` : '向毛怪问不剧透切入点' }}</strong>
                <span>识别题号与报错类型，给思路不剧透源码</span>
              </div>
            </button>
            <button type="button" class="cmd-tile" @click="emit('openDrawer', 'runner'); emit('close')">
              <Terminal :size="16" class="c-cyan" />
              <div>
                <strong>本地 g++ 对拍 &amp; 收题台</strong>
                <span>毫秒级本地跑样例 · Competitive Companion 监听</span>
              </div>
            </button>
            <button type="button" class="cmd-tile" @click="emit('openDrawer', 'upsolving'); emit('close')">
              <Flame :size="16" class="c-amber" />
              <div>
                <strong>CF 补题清单 ({{ upsolving.length }})</strong>
                <span>从右侧景深抽屉直达最近 WA / TLE 题</span>
              </div>
            </button>
            <button type="button" class="cmd-tile" @click="emit('openDrawer', 'coach'); emit('close')">
              <Code2 :size="16" class="c-indigo" />
              <div>
                <strong>复盘档案与代码目录</strong>
                <span>查看逐题复盘、教练记忆与本地代码扫描</span>
              </div>
            </button>
            <button type="button" class="cmd-tile" @click="emit('openDrawer', 'templates'); emit('close')">
              <Bookmark :size="16" class="c-slate" />
              <div>
                <strong>精选方案库与版本历史</strong>
                <span>导入阶梯套题或一键回滚历史计划</span>
              </div>
            </button>
            <button v-if="desktopMode" type="button" class="cmd-tile" @click="emit('togglePet'); emit('close')">
              <Zap :size="16" class="c-emerald" />
              <div>
                <strong>呼出 / 隐藏桌面毛怪</strong>
                <span>窗口外独立悬浮伴侣，贴边可探头</span>
              </div>
            </button>
          </div>
        </div>
      </section>
    </div>
  </Teleport>
</template>

<style scoped>
.cmd-backdrop {
  position: fixed;
  inset: 0;
  z-index: 70;
  background: rgba(15, 23, 42, 0.36);
  backdrop-filter: blur(6px);
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: min(10vh, 88px) 16px 24px;
  animation: fadeIn 0.16s ease;
}
.cmd-dialog {
  width: min(720px, 100%);
  border-radius: 22px;
  background: var(--surface-solid, rgba(255, 255, 255, 0.97));
  backdrop-filter: blur(26px);
  border: 1px solid var(--border-strong);
  box-shadow: 0 28px 64px rgba(15, 23, 42, 0.28);
  overflow: hidden;
  animation: slideDown 0.2s cubic-bezier(0.22, 1, 0.36, 1);
}
.cmd-input-bar {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 15px 18px;
  border-bottom: 1px solid var(--border);
  background: var(--surface-subtle);
}
.cmd-bolt {
  width: 30px;
  height: 30px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  background: linear-gradient(135deg, #22c55e, #059669);
  color: #ffffff;
  flex-shrink: 0;
}
.cmd-input-bar input {
  flex: 1;
  border: 0;
  background: transparent;
  padding: 0;
  font-size: 15px;
  font-weight: 500;
  color: var(--ink);
}
.cmd-input-bar input:focus {
  outline: none;
  box-shadow: none;
}
.cmd-kbd {
  font-size: 11.5px;
  font-weight: 650;
  padding: 3px 8px;
  border-radius: 7px;
  background: var(--accent-soft);
  border: 1px solid var(--border);
  color: var(--muted);
}
.cmd-close {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  display: grid;
  place-items: center;
  color: var(--muted);
}
.cmd-close:hover {
  background: var(--accent-soft);
  color: var(--ink);
}
.cmd-hint-card {
  margin: 12px 16px 0;
  padding: 12px 14px;
  border-radius: 14px;
  background: rgba(22, 163, 74, 0.08);
  border: 1px solid rgba(22, 163, 74, 0.28);
  display: grid;
  gap: 5px;
}
.cmd-hint-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  font-weight: 700;
  color: #16a34a;
}
.cmd-hint-head span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.cmd-hint-head button {
  font-size: 12px;
  color: var(--muted);
}
.cmd-hint-card p {
  font-size: 13.5px;
  line-height: 1.55;
  color: var(--ink);
}
.cmd-hint-card small {
  font-size: 12px;
  color: #0284c7;
  padding-top: 4px;
  border-top: 1px dashed rgba(22, 163, 74, 0.3);
}
.cmd-body {
  padding: 12px 16px 16px;
  display: grid;
  gap: 10px;
  max-height: 64vh;
  overflow-y: auto;
}
.cmd-group-label {
  font-size: 11.5px;
  font-weight: 700;
  color: var(--muted);
  letter-spacing: 0.03em;
}
.cmd-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.cmd-tile {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  text-align: left;
  padding: 11px 12px;
  border-radius: 14px;
  background: var(--surface-subtle);
  border: 1px solid var(--border);
  transition: transform 0.18s cubic-bezier(0.34, 1.56, 0.64, 1), border-color 0.15s ease, background-color 0.15s ease;
}
.cmd-tile:hover {
  background: var(--surface);
  border-color: var(--border-strong);
  transform: translateY(-2px);
}
.cmd-tile strong {
  display: block;
  font-size: 13.5px;
  color: var(--ink);
}
.cmd-tile span {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  color: var(--muted);
  line-height: 1.4;
}
.c-emerald { color: #16a34a; flex-shrink: 0; margin-top: 2px; }
.c-cyan { color: #0284c7; flex-shrink: 0; margin-top: 2px; }
.c-amber { color: #ea580c; flex-shrink: 0; margin-top: 2px; }
.c-indigo { color: #6366f1; flex-shrink: 0; margin-top: 2px; }
.c-slate { color: var(--muted); flex-shrink: 0; margin-top: 2px; }

.cmd-matches {
  display: grid;
  gap: 6px;
}
.cmd-match-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  padding: 8px 11px;
  border-radius: 11px;
  background: var(--surface-subtle);
  border: 1px solid var(--border);
  font-size: 13px;
  color: var(--ink);
}
.cmd-match-row.selected {
  border-color: var(--ink);
  background: var(--surface);
  box-shadow: var(--shadow-sm);
}
.match-info {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 1;
}
.match-title {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.match-rating {
  font-size: 11.5px;
  font-weight: 700;
  flex-shrink: 0;
}
.match-actions {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-shrink: 0;
}
.match-btn {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 4px 8px;
  border-radius: 8px;
  font-size: 11.5px;
  font-weight: 650;
  background: var(--surface);
  border: 1px solid var(--border);
  color: var(--ink-soft);
}
.match-btn:hover:not(:disabled) {
  border-color: var(--border-strong);
  color: var(--ink);
}
.match-btn.accent {
  color: #0284c7;
  border-color: rgba(2, 132, 199, 0.3);
}
.match-btn.done {
  color: #16a34a;
  opacity: 0.85;
}
@media (max-width: 640px) {
  .cmd-grid { grid-template-columns: 1fr; }
  .cmd-match-row { flex-direction: column; align-items: stretch; }
}
@keyframes fadeIn { from { opacity: 0; } to { opacity: 1; } }
@keyframes slideDown { from { opacity: 0; transform: translateY(-10px) scale(0.98); } to { opacity: 1; transform: translateY(0) scale(1); } }
</style>

<script setup lang="ts">
import { ref, computed, watch, nextTick } from 'vue'
import { Zap, X, ArrowUpRight, Sparkles, Terminal, Flame, Bookmark, Code2 } from 'lucide-vue-next'
import { api } from '../api'
import type { Problem, UpsolvingItem } from '../types'

const props = defineProps<{
  open: boolean
  problems: Problem[]
  upsolving: UpsolvingItem[]
  desktopMode: boolean
  shortcutLabel: string
}>()

const emit = defineEmits<{
  close: []
  openDrawer: [kind: 'upsolving' | 'runner' | 'coach' | 'templates' | 'settings']
  switchView: [view: 'home' | 'library' | 'ability']
  togglePet: []
}>()

const inputRef = ref<HTMLInputElement | null>(null)
const query = ref('')
const asking = ref(false)
const hintReply = ref('')
const hintCheck = ref('')

watch(
  () => props.open,
  async (val) => {
    if (val) {
      query.value = ''
      await nextTick()
      inputRef.value?.focus()
    }
  },
)

const matchedProblems = computed(() => {
  const q = query.value.trim().toLowerCase()
  if (q.length < 2) return []
  return props.problems
    .filter((p) => `${p.code} ${p.title} ${(p.tags || []).join(' ')}`.toLowerCase().includes(q))
    .slice(0, 5)
})

async function askMaoGuai() {
  const q = query.value.trim() || (props.upsolving[0]?.problem?.code ? `${props.upsolving[0].problem.code} 怎么切入？` : 'TLE 怎么排查？')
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
            placeholder="搜题号、直接向毛怪提问（如 1324D / TLE），或执行工作台指令…"
            @keydown.enter.prevent="askMaoGuai"
            @keydown.esc.prevent="emit('close')"
          />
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
                <strong>本地 g++ 对拍 & 收题台</strong>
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

          <template v-if="matchedProblems.length">
            <div class="cmd-group-label">题库快速直达</div>
            <div class="cmd-matches">
              <a
                v-for="p in matchedProblems"
                :key="p.id"
                :href="p.url"
                target="_blank"
                rel="noopener noreferrer"
                class="cmd-match-row"
                @click="emit('close')"
              >
                <div>
                  <strong class="mono">{{ p.code }}</strong>
                  <span>{{ p.title }}</span>
                </div>
                <span class="mono match-meta">{{ p.rating ? `CF ${p.rating}` : '' }} <ArrowUpRight :size="13" /></span>
              </a>
            </div>
          </template>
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
  background: rgba(15, 23, 42, 0.32);
  backdrop-filter: blur(6px);
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: min(11vh, 96px) 16px 24px;
  animation: fadeIn 0.16s ease;
}
.cmd-dialog {
  width: min(680px, 100%);
  border-radius: 22px;
  background: rgba(255, 255, 255, 0.96);
  backdrop-filter: blur(26px);
  border: 1px solid rgba(15, 23, 42, 0.12);
  box-shadow: 0 28px 64px rgba(15, 23, 42, 0.24);
  overflow: hidden;
  animation: slideDown 0.2s cubic-bezier(0.22, 1, 0.36, 1);
}
.cmd-input-bar {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 15px 18px;
  border-bottom: 1px solid #e2e8f0;
  background: rgba(248, 250, 252, 0.9);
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
  font-size: 15.5px;
  font-weight: 500;
  color: #0f172a;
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
  background: #f1f5f9;
  border: 1px solid #e2e8f0;
  color: #475569;
}
.cmd-close {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  display: grid;
  place-items: center;
  color: #64748b;
}
.cmd-close:hover {
  background: #e2e8f0;
  color: #0f172a;
}

.cmd-hint-card {
  margin: 12px 16px 0;
  padding: 12px 14px;
  border-radius: 14px;
  background: linear-gradient(135deg, #f0fdf4, #ecfeff);
  border: 1px solid #bbf7d0;
  display: grid;
  gap: 5px;
}
.cmd-hint-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  font-weight: 700;
  color: #166534;
}
.cmd-hint-head span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.cmd-hint-head button {
  font-size: 12px;
  color: #64748b;
}
.cmd-hint-card p {
  font-size: 13.5px;
  line-height: 1.55;
  color: #0f172a;
}
.cmd-hint-card small {
  font-size: 12px;
  color: #0e7490;
  padding-top: 4px;
  border-top: 1px dashed #a7f3d0;
}

.cmd-body {
  padding: 12px 16px 16px;
  display: grid;
  gap: 10px;
  max-height: 60vh;
  overflow-y: auto;
}
.cmd-group-label {
  font-size: 11.5px;
  font-weight: 700;
  color: #64748b;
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
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  transition: transform 0.18s cubic-bezier(0.34, 1.56, 0.64, 1), border-color 0.15s ease, background-color 0.15s ease;
}
.cmd-tile:hover {
  background: #ffffff;
  border-color: #94a3b8;
  transform: translateY(-2px);
}
.cmd-tile strong {
  display: block;
  font-size: 13.5px;
  color: #0f172a;
}
.cmd-tile span {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  color: #64748b;
  line-height: 1.4;
}
.c-emerald { color: #16a34a; flex-shrink: 0; margin-top: 2px; }
.c-cyan { color: #0284c7; flex-shrink: 0; margin-top: 2px; }
.c-amber { color: #ea580c; flex-shrink: 0; margin-top: 2px; }
.c-indigo { color: #4f46e5; flex-shrink: 0; margin-top: 2px; }
.c-slate { color: #334155; flex-shrink: 0; margin-top: 2px; }

.cmd-matches {
  display: grid;
  gap: 5px;
}
.cmd-match-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 12px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  font-size: 13px;
  color: #0f172a;
}
.cmd-match-row:hover {
  border-color: #0f172a;
  background: #ffffff;
}
.cmd-match-row strong {
  margin-right: 8px;
}
.match-meta {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: #64748b;
}

@media (max-width: 600px) {
  .cmd-grid { grid-template-columns: 1fr; }
}
@keyframes fadeIn { from { opacity: 0; } to { opacity: 1; } }
@keyframes slideDown { from { opacity: 0; transform: translateY(-10px) scale(0.98); } to { opacity: 1; transform: translateY(0) scale(1); } }
</style>

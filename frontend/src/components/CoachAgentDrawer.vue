<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Bot, Cpu, Lightbulb, LoaderCircle, Send, Sparkles, Terminal, X } from 'lucide-vue-next'
import { api } from '../api'
import { useCoachStore } from '../stores/coach'
import type { AgentReply, AgentToolCall, Problem } from '../types'

interface ChatItem {
  id: string
  role: 'user' | 'assistant'
  content: string
  engine?: string
  toolCalls?: AgentToolCall[]
  suggestedProblems?: Problem[]
  suggestedActions?: string[]
}

const store = useCoachStore()
const router = useRouter()
const messages = ref<ChatItem[]>([])
const input = ref('')
const sending = ref(false)
const scrollBox = ref<HTMLElement | null>(null)

const quickPrompts = [
  '帮我看看今天有哪些错题需要复习，主要错因是什么？',
  '按我现在的水平，推荐几道最适合突破薄弱专题的题',
  '检查我本周的训练计划、时间预算和最近判题记录',
  '评估一下我目前的整体训练效用和下一步方向',
]

watch(
  () => store.agentOpen,
  (open) => {
    if (open && store.agentSeedPrompt) {
      input.value = store.agentSeedPrompt
      store.agentSeedPrompt = ''
    }
  },
)

watch(
  () => store.state?.username,
  () => {
    messages.value = []
  },
)

async function send(text?: string) {
  const question = (text ?? input.value).trim()
  if (!question || sending.value) return
  input.value = ''
  const history = messages.value.slice(-6).map((item) => ({ role: item.role, content: item.content }))
  messages.value.push({ id: `u-${Date.now()}`, role: 'user', content: question })
  sending.value = true
  await nextTick()
  scrollBox.value?.scrollTo({ top: scrollBox.value.scrollHeight, behavior: 'smooth' })
  try {
    const reply = await api<AgentReply>('/coach/agent', 'POST', { message: question, history })
    messages.value.push({
      id: `a-${Date.now()}`,
      role: 'assistant',
      content: reply.answer,
      engine: reply.engine,
      toolCalls: reply.toolCalls,
      suggestedProblems: reply.suggestedProblems,
      suggestedActions: reply.suggestedActions,
    })
  } catch (err) {
    messages.value.push({
      id: `e-${Date.now()}`,
      role: 'assistant',
      content: err instanceof Error ? err.message : '教练代理请求失败，请稍后重试。',
    })
  } finally {
    sending.value = false
    await nextTick()
    scrollBox.value?.scrollTo({ top: scrollBox.value.scrollHeight, behavior: 'smooth' })
  }
}

function goJudge(problem: Problem) {
  store.agentOpen = false
  void router.push({ path: '/judge', query: { problemId: problem.id } })
}

function openHint(problem: Problem) {
  store.agentOpen = false
  store.openHints(problem.id, problem.title)
}
</script>

<template>
  <div v-if="store.agentOpen" class="drawer-backdrop" @click.self="store.agentOpen = false">
    <aside class="agent-drawer" role="dialog" aria-modal="true" aria-label="AI 工具调用教练">
      <header class="drawer-head">
        <div class="head-left">
          <span class="agent-badge"><Bot :size="18" /></span>
          <div>
            <h2>AI 训练教练（工具调用）</h2>
            <p>自动调用能力画像、错题本、周计划、题库与判题记录实时分析</p>
          </div>
        </div>
        <button class="icon-button" aria-label="关闭教练对话" @click="store.agentOpen = false">
          <X :size="20" />
        </button>
      </header>

      <div ref="scrollBox" class="agent-messages">
        <div v-if="!messages.length" class="agent-welcome">
          <div class="welcome-note">
            <Sparkles :size="16" />
            <span>你可以直接提问，教练会按需调用后端实时工具并返回可验证的数据依据。</span>
          </div>
          <div class="quick-grid">
            <button v-for="prompt in quickPrompts" :key="prompt" class="quick-pill" @click="send(prompt)">
              {{ prompt }}
            </button>
          </div>
        </div>

        <article v-for="msg in messages" :key="msg.id" class="chat-item" :class="msg.role">
          <div v-if="msg.toolCalls?.length" class="tool-trace">
            <div v-for="(call, idx) in msg.toolCalls" :key="idx" class="tool-chip">
              <Cpu :size="13" />
              <span class="mono">{{ call.tool }}</span>
              <small>{{ call.summary }}</small>
            </div>
          </div>
          <div class="chat-bubble">
            <p class="chat-text">{{ msg.content }}</p>
            <div v-if="msg.suggestedProblems?.length" class="suggested-problems">
              <div v-for="p in msg.suggestedProblems" :key="p.id" class="mini-problem">
                <div>
                  <strong class="mono">{{ p.code }}</strong>
                  <span>{{ p.title }}</span>
                  <small v-if="p.rating" class="mono">CF {{ p.rating }}</small>
                </div>
                <div class="mini-actions">
                  <button class="mini-btn" @click="openHint(p)"><Lightbulb :size="12" />提示</button>
                  <button class="mini-btn" @click="goJudge(p)"><Terminal :size="12" />判题</button>
                </div>
              </div>
            </div>
            <ul v-if="msg.suggestedActions?.length" class="action-hints">
              <li v-for="act in msg.suggestedActions" :key="act">{{ act }}</li>
            </ul>
            <span v-if="msg.engine" class="engine-foot">
              {{ msg.engine === 'model' ? 'LLM + 工具调用' : '规则代理 + 实时工具' }}
            </span>
          </div>
        </article>

        <div v-if="sending" class="chat-item assistant">
          <div class="chat-bubble thinking">
            <LoaderCircle :size="15" class="spinning" /> 正在调用训练工具并整理依据…
          </div>
        </div>
      </div>

      <form class="agent-composer" @submit.prevent="send()">
        <input
          v-model="input"
          placeholder="问教练：比如“为什么我最近二分总卡边界？”或“给我挑 3 道 1400 分图论题”"
          maxlength="800"
          :disabled="sending"
        />
        <button class="button primary" type="submit" :disabled="sending || !input.trim()">
          <Send :size="15" />发送
        </button>
      </form>
    </aside>
  </div>
</template>

<style scoped>
.drawer-backdrop {
  position: fixed;
  inset: 0;
  background: rgba(16, 23, 38, 0.42);
  z-index: 65;
  display: flex;
  justify-content: flex-end;
}
.agent-drawer {
  width: min(580px, 100vw);
  height: 100vh;
  background: var(--surface, #fff);
  border-left: 1px solid var(--line, #dce4f0);
  display: flex;
  flex-direction: column;
}
.drawer-head {
  padding: 18px 20px;
  border-bottom: 1px solid var(--line, #dce4f0);
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.head-left {
  display: flex;
  align-items: center;
  gap: 12px;
}
.agent-badge {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: var(--cobalt-soft, #ebf0ff);
  color: var(--cobalt, #2350d2);
  display: grid;
  place-items: center;
}
.head-left p {
  font-size: 12px;
  color: var(--ink-muted, #5c6b82);
  margin-top: 3px;
}
.agent-messages {
  flex: 1;
  overflow-y: auto;
  padding: 18px 20px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  background: var(--canvas, #f3f6fa);
}
.welcome-note {
  display: flex;
  gap: 8px;
  align-items: center;
  padding: 12px 14px;
  border-radius: 10px;
  background: #fff;
  border: 1px solid var(--line, #dce4f0);
  font-size: 13px;
  margin-bottom: 12px;
}
.quick-grid {
  display: grid;
  gap: 8px;
}
.quick-pill {
  text-align: left;
  padding: 11px 14px;
  border-radius: 9px;
  border: 1px solid var(--line, #dce4f0);
  background: #fff;
  color: var(--ink, #162033);
  font-size: 13px;
}
.quick-pill:hover {
  border-color: var(--cobalt, #2350d2);
  background: var(--cobalt-soft, #ebf0ff);
}
.chat-item {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.chat-item.user {
  align-items: flex-end;
}
.chat-item.assistant {
  align-items: flex-start;
}
.tool-trace {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.tool-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 9px;
  border-radius: 6px;
  background: #e7eefb;
  color: #1f3b8c;
  font-size: 11.5px;
}
.tool-chip small {
  color: #4b5d7a;
}
.chat-bubble {
  max-width: 92%;
  padding: 12px 15px;
  border-radius: 12px;
  background: #fff;
  border: 1px solid var(--line, #dce4f0);
}
.chat-item.user .chat-bubble {
  background: var(--cobalt, #2350d2);
  color: #fff;
  border-color: var(--cobalt, #2350d2);
}
.chat-text {
  white-space: pre-wrap;
  line-height: 1.7;
}
.thinking {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--ink-muted, #5c6b82);
}
.suggested-problems {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.mini-problem {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--surface-subtle, #f8fafd);
  border: 1px solid var(--line, #dce4f0);
  font-size: 12.5px;
}
.mini-problem > div:first-child {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.mini-actions {
  display: flex;
  gap: 6px;
  flex-shrink: 0;
}
.mini-btn {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 4px 8px;
  border-radius: 6px;
  border: 1px solid var(--line-strong, #c6d2e4);
  background: #fff;
  font-size: 11.5px;
  color: var(--ink, #162033);
}
.mini-btn:hover {
  border-color: var(--cobalt, #2350d2);
  color: var(--cobalt, #2350d2);
}
.action-hints {
  margin: 10px 0 0;
  padding-left: 18px;
  font-size: 12.5px;
  color: var(--ink-muted, #5c6b82);
}
.engine-foot {
  display: block;
  margin-top: 8px;
  font-size: 11px;
  color: var(--ink-muted, #5c6b82);
}
.agent-composer {
  padding: 14px 18px;
  border-top: 1px solid var(--line, #dce4f0);
  display: flex;
  gap: 10px;
  background: #fff;
}
.agent-composer input {
  flex: 1;
}
</style>

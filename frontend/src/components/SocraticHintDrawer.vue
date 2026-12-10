<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { Lightbulb, Lock, LoaderCircle, ShieldAlert, Sparkles, X } from 'lucide-vue-next'
import { api, streamSse } from '../api'
import { useCoachStore } from '../stores/coach'
import type { HintState } from '../types'

const store = useCoachStore()
const hintState = ref<HintState | null>(null)
const loading = ref(false)
const unlocking = ref(false)
const streamBuffer = ref('')
const error = ref('')
let stopStream: (() => void) | null = null

const levelNames = ['题意与边界', '思路切入点', '关键性质与状态', '伪代码骨架']

watch(
  () => store.socraticTarget,
  async (target) => {
    stopStream?.()
    stopStream = null
    streamBuffer.value = ''
    error.value = ''
    if (!target) {
      hintState.value = null
      return
    }
    loading.value = true
    try {
      hintState.value = await api<HintState>(`/hints/${encodeURIComponent(target.problemId)}`)
    } catch (err) {
      error.value = err instanceof Error ? err.message : '暂时无法加载该题的提示状态'
      hintState.value = null
    } finally {
      loading.value = false
    }
  },
  { immediate: true },
)

onUnmounted(() => {
  stopStream?.()
})

function unlockNext() {
  const target = store.socraticTarget
  if (!target || unlocking.value) return
  unlocking.value = true
  error.value = ''
  streamBuffer.value = ''
  stopStream?.()
  const nextLevel = Math.min(4, (hintState.value?.maxLevelUnlocked ?? 0) + 1)
  stopStream = streamSse<HintState>(
    `/hints/stream?problemId=${encodeURIComponent(target.problemId)}`,
    {
      onChunk(delta) {
        streamBuffer.value += delta
      },
      onDone(payload) {
        hintState.value = payload
        streamBuffer.value = ''
        unlocking.value = false
        stopStream = null
      },
      async onError() {
        // Fallback to standard POST request if EventSource fails
        try {
          hintState.value = await api<HintState>('/hints/request', 'POST', {
            problemId: target.problemId,
            taskId: target.taskId,
            level: nextLevel,
          })
          streamBuffer.value = ''
        } catch (err) {
          error.value = err instanceof Error ? err.message : '提示解锁失败，请稍后重试'
        } finally {
          unlocking.value = false
          stopStream = null
        }
      },
    },
  )
}

function close() {
  stopStream?.()
  stopStream = null
  store.socraticTarget = null
}
</script>

<template>
  <div v-if="store.socraticTarget" class="drawer-backdrop" @click.self="close">
    <aside class="drawer-sheet" role="dialog" aria-modal="true" aria-label="苏格拉底分级提示">
      <header class="drawer-head">
        <div>
          <div class="drawer-title-row">
            <Lightbulb :size="18" class="accent-icon" />
            <h2>苏格拉底分级提示</h2>
          </div>
          <p class="drawer-sub">
            <span class="mono">{{ store.socraticTarget.problemId }}</span> · {{ store.socraticTarget.title }}
          </p>
        </div>
        <button class="icon-button" aria-label="关闭提示抽屉" @click="close">
          <X :size="20" />
        </button>
      </header>

      <div class="drawer-body">
        <div class="hint-policy">
          <ShieldAlert :size="16" />
          <span>
            按 1→4 级逐步启发，绝不直接给出可复制的 AC 源码。解锁第 3 级及以上提示后，提交复盘时将自动按「参考题解」记录画像。
          </span>
        </div>

        <p v-if="error" class="notice error">{{ error }}</p>
        <div v-if="loading" class="empty-state">正在读取提示进度…</div>

        <template v-else-if="hintState">
          <div class="level-stepper">
            <div
              v-for="idx in 4"
              :key="idx"
              class="step-chip"
              :class="{
                unlocked: idx <= hintState.maxLevelUnlocked,
                next: idx === hintState.maxLevelUnlocked + 1,
              }"
            >
              <span>L{{ idx }}</span>
              <small>{{ levelNames[idx - 1] }}</small>
            </div>
          </div>

          <div class="hint-cards">
            <article
              v-for="item in hintState.levels"
              :key="item.level"
              class="hint-card"
              :class="{ locked: !item.content }"
            >
              <div class="hint-card-head">
                <strong>第 {{ item.level }} 级 · {{ item.title }}</strong>
                <span v-if="item.content" class="quiet-badge">已解锁</span>
                <span v-else class="locked-tag"><Lock :size="12" />未解锁</span>
              </div>
              <p v-if="item.content" class="hint-content">{{ item.content }}</p>
              <p
                v-else-if="unlocking && item.level === hintState.maxLevelUnlocked + 1 && streamBuffer"
                class="hint-content streaming"
              >
                {{ streamBuffer }}
              </p>
              <p v-else class="hint-placeholder">先结合上一级线索自己推导 5 分钟，卡住再点下方解锁。</p>
            </article>
          </div>
        </template>
      </div>

      <footer class="drawer-foot">
        <div class="foot-meta">
          <span v-if="hintState">
            已解锁 {{ hintState.maxLevelUnlocked }} / 4 级 ·
            {{ hintState.engine === 'model' ? '模型启发' : '规则启发' }}
          </span>
        </div>
        <button
          class="button primary"
          :disabled="unlocking || !hintState || hintState.maxLevelUnlocked >= 4"
          @click="unlockNext"
        >
          <LoaderCircle v-if="unlocking" :size="15" class="spinning" />
          <Sparkles v-else :size="15" />
          {{
            !hintState
              ? '等待加载'
              : hintState.maxLevelUnlocked >= 4
                ? '已解锁全部 4 级提示'
                : unlocking
                  ? '正在生成启发…'
                  : `解锁第 ${hintState.maxLevelUnlocked + 1} 级提示`
          }}
        </button>
      </footer>
    </aside>
  </div>
</template>

<style scoped>
.drawer-backdrop {
  position: fixed;
  inset: 0;
  background: rgba(16, 23, 38, 0.42);
  z-index: 60;
  display: flex;
  justify-content: flex-end;
}
.drawer-sheet {
  width: min(520px, 100vw);
  height: 100vh;
  background: var(--surface, #fff);
  border-left: 1px solid var(--line, #dce4f0);
  display: flex;
  flex-direction: column;
}
.drawer-head {
  padding: 20px 22px 16px;
  border-bottom: 1px solid var(--line, #dce4f0);
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
}
.drawer-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.accent-icon {
  color: var(--cobalt, #2350d2);
}
.drawer-sub {
  margin-top: 6px;
  color: var(--ink-muted, #5c6b82);
  font-size: 13px;
}
.drawer-body {
  flex: 1;
  overflow-y: auto;
  padding: 18px 22px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.hint-policy {
  display: flex;
  gap: 10px;
  padding: 11px 13px;
  border-radius: 10px;
  background: var(--cobalt-soft, #ebf0ff);
  color: var(--ink, #162033);
  font-size: 12.5px;
  line-height: 1.6;
}
.level-stepper {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 8px;
}
.step-chip {
  padding: 8px;
  border-radius: 8px;
  border: 1px solid var(--line, #dce4f0);
  background: var(--surface-subtle, #f8fafd);
  text-align: center;
}
.step-chip span {
  display: block;
  font-family: var(--font-mono);
  font-weight: 700;
  font-size: 12px;
  color: var(--ink-muted, #5c6b82);
}
.step-chip small {
  font-size: 11px;
  color: var(--ink-muted, #5c6b82);
}
.step-chip.unlocked {
  border-color: var(--cobalt, #2350d2);
  background: var(--cobalt-soft, #ebf0ff);
}
.step-chip.unlocked span,
.step-chip.unlocked small {
  color: var(--cobalt, #2350d2);
}
.step-chip.next {
  border-style: dashed;
  border-color: var(--cobalt, #2350d2);
}
.hint-cards {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.hint-card {
  border: 1px solid var(--line, #dce4f0);
  border-radius: 10px;
  padding: 14px 16px;
  background: #fff;
}
.hint-card.locked {
  background: var(--surface-subtle, #f8fafd);
}
.hint-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}
.locked-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: var(--ink-muted, #5c6b82);
}
.hint-content {
  white-space: pre-wrap;
  line-height: 1.75;
  color: var(--ink, #162033);
}
.hint-content.streaming {
  border-left: 3px solid var(--cobalt, #2350d2);
  padding-left: 10px;
}
.hint-placeholder {
  color: var(--ink-muted, #5c6b82);
  font-size: 13px;
}
.drawer-foot {
  padding: 14px 22px;
  border-top: 1px solid var(--line, #dce4f0);
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.foot-meta {
  font-size: 12.5px;
  color: var(--ink-muted, #5c6b82);
}
</style>

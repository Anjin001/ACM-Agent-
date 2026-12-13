<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { Send, Cookie, MessageCircle, X, Monitor } from 'lucide-vue-next'
import MaoGuaiMascot, { type PetMood } from './MaoGuaiMascot.vue'
import { api } from '../api'
import type { Problem, Task, UpsolvingItem } from '../types'

const props = defineProps<{
  streak: number
  todayAc: number
  upsolving: UpsolvingItem[]
  nextTask: Task | null
  nextProblem: Problem | null
  celebrateKey: number
  desktopMode: boolean
}>()

const emit = defineEmits<{
  'toggle-pet': []
}>()

const manualMood = ref<PetMood | null>(null)
const pokeKey = ref(0)
const question = ref('')
const asking = ref(false)
const askOpen = ref(false)
const customBubble = ref('')
const customNextCheck = ref('')
const treatsFed = ref(0)
let rapidPokes: number[] = []

const pokeLines = [
  '别光戳我呀，AC 气球快充饱电了，再过一题就起飞！',
  '毛怪提醒：数组开够了吗？long long 开了吗？多测清空了吗？',
  '摸头 +10% 灵感！祝你下一发直接 AC！',
]
const shyLines = [
  '诶呀别一直戳肚子啦，毛怪怕痒～',
  '再戳我就要把你的二分边界藏起来啦！',
]
const puffedLines = [
  '哼！再戳毛要炸成蒲公英啦！快投喂小鱼干哄我～',
  '炸毛警告！手速这么快不如去敲一发快速幂呀！',
]

let pokeIdx = 0
let moodResetTimer: ReturnType<typeof setTimeout>

const autoMood = computed<PetMood>(() => {
  if (props.todayAc > 0) return 'idle'
  const hour = new Date().getHours()
  if (hour >= 23 || hour < 5) return 'sleepy'
  if (props.upsolving.length >= 3) return 'thinking'
  return 'idle'
})

const quickPrompts = computed(() => {
  const firstUpsolve = props.upsolving[0]?.problem?.code
  return [
    firstUpsolve ? `${firstUpsolve} 怎么切入？` : 'DP 状态怎么定？',
    'TLE 怎么排查？',
    'WA 高频边界坑',
  ]
})

const currentMood = computed<PetMood>(() => manualMood.value || autoMood.value)

const bubbleText = computed(() => {
  if (customBubble.value) return customBubble.value
  if (currentMood.value === 'happy') {
    return props.todayAc > 0
      ? `今天拿下 ${props.todayAc} 次通过！AC 气球亮晶晶，连击 ${props.streak} 天保持住～`
      : '漂亮！又稳稳推进一题，毛怪给你点亮 AC 气球！'
  }
  if (currentMood.value === 'sleepy') {
    return '夜深啦毛怪有点打瞌睡…写完这发提交就早点休息吧。'
  }
  if (props.upsolving.length > 0) {
    const top = props.upsolving[0]
    const code = top.problem?.code || top.problemId
    return `${code} 已经交了 ${top.attempts} 发还没过，点击右侧「补题」抽屉或问我切入点？`
  }
  if (props.nextProblem) {
    return `下一题是 ${props.nextProblem.code}（${props.nextProblem.title}），我举着 AC 气球等你过题！`
  }
  return '随时准备好陪你刷题啦，点我连戳有彩蛋，也能直接问思路～'
})

watch(
  () => props.celebrateKey,
  (val, oldVal) => {
    if (val !== oldVal) {
      flashMood('happy', '漂亮！又完成一题，毛怪为你点亮绿气球！', 5000)
      pokeKey.value++
    }
  },
)

function flashMood(mood: PetMood, line: string, duration = 4200) {
  manualMood.value = mood
  customBubble.value = line
  customNextCheck.value = ''
  clearTimeout(moodResetTimer)
  moodResetTimer = setTimeout(() => {
    manualMood.value = null
  }, duration)
}

function handlePoke() {
  const now = Date.now()
  rapidPokes = rapidPokes.filter((t) => now - t < 4200)
  rapidPokes.push(now)

  if (rapidPokes.length >= 4) {
    flashMood('puffed', puffedLines[pokeIdx % puffedLines.length], 4600)
  } else if (rapidPokes.length >= 2) {
    flashMood('shy', shyLines[pokeIdx % shyLines.length], 3200)
  } else {
    flashMood('happy', pokeLines[pokeIdx % pokeLines.length], 2400)
  }
  pokeIdx++
}

function feedTreat() {
  treatsFed.value++
  rapidPokes = []
  pokeKey.value++
  flashMood('happy', `咔哧咔哧！收到第 ${treatsFed.value} 块小鱼干，毛怪顺毛满血陪你 AC！`, 3600)
}

function sendQuickPrompt(text: string) {
  question.value = text
  void askHint()
}

async function askHint() {
  const q = question.value.trim()
  if (!q || asking.value) return
  asking.value = true
  manualMood.value = 'thinking'
  customBubble.value = '毛怪戴上眼镜帮你看切入点…'
  customNextCheck.value = ''
  try {
    const res = await api<{ reply: string; nextCheck?: string }>('/pet/hint', 'POST', {
      question: q,
      problemId: props.nextTask?.problemId || '',
    })
    customBubble.value = res.reply
    customNextCheck.value = res.nextCheck || ''
    question.value = ''
  } catch {
    customBubble.value = '刚才没连上后端，再试一次或者告诉我题号（如 455A）吧！'
  } finally {
    asking.value = false
  }
}
</script>

<template>
  <aside class="floating-pet-stage" aria-label="毛怪刷题伴侣">
    <div class="floating-pet-row">
      <!-- Crisp Floating Speech Bubble (Zero heavy outer box!) -->
      <div class="floating-bubble">
        <p>{{ bubbleText }}</p>
        <small v-if="customNextCheck">自检：{{ customNextCheck }}</small>
        <div class="floating-bubble-pills">
          <button type="button" class="pet-pill primary" @click="askOpen = !askOpen">
            <MessageCircle :size="12" />{{ askOpen ? '收起提问' : '问毛怪思路' }}
          </button>
          <button type="button" class="pet-pill" @click="feedTreat">
            <Cookie :size="12" />投喂{{ treatsFed ? ` ${treatsFed}` : '' }}
          </button>
          <button
            v-if="desktopMode"
            type="button"
            class="pet-pill desktop"
            @click="emit('toggle-pet')"
          >
            <Monitor :size="12" />桌宠
          </button>
        </div>
      </div>

      <!-- Frame-Breaking Animated MaoGuai Sprite -->
      <div class="floating-sprite">
        <MaoGuaiMascot
          :mood="currentMood"
          :size="138"
          :poke-key="pokeKey"
          @poke="handlePoke"
        />
      </div>
    </div>

    <!-- Expandable Frosted Ask Popover (Clean when collapsed, instant when opened) -->
    <div v-if="askOpen" class="ask-popover">
      <div class="ask-popover-head">
        <span>问毛怪不剧透思路</span>
        <button type="button" aria-label="收起提问" @click="askOpen = false"><X :size="14" /></button>
      </div>
      <form class="ask-form" @submit.prevent="askHint">
        <input
          v-model="question"
          type="text"
          maxlength="240"
          placeholder="输入题号（如 455A / 1324D）或卡点…"
          aria-label="向毛怪询问不剧透思路"
        />
        <button type="submit" :disabled="!question.trim() || asking" aria-label="发送">
          <Send :size="14" />
        </button>
      </form>
      <div class="ask-chips">
        <button
          v-for="prompt in quickPrompts"
          :key="prompt"
          type="button"
          :disabled="asking"
          @click="sendQuickPrompt(prompt)"
        >
          {{ prompt }}
        </button>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.floating-pet-stage {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  justify-content: flex-end;
  gap: 8px;
  flex-shrink: 0;
}
.floating-pet-row {
  display: flex;
  align-items: flex-end;
  gap: 10px;
}
.floating-sprite {
  flex-shrink: 0;
  filter: drop-shadow(0 12px 20px rgba(15, 23, 42, 0.14));
  animation: spriteHover 3.8s ease-in-out infinite;
}
@keyframes spriteHover {
  0%, 100% { transform: translateY(0px); }
  50% { transform: translateY(-6px); }
}

.floating-bubble {
  max-width: 248px;
  padding: 12px 14px;
  border-radius: 18px 18px 4px 18px;
  background: rgba(255, 255, 255, 0.94);
  backdrop-filter: blur(14px);
  border: 1px solid rgba(34, 197, 94, 0.34);
  box-shadow: 0 12px 28px rgba(15, 23, 42, 0.08);
  display: grid;
  gap: 8px;
  margin-bottom: 12px;
}
.floating-bubble p {
  font-size: 13.5px;
  line-height: 1.55;
  color: #1e293b;
  font-weight: 500;
}
.floating-bubble small {
  display: block;
  padding-top: 6px;
  border-top: 1px dashed #bbf7d0;
  font-size: 12px;
  color: #15803d;
  font-weight: 600;
}
.floating-bubble-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}
.pet-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 9px;
  border-radius: 99px;
  font-size: 12px;
  font-weight: 650;
  background: #f1f5f9;
  color: #334155;
  transition: transform 0.2s cubic-bezier(0.34, 1.56, 0.64, 1), background-color 0.15s ease;
}
.pet-pill:hover {
  transform: translateY(-1px);
  background: #0f172a;
  color: #ffffff;
}
.pet-pill.primary {
  background: #0f172a;
  color: #ffffff;
}
.pet-pill.primary:hover {
  background: #16a34a;
}
.pet-pill.desktop {
  background: #dcfce7;
  color: #15803d;
}
.pet-pill.desktop:hover {
  background: #16a34a;
  color: #ffffff;
}

.ask-popover {
  position: absolute;
  right: 0;
  top: calc(100% + 6px);
  z-index: 30;
  width: min(350px, 86vw);
  padding: 13px 14px;
  border-radius: 18px;
  background: rgba(255, 255, 255, 0.96);
  backdrop-filter: blur(18px);
  border: 1px solid rgba(15, 23, 42, 0.12);
  box-shadow: 0 20px 44px rgba(15, 23, 42, 0.16);
  display: grid;
  gap: 9px;
  animation: popReveal 0.18s cubic-bezier(0.22, 1, 0.36, 1);
}
@keyframes popReveal {
  from { opacity: 0; transform: translateY(-6px) scale(0.97); }
  to { opacity: 1; transform: translateY(0) scale(1); }
}
.ask-popover-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12.5px;
  font-weight: 700;
  color: #0f172a;
}
.ask-popover-head button {
  color: #64748b;
  width: 24px;
  height: 24px;
  border-radius: 6px;
  display: grid;
  place-items: center;
}
.ask-popover-head button:hover {
  background: #f1f5f9;
  color: #0f172a;
}
.ask-form {
  display: flex;
  gap: 6px;
}
.ask-form input {
  flex: 1;
  padding: 7px 11px;
  border-radius: 10px;
  font-size: 13px;
}
.ask-form button {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  background: #0f172a;
  color: #ffffff;
  flex-shrink: 0;
}
.ask-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.ask-chips button {
  padding: 4px 10px;
  border-radius: 99px;
  font-size: 12px;
  font-weight: 600;
  background: #f1f5f9;
  color: #475569;
}
.ask-chips button:hover:not(:disabled) {
  background: #dcfce7;
  color: #166534;
}

@media (max-width: 720px) {
  .floating-pet-stage {
    align-items: flex-start;
  }
  .floating-pet-row {
    flex-direction: row-reverse;
  }
  .floating-bubble {
    margin-bottom: 0;
  }
  .ask-popover {
    right: auto;
    left: 0;
  }
}
</style>

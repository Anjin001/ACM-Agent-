<script setup lang="ts">
import { ref, computed, watch, onBeforeUnmount } from 'vue'
import { Send, Fish, Cookie, Star, MessageCircle, X, Monitor, Sparkles, Play, Plus, Award } from 'lucide-vue-next'
import MaoGuaiMascot, { type PetMood } from './MaoGuaiMascot.vue'
import { api } from '../api'
import { computeAchievements } from '../utils/review'
import type { Feedback, PetLog, PetView, Problem, ProfileModel, Task, UpsolvingItem } from '../types'

const props = defineProps<{
  streak: number
  todayAc: number
  solvedCount?: number
  feedback?: Feedback[]
  profileModel?: ProfileModel | null
  upsolving: UpsolvingItem[]
  nextTask: Task | null
  nextProblem: Problem | null
  celebrateKey: number
  desktopMode: boolean
  pet: PetView | null
}>()

const emit = defineEmits<{
  'toggle-pet': []
  'pet-updated': [pet: PetView]
  'start-task': [task: Task]
  'add-upsolving': [problemId: string]
}>()

const manualMood = ref<PetMood | null>(null)
const pokeKey = ref(0)
const feedKey = ref(0)
const levelupKey = ref(0)
const question = ref('')
const asking = ref(false)
const feeding = ref(false)
const includeNext = ref(false)
let retry: { item: string, requestId: string } | null = null
let replyVersion = 0
let disposed = false
let feedTimer: ReturnType<typeof setTimeout>
const bag = computed(() => [
  { id: 'fish', label: '小鱼干', icon: Fish, count: props.pet?.fish ?? 0, exp: 20, source: '首次完成新题' },
  { id: 'snack', label: '点心', icon: Cookie, count: props.pet?.snacks ?? 0, exp: 10, source: '记录错因和自检' },
  { id: 'star', label: '星果', icon: Star, count: props.pet?.stars ?? 0, exp: 40, source: '独立完成到期复测' },
] as const)
function logDesc(row: PetLog) {
  return [[row.deltaFish, '小鱼干'], [row.deltaSnacks, '点心'], [row.deltaStars, '星果'], [row.deltaExp, '经验']]
    .filter(([v]) => v).map(([v, what]) => (Number(v) > 0 ? '+' : '') + v + ' ' + what).join(' · ')
}
const activePopover = ref<'ask' | 'grow' | null>(null)
const customBubble = ref('')
const customNextCheck = ref('')
let rapidPokes: number[] = []

const stageIcons = ['🐾', '🤓', '🦸', '👑']

const pokeLines = [
  '别光戳我呀，过一道题就能给我赚香脆小鱼干升级进化！',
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
const petLevel = computed(() => props.pet?.level ?? 1)
const petStage = computed(() => props.pet?.stage ?? 1)
const petStageName = computed(() => props.pet?.stageName ?? '奶团毛怪')
const petBalloon = computed(() => props.pet?.balloonColor ?? 'green')
const petProgressPct = computed(() => Math.max(0, Math.min(100, Math.round((props.pet?.progress ?? 0) * 100))))

const achievements = computed(() =>
  computeAchievements({
    streak: props.streak,
    solvedCount: props.solvedCount ?? 0,
    feedback: props.feedback ?? [],
    upsolving: props.upsolving,
    model: props.profileModel ?? null,
    pet: props.pet,
  }),
)
const unlockedAchievementCount = computed(() => achievements.value.filter((a) => a.unlocked).length)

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
    return `${code} 已经交了 ${top.attempts} 发还没过，问我切入点？补题成功还能赚小鱼干哦！`
  }
  if (props.nextProblem) {
    return `下一题是 ${props.nextProblem.code}（${props.nextProblem.title}），过题就能赚小鱼干喂我长大！`
  }
  return '随时准备好陪你刷题啦，做题赚小鱼干喂我进化，也能直接问思路～'
})

watch(
  () => props.celebrateKey,
  (val, oldVal) => {
    if (val !== oldVal) {
      flashMood('happy', '又完成了一题！看看背包，选份食物一起庆祝吧。', 5200)
      pokeKey.value++
    }
  },
)

function resetBubble() {
  ++replyVersion
  clearTimeout(moodResetTimer)
  manualMood.value = null
  customBubble.value = ''
  customNextCheck.value = ''
}
watch(() => props.nextTask?.problemId, () => {
  includeNext.value = false
  resetBubble()
})
onBeforeUnmount(() => {
  disposed = true
  resetBubble()
  clearTimeout(feedTimer)
})
function flashMood(mood: PetMood, line: string, duration = 4200) {
  if (disposed) return
  ++replyVersion
  manualMood.value = mood
  customBubble.value = line
  customNextCheck.value = ''
  clearTimeout(moodResetTimer)
  moodResetTimer = setTimeout(resetBubble, duration)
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

function syncPetToDesktop(pet: PetView) {
  emit('pet-updated', pet)
  window.xunlianDesktop?.notifyEvent?.({ type: 'pet-sync', pet })
}

async function feedTreat(item: 'fish' | 'snack' | 'star') {
  if (feeding.value || asking.value) return
  if (retry?.item !== item) retry = { item, requestId: crypto.randomUUID() }
  feeding.value = true
  rapidPokes = []
  try {
    const res = await api<{
      ok: boolean
      empty?: boolean
      leveledUp?: boolean
      evolved?: boolean
      message?: string
      pet?: PetView
    }>('/pet/feed', 'POST', { count: 1, ...retry })
    if (disposed) return
    retry = null
    if (res.pet) syncPetToDesktop(res.pet)
    if (!res.ok) {
      flashMood('hungry', res.message || '背包里的食物已经用完了。', 4200)
      return
    }
    feedKey.value++
    if (res.evolved || res.leveledUp) {
      levelupKey.value++
      flashMood('levelup', res.message || '毛怪升级啦！', 5200)
    } else {
      flashMood('eating', res.message || '咔哧咔哧，好吃！', 3200)
    }
  } catch {
    flashMood('idle', '还没收到投喂结果，再点同一种食物重试。', 4800)
  } finally {
    if (!disposed) feedTimer = setTimeout(() => { feeding.value = false }, 480)
  }
}

async function updateCustomize(patch: { balloonColor?: string }) {
  try {
    const res = await api<{ ok: boolean; pet?: PetView }>('/pet/customize', 'POST', patch)
    if (!disposed && res.pet) {
      syncPetToDesktop(res.pet)
      pokeKey.value++
    }
  } catch {
    flashMood('idle', '暂时无法更新配色，请重试。')
  }
}

function togglePopover(kind: 'ask' | 'grow') {
  activePopover.value = activePopover.value === kind ? null : kind
}

function sendQuickPrompt(text: string) {
  question.value = text
  void askHint()
}

async function askHint() {
  const q = question.value.trim()
  if (!q || asking.value) return
  resetBubble()
  const version = replyVersion
  asking.value = true
  manualMood.value = 'thinking'
  customBubble.value = '毛怪戴上眼镜帮你看切入点…'
  customNextCheck.value = ''
  try {
    const res = await api<{ reply: string; nextCheck?: string }>('/pet/hint', 'POST', {
      question: q,
      problemId: includeNext.value ? props.nextTask?.problemId || '' : '',
    })
    if (version !== replyVersion) return
    manualMood.value = null
    customBubble.value = res.reply
    customNextCheck.value = res.nextCheck || ''
    question.value = ''
  } catch {
    if (version === replyVersion) flashMood('idle', '连接中断，请稍后重试。')
  } finally {
    asking.value = false
  }
}
</script>

<template>
  <aside class="floating-pet-stage" aria-label="毛怪刷题伴侣" @keydown.esc="activePopover = null">
    <div class="floating-pet-row">
      <div class="floating-bubble">
        <div class="bubble-growth-bar">
          <span class="growth-lv mono">Lv.{{ petLevel }}</span>
          <span class="growth-stage">{{ petStageName }}</span>
          <span class="growth-exp mono">{{ pet?.levelExp ?? 0 }}/{{ pet?.nextLevelExp ?? 40 }}</span>
          <div class="growth-track"><div class="growth-fill" :style="{ width: petProgressPct + '%' }" /></div>
        </div>

        <p role="status">{{ bubbleText }}</p>
        <small v-if="customNextCheck">自检：{{ customNextCheck }}</small>
        <div v-if="!customBubble && (upsolving.length > 0 || (nextTask && nextProblem))" class="bubble-cta-row">
          <button
            v-if="upsolving.length > 0 && !upsolving[0].inPlan"
            type="button"
            class="bubble-action-chip"
            @click="emit('add-upsolving', upsolving[0].problemId)"
          >
            <Plus :size="11" />把 {{ upsolving[0].problem?.code || upsolving[0].problemId }} 加入本周计划
          </button>
          <button
            v-else-if="nextTask && nextProblem"
            type="button"
            class="bubble-action-chip"
            @click="emit('start-task', nextTask)"
          >
            <Play :size="11" />立即开练 {{ nextProblem.code }}
          </button>
        </div>
        <div class="floating-bubble-pills">
          <button
            type="button"
            class="pet-pill"
            :class="{ active: activePopover === 'grow' }"
            :aria-expanded="activePopover === 'grow'"
            @click="togglePopover('grow')"
          >
            <Sparkles :size="12" />成长
          </button>
          <button type="button" class="pet-pill primary" :aria-expanded="activePopover === 'ask'" @click="togglePopover('ask')">
            <MessageCircle :size="12" />{{ activePopover === 'ask' ? '收起' : '问思路' }}
          </button>
          <button v-if="desktopMode" type="button" class="pet-pill desktop" @click="emit('toggle-pet')">
            <Monitor :size="12" />桌宠
          </button>
        </div>
      </div>

      <div class="floating-sprite">
        <MaoGuaiMascot
          :mood="currentMood"
          :stage="petStage"
          :balloon-color="petBalloon"
          :size="144"
          :poke-key="pokeKey"
          :feed-key="feedKey"
          :levelup-key="levelupKey"
          @poke="handlePoke"
        />
      </div>
    </div>

    <div class="pet-bag" aria-label="背包，点击食物投喂">
      <button v-for="food in bag" :key="food.id" type="button" :class="food.id"
        :title="food.source + '可获得' + food.label + '，投喂一次增加 ' + food.exp + ' 经验'"
        :aria-label="'投喂' + food.label + '，库存 ' + food.count + '，增加 ' + food.exp + ' 经验'"
        :disabled="feeding || asking || !food.count" @click="feedTreat(food.id)">
        <span><component :is="food.icon" :size="17" />{{ food.label }} <b class="mono">×{{ food.count }}</b></span>
        <small>{{ food.count ? '投喂 +' + food.exp + ' 经验' : food.source }}</small>
      </button>
    </div>
    <div v-if="activePopover === 'grow'" class="pet-popover">
      <div class="popover-head">
        <span>毛怪成长 · Lv.{{ petLevel }} {{ petStageName }}</span>
        <button type="button" aria-label="关闭" @click="activePopover = null"><X :size="14" /></button>
      </div>

      <div class="grow-earn">
        <span v-for="food in bag" :key="food.id"><component :is="food.icon" :size="14" />{{ food.source }} · {{ food.label }} +{{ food.exp }} 经验</span>
        <span>食物不会过期，休息也不会掉级。</span>
      </div>
      <div v-if="pet?.recentLogs?.length" class="grow-block">
        <strong class="grow-label">最近收支</strong>
        <div v-for="(row, i) in pet.recentLogs.slice(0, 8)" :key="i" class="grow-log">
          <span>{{ row.reason }}</span><strong>{{ logDesc(row) }}</strong>
        </div>
      </div>
      <div class="grow-stages">
        <div
          v-for="st in pet?.stages || []"
          :key="st.stage"
          class="grow-stage-item"
          :class="{ unlocked: st.unlocked, current: st.stage === petStage }"
          :title="st.subtitle"
        >
          <span class="grow-stage-ico">{{ stageIcons[st.stage - 1] || '🐾' }}</span>
          <strong>{{ st.name }}</strong>
          <span class="mono">Lv.{{ st.minLevel }}+</span>
        </div>
      </div>

      <div class="grow-block">
        <div class="grow-label">
          <span>AC 气球配色</span>
          <span class="muted">升级解锁 CF 段位色</span>
        </div>
        <div class="balloon-swatches">
          <button
            v-for="skin in pet?.balloonSkins || []"
            :key="skin.id"
            type="button"
            class="swatch-btn"
            :class="[skin.id, { active: skin.id === petBalloon }]"
            :disabled="!skin.unlocked"
            :title="skin.unlocked ? `${skin.name} (${skin.rankLabel})` : `${skin.name} · Lv.${skin.unlockLevel} 解锁`"
            @click="updateCustomize({ balloonColor: skin.id })"
          >
            {{ skin.unlocked ? (skin.id === 'gold' ? '★' : 'AC') : `L${skin.unlockLevel}` }}
          </button>
        </div>
      </div>

      <div class="grow-block">
        <div class="grow-label">
          <span><Award :size="12" style="vertical-align:-2px;margin-right:3px;" />训练成就图鉴</span>
          <span class="mono muted">{{ unlockedAchievementCount }}/{{ achievements.length }}</span>
        </div>
        <div class="achievement-grid">
          <div
            v-for="badge in achievements"
            :key="badge.id"
            class="achievement-tile"
            :class="{ unlocked: badge.unlocked }"
            :title="badge.desc"
          >
            <span class="ach-ico">{{ badge.icon }}</span>
            <div class="ach-body">
              <strong>{{ badge.title }}</strong>
              <span class="mono">{{ badge.progress }}</span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <div v-if="activePopover === 'ask'" class="pet-popover">
      <div class="popover-head">
        <span>问毛怪不剧透思路</span>
        <button type="button" aria-label="收起提问" @click="activePopover = null"><X :size="14" /></button>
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
      <label v-if="nextProblem" class="ask-target"><input v-model="includeNext" type="checkbox" />
        针对 {{ nextProblem.code }} 提示</label>
      <small class="ask-note">指定题目或输入题号会记录一次求助。泛问知识点不影响独立完成统计。</small>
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
  position:relative;
  display:flex;
  flex-direction:column;
  justify-content:space-between;
  gap:14px;
  container-type:inline-size;
  border:1px solid #26a38830;
  border-radius:20px;
  padding:17px;
  background:radial-gradient(ellipse at 94% 10%,#f9ecbc69,transparent 48%),
    radial-gradient(circle,#149f8024 1px,transparent 1.2px) 0 0 / 15px 15px,
    linear-gradient(135deg,#e1f8ef,#e6f4fb 88%);
}
:global(:root[data-theme='dark'] .floating-pet-stage) {
  background:radial-gradient(ellipse at 90% 10%,#15796877,transparent 55%),
    radial-gradient(circle,#d9fff524 1px,transparent 1.2px) 0 0 / 15px 15px,#152f39;
}
.floating-pet-row { display:flex; align-items:center; gap:8px; flex:1; width:100%; min-width:0; }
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
  min-width: 0;
  flex:1;
  padding: 11px 13px;
  border-radius: 18px 18px 4px 18px;
  background: rgba(255, 255, 255, 0.95);
  backdrop-filter: blur(14px);
  border: 1px solid rgba(34, 197, 94, 0.32);
  box-shadow: 0 12px 28px rgba(15, 23, 42, 0.08);
  display: grid;
  gap: 7px;
}

.bubble-growth-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  padding-bottom: 6px;
  border-bottom: 1px solid rgba(15, 23, 42, 0.07);
}
.growth-lv {
  padding: 1px 6px;
  border-radius: 99px;
  background: #15763a;
  color: #ffffff;
  font-size: 10.5px;
  font-weight: 800;
}
.growth-stage {
  font-size: 11.5px;
  font-weight: 700;
  color: #0f172a;
}
.growth-exp {
  margin-left: auto;
  font-size: 10.5px;
  color: #64748b;
}
.growth-track {
  width: 100%;
  height: 4px;
  border-radius: 99px;
  background: #e2e8f0;
  overflow: hidden;
}
.growth-fill {
  height: 100%;
  border-radius: 99px;
  background: linear-gradient(90deg, #22c55e, #f59e0b);
  transition: width 0.4s cubic-bezier(0.22, 1, 0.36, 1);
}

.floating-bubble p {
  font-size: 13px;
  line-height: 1.52;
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
  padding: 4px 8.5px;
  border-radius: 99px;
  font-size: 11.5px;
  font-weight: 650;
  background: #f1f5f9;
  color: #334155;
  transition: transform 0.2s cubic-bezier(0.34, 1.56, 0.64, 1), background-color 0.15s ease;
}
.pet-pill:hover,
.pet-pill.active {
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

.pet-popover {
  position: absolute;
  right: 0;
  top: calc(100% + 6px);
  z-index: 30;
  width: min(420px, 100%);
  max-height:min(59vh,520px);
  overflow:auto;
  overscroll-behavior:contain;
  padding: 13px 14px;
  border-radius: 18px;
  background: rgba(255, 255, 255, 0.97);
  backdrop-filter: blur(18px);
  border: 1px solid rgba(15, 23, 42, 0.12);
  box-shadow: 0 20px 44px rgba(15, 23, 42, 0.16);
  display: grid;
  gap: 11px;
  animation: popReveal 0.18s cubic-bezier(0.22, 1, 0.36, 1);
}
@keyframes popReveal {
  from { opacity: 0; transform: translateY(-6px) scale(0.97); }
  to { opacity: 1; transform: translateY(0) scale(1); }
}
.popover-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12.5px;
  font-weight: 700;
  color: #0f172a;
}
.popover-head button {
  color: #64748b;
  width: 24px;
  height: 24px;
  border-radius: 6px;
  display: grid;
  place-items: center;
}
.popover-head button:hover {
  background: #f1f5f9;
  color: #0f172a;
}

.grow-stages {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 6px;
}
.grow-stage-item {
  padding: 7px 4px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  text-align: center;
  display: grid;
  gap: 2px;
  opacity: 0.48;
  font-size: 10.5px;
  color: #475569;
}
.grow-stage-item.unlocked {
  opacity: 1;
}
.grow-stage-item.current {
  opacity: 1;
  background: #f0fdf4;
  border-color: #22c55e;
  color: #14532d;
}
.grow-stage-ico {
  font-size: 15px;
}
.grow-stage-item strong {
  font-size: 11px;
  color: #0f172a;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.grow-block {
  display: grid;
  gap: 6px;
}
.grow-label {
  display: flex;
  justify-content: space-between;
  font-size: 11.5px;
  font-weight: 700;
  color: #334155;
}
.grow-label .muted {
  font-weight: 500;
  color: #94a3b8;
  font-size: 11px;
}

.balloon-swatches {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
}
.swatch-btn {
  width: 30px;
  height: 30px;
  border-radius: 999px;
  border: 2px solid transparent;
  color: #ffffff;
  font-size: 10px;
  font-weight: 800;
  display: grid;
  place-items: center;
  box-shadow: inset 0 2px 4px rgba(255, 255, 255, 0.45), 0 3px 8px rgba(15, 23, 42, 0.14);
  transition: transform 0.15s ease, border-color 0.15s ease;
}
.swatch-btn:hover:not(:disabled) {
  transform: scale(1.12);
}
.swatch-btn.active {
  border-color: #0f172a;
  transform: scale(1.1);
}
.swatch-btn:disabled {
  opacity: 0.36;
  cursor: not-allowed;
}
.swatch-btn.green { background: radial-gradient(circle at 32% 28%, #86efac, #16a34a); }
.swatch-btn.cyan { background: radial-gradient(circle at 32% 28%, #a5f3fc, #0891b2); }
.swatch-btn.blue { background: radial-gradient(circle at 32% 28%, #bfdbfe, #2563eb); }
.swatch-btn.purple { background: radial-gradient(circle at 32% 28%, #e9d5ff, #9333ea); }
.swatch-btn.orange { background: radial-gradient(circle at 32% 28%, #fed7aa, #ea580c); }
.swatch-btn.red { background: radial-gradient(circle at 32% 28%, #fecaca, #dc2626); }
.swatch-btn.gold { background: radial-gradient(circle at 32% 28%, #fef08a, #d97706); }

.bubble-cta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.bubble-action-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 9px;
  border-radius: 99px;
  background: rgba(14, 165, 233, 0.12);
  border: 1px solid rgba(14, 165, 233, 0.28);
  color: #0369a1;
  font-size: 11.5px;
  font-weight: 700;
}
.bubble-action-chip:hover {
  background: rgba(14, 165, 233, 0.2);
}

.achievement-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
}
.achievement-tile {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 6px 8px;
  border-radius: 10px;
  background: var(--surface-subtle, #f8fafc);
  border: 1px solid var(--border, #e2e8f0);
  opacity: 0.6;
}
.achievement-tile.unlocked {
  opacity: 1;
  background: rgba(22, 163, 74, 0.08);
  border-color: rgba(22, 163, 74, 0.3);
}
.ach-ico {
  font-size: 15px;
  flex-shrink: 0;
}
.ach-body {
  min-width: 0;
  display: grid;
  gap: 1px;
}
.ach-body strong {
  font-size: 11.5px;
  color: var(--ink, #0f172a);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ach-body span {
  font-size: 10.5px;
  color: var(--muted, #64748b);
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

.pet-bag {display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:8px;}
.pet-bag button {
  display:grid;align-content:center;gap:4px;padding:9px 2px;
  background:var(--surface);border:1px solid var(--border);border-radius:13px;
  color:var(--ink);box-shadow:0 2px 5px #052b3007;transition:transform .15s,box-shadow .15s;
}
.pet-bag button:enabled:hover {transform:translateY(-2px);box-shadow:0 4px 10px #046e5f18;border-color:#3fae87;}
.pet-bag button:disabled {opacity:.85;cursor:default;background:color-mix(in srgb,var(--surface),transparent 20%);}
.pet-bag span,.grow-earn span,.ask-target {display:flex;align-items:center;justify-content:center;gap:4px;font-size:12px;font-weight:650;}
.pet-bag small {color:var(--muted);font-size:11.5px;}
.pet-bag .fish svg {color:#208dcc;fill:#3daef438;}
.pet-bag .snack svg {color:#b06b23;fill:#ffbd4b48;}
.pet-bag .star svg {color:#ae63cf;fill:#cf76ee38;}
.grow-earn {background:var(--bg);padding:9px;border-radius:10px;display:grid;gap:4px;}
.grow-earn span,.ask-target {justify-content:start;gap:6px;line-height:1.5;color:var(--ink-soft);}
.ask-target input {width:16px;height:16px;}
.ask-note {color:var(--muted);font-size:12px;line-height:1.6;}
.grow-log {display:flex;align-items:center;justify-content:space-between;gap:5px;font-size:12px;padding:5px 0;line-height:1.5;color:var(--ink-soft);overflow-wrap:anywhere;}
.grow-log strong {color:var(--ink);white-space:nowrap;}
.growth-stage {color:var(--ink);}
.growth-exp {color:var(--muted);}
.floating-bubble p {overflow-wrap:anywhere;max-height:160px;overflow:auto;white-space:pre-line;}
@container (max-width:410px) {
  .floating-sprite {width:108px;}
  .floating-sprite :deep(button) {max-width:100%;max-height:108px;}
  .floating-bubble {padding:10px;}
}
@container (max-width:335px) {
  .floating-sprite {width:72px;}
  .floating-sprite :deep(button) {max-height:72px;}
  .pet-bag {gap:4px;}
  .pet-bag span {gap:2px;font-size:11px;}
  .pet-bag small {font-size:10px;}
  .pet-bag span svg {width:12px;}
  .floating-bubble-pills {gap:3px;}
  .pet-pill {padding:6px;}
  .grow-stages {grid-template-columns:1fr 1fr;}
}
@container (max-width:285px) {
  .floating-pet-row {flex-direction:column-reverse; align-items:flex-start; gap:6px;}
  .floating-bubble {width:100%; max-width:100%; flex:auto;}
  .pet-bag span {flex-wrap:wrap;}
}
</style>

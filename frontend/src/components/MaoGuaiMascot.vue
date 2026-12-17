<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'

export type PetMood = 'idle' | 'happy' | 'thinking' | 'sleepy' | 'shy' | 'puffed' | 'eating' | 'hungry' | 'levelup'

const props = withDefaults(
  defineProps<{
    mood?: PetMood
    size?: number
    trackPointer?: boolean
    pokeKey?: number
    feedKey?: number
    levelupKey?: number
    stage?: number
    balloonColor?: string
  }>(),
  {
    mood: 'idle',
    size: 148,
    trackPointer: true,
    pokeKey: 0,
    feedKey: 0,
    levelupKey: 0,
    stage: 1,
    balloonColor: 'green',
  },
)

const emit = defineEmits<{
  poke: []
}>()

const rootRef = ref<HTMLElement | null>(null)
const lookX = ref(0)
const lookY = ref(0)
const bouncing = ref(false)
const shockwave = ref(false)
const flyingFishes = ref<number[]>([])
const burstParticles = ref<{ id: number; text: string; dx: number; dy: number; tone: string }[]>([])
let bounceTimer: ReturnType<typeof setTimeout>
let shockTimer: ReturnType<typeof setTimeout>
let particleSeq = 0

const normalizedStage = computed(() => Math.max(1, Math.min(4, Math.round(props.stage || 1))))
const normalizedBalloon = computed(() => {
  const valid = ['green', 'cyan', 'blue', 'purple', 'orange', 'red', 'gold']
  return valid.includes(props.balloonColor) ? props.balloonColor : 'green'
})

function triggerBounce(particleText = '✦', tone = '', count = 1) {
  bouncing.value = false
  requestAnimationFrame(() => {
    bouncing.value = true
    clearTimeout(bounceTimer)
    bounceTimer = setTimeout(() => {
      bouncing.value = false
    }, 520)
  })
  const symbols = tone === 'gold' ? [particleText, '✦', '★', '♥', '✦'] : [particleText, '✦', 'AC!']
  for (let i = 0; i < count; i++) {
    const id = ++particleSeq
    const dx = (Math.random() - 0.5) * 62
    const dy = -28 - Math.random() * 28
    burstParticles.value.push({ id, text: i === 0 ? particleText : symbols[i % symbols.length], dx, dy, tone })
    setTimeout(() => {
      burstParticles.value = burstParticles.value.filter((p) => p.id !== id)
    }, 900)
  }
}

function triggerFishToss() {
  const id = ++particleSeq
  flyingFishes.value.push(id)
  setTimeout(() => {
    flyingFishes.value = flyingFishes.value.filter((x) => x !== id)
  }, 560)
  setTimeout(() => {
    triggerBounce('+20 EXP', 'gold', 3)
  }, 300)
}

function triggerShockwave() {
  shockwave.value = false
  requestAnimationFrame(() => {
    shockwave.value = true
    clearTimeout(shockTimer)
    shockTimer = setTimeout(() => {
      shockwave.value = false
    }, 920)
  })
  triggerBounce('Lv UP!', 'gold', 6)
}

watch(
  () => props.pokeKey,
  (val, oldVal) => {
    if (val !== oldVal) triggerBounce(props.mood === 'happy' ? 'AC!' : '♥')
  },
)
watch(
  () => props.feedKey,
  (val, oldVal) => {
    if (val !== oldVal) triggerFishToss()
  },
)
watch(
  () => props.levelupKey,
  (val, oldVal) => {
    if (val !== oldVal) triggerShockwave()
  },
)

function onClickMascot() {
  triggerBounce(props.mood === 'happy' ? 'AC!' : '♪')
  emit('poke')
}

function handlePointerMove(event: PointerEvent) {
  if (
    !props.trackPointer ||
    !rootRef.value ||
    props.mood === 'sleepy' ||
    props.mood === 'puffed' ||
    props.mood === 'eating' ||
    props.mood === 'levelup'
  ) {
    lookX.value = 0
    lookY.value = 0
    return
  }
  const rect = rootRef.value.getBoundingClientRect()
  const cx = rect.left + rect.width * 0.44
  const cy = rect.top + rect.height * 0.56
  const dx = event.clientX - cx
  const dy = event.clientY - cy
  const dist = Math.hypot(dx, dy) || 1
  const maxShift = 3.2
  const factor = Math.min(1, dist / 180)
  lookX.value = (dx / dist) * maxShift * factor
  lookY.value = (dy / dist) * (maxShift * 0.72) * factor
}

const eyeTransform = computed(() => `translate(${lookX.value.toFixed(2)}px, ${lookY.value.toFixed(2)}px)`)

const showGlasses = computed(() => {
  if (props.mood === 'sleepy' || props.mood === 'puffed' || props.mood === 'levelup') return false
  return props.mood === 'thinking' || normalizedStage.value >= 2
})

onMounted(() => {
  if (props.trackPointer) {
    window.addEventListener('pointermove', handlePointerMove, { passive: true })
  }
})
onUnmounted(() => {
  window.removeEventListener('pointermove', handlePointerMove)
  clearTimeout(bounceTimer)
  clearTimeout(shockTimer)
})
</script>

<template>
  <button
    ref="rootRef"
    type="button"
    class="maoguai-wrap"
    :class="['mood-' + mood, 'stage-' + normalizedStage, 'balloon-' + normalizedBalloon, { bouncing }]"
    :style="{ width: size + 'px', height: size + 'px' }"
    aria-label="戳一戳毛怪桌宠"
    @click="onClickMascot"
  >
    <div v-if="shockwave" class="mg-shockwave" aria-hidden="true" />

    <svg viewBox="0 0 240 232" class="maoguai-svg" xmlns="http://www.w3.org/2000/svg">
      <defs>
        <radialGradient id="webMgFur" cx="38%" cy="28%" r="68%">
          <stop offset="0%" stop-color="#C9926B" />
          <stop offset="46%" stop-color="#9A6240" />
          <stop offset="84%" stop-color="#76472C" />
          <stop offset="100%" stop-color="#5B331D" />
        </radialGradient>
        <linearGradient id="webMgFurHighlight" x1="15%" y1="0%" x2="75%" y2="85%">
          <stop offset="0%" stop-color="rgba(255, 240, 224, 0.34)" />
          <stop offset="55%" stop-color="rgba(255, 240, 224, 0.04)" />
          <stop offset="100%" stop-color="rgba(255, 240, 224, 0)" />
        </linearGradient>
        <linearGradient id="webMgFurShade" x1="50%" y1="60%" x2="50%" y2="100%">
          <stop offset="0%" stop-color="rgba(45, 22, 11, 0)" />
          <stop offset="100%" stop-color="rgba(45, 22, 11, 0.24)" />
        </linearGradient>
        <radialGradient id="webMgBelly" cx="50%" cy="35%" r="62%">
          <stop offset="0%" stop-color="#FFF5EA" />
          <stop offset="68%" stop-color="#F1D8BE" />
          <stop offset="100%" stop-color="#DFBC9A" />
        </radialGradient>
        <linearGradient id="webMgIris" x1="0%" y1="0%" x2="0%" y2="100%">
          <stop offset="0%" stop-color="#7C2D12" />
          <stop offset="48%" stop-color="#EA580C" />
          <stop offset="86%" stop-color="#F59E0B" />
          <stop offset="100%" stop-color="#FDE68A" />
        </linearGradient>
        <linearGradient id="webCapeGrad" x1="20%" y1="0%" x2="80%" y2="100%">
          <stop offset="0%" stop-color="#1E3A8A" />
          <stop offset="55%" stop-color="#1D4ED8" />
          <stop offset="100%" stop-color="#0F172A" />
        </linearGradient>
        <linearGradient id="webCrownGrad" x1="0%" y1="0%" x2="100%" y2="100%">
          <stop offset="0%" stop-color="#FEF08A" />
          <stop offset="45%" stop-color="#F59E0B" />
          <stop offset="100%" stop-color="#B45309" />
        </linearGradient>
        <linearGradient id="webBowGrad" x1="0%" y1="0%" x2="100%" y2="100%">
          <stop offset="0%" stop-color="#FB7185" />
          <stop offset="100%" stop-color="#E11D48" />
        </linearGradient>

        <radialGradient id="webBalloon-green" cx="34%" cy="26%" r="72%">
          <stop offset="0%" stop-color="#BBF7D0" />
          <stop offset="36%" stop-color="#22C55E" />
          <stop offset="100%" stop-color="#15803D" />
        </radialGradient>
        <radialGradient id="webBalloon-cyan" cx="34%" cy="26%" r="72%">
          <stop offset="0%" stop-color="#A5F3FC" />
          <stop offset="36%" stop-color="#06B6D4" />
          <stop offset="100%" stop-color="#0E7490" />
        </radialGradient>
        <radialGradient id="webBalloon-blue" cx="34%" cy="26%" r="72%">
          <stop offset="0%" stop-color="#BFDBFE" />
          <stop offset="36%" stop-color="#3B82F6" />
          <stop offset="100%" stop-color="#1D4ED8" />
        </radialGradient>
        <radialGradient id="webBalloon-purple" cx="34%" cy="26%" r="72%">
          <stop offset="0%" stop-color="#E9D5FF" />
          <stop offset="36%" stop-color="#A855F7" />
          <stop offset="100%" stop-color="#6B21A8" />
        </radialGradient>
        <radialGradient id="webBalloon-orange" cx="34%" cy="26%" r="72%">
          <stop offset="0%" stop-color="#FED7AA" />
          <stop offset="36%" stop-color="#F97316" />
          <stop offset="100%" stop-color="#C2410C" />
        </radialGradient>
        <radialGradient id="webBalloon-red" cx="34%" cy="26%" r="72%">
          <stop offset="0%" stop-color="#FECACA" />
          <stop offset="36%" stop-color="#EF4444" />
          <stop offset="100%" stop-color="#B91C1C" />
        </radialGradient>
        <radialGradient id="webBalloon-gold" cx="32%" cy="24%" r="72%">
          <stop offset="0%" stop-color="#FEF9C3" />
          <stop offset="38%" stop-color="#FACC15" />
          <stop offset="76%" stop-color="#D97706" />
          <stop offset="100%" stop-color="#92400E" />
        </radialGradient>

        <filter id="webGoldGlow" x="-30%" y="-30%" width="160%" height="160%">
          <feDropShadow dx="0" dy="0" stdDeviation="4" flood-color="#FACC15" flood-opacity="0.55" />
        </filter>
      </defs>

      <ellipse cx="106" cy="212" rx="46" ry="8.5" fill="rgba(15, 23, 42, 0.12)" class="mg-shadow" />

      <g v-if="normalizedStage >= 4" class="mg-royal-halo">
        <circle cx="106" cy="144" r="74" fill="none" stroke="rgba(250, 204, 21, 0.38)" stroke-width="1.6" stroke-dasharray="5 7" />
        <circle cx="106" cy="144" r="64" fill="none" stroke="rgba(52, 211, 153, 0.28)" stroke-width="1.2" stroke-dasharray="2 9" />
        <text x="32" y="102" font-family="'JetBrains Mono',monospace" font-size="9.5" font-weight="800" fill="#D97706" opacity="0.88">&lt;/&gt;</text>
        <path d="M 42 178 L 44.5 183 L 49.5 185.5 L 44.5 188 L 42 193 L 39.5 188 L 34.5 185.5 L 39.5 183 Z" fill="#F59E0B" />
      </g>

      <g class="mg-balloon-group">
        <path
          d="M 178 90 Q 172 120 158 140 T 148 156"
          fill="none"
          stroke="#9CA3AF"
          stroke-width="2.1"
          stroke-linecap="round"
        />
        <polygon class="mg-balloon-knot" points="178,89 173,96 183,96" />
        <ellipse
          class="mg-balloon-orb"
          cx="178"
          cy="58"
          rx="30"
          ry="34"
          stroke-width="2.3"
          :filter="normalizedBalloon === 'gold' ? 'url(#webGoldGlow)' : undefined"
        />
        <ellipse cx="165" cy="44" rx="6.5" ry="12" transform="rotate(-22 165 44)" fill="rgba(255,255,255,0.48)" />
        <circle cx="159" cy="58" r="2.4" fill="rgba(255,255,255,0.56)" />
        <path d="M 197 70 Q 192 80 182 84" fill="none" stroke="rgba(255,255,255,0.28)" stroke-width="2" stroke-linecap="round" />
        <text
          x="178"
          y="65"
          text-anchor="middle"
          font-family="'JetBrains Mono','Segoe UI',sans-serif"
          font-weight="800"
          :font-size="normalizedBalloon === 'gold' ? 16.5 : 20"
          fill="#FFFFFF"
        >
          {{ normalizedBalloon === 'gold' ? '★AC' : 'AC' }}
        </text>
        <g v-if="normalizedStage >= 3">
          <path d="M 213 36 L 215.5 41.5 L 221 44 L 215.5 46.5 L 213 52 L 210.5 46.5 L 205 44 L 210.5 41.5 Z" fill="#F59E0B" />
          <circle cx="144" cy="36" r="2.5" fill="#22C55E" />
        </g>
        <g v-if="mood === 'happy' || mood === 'eating' || mood === 'levelup'">
          <path d="M 211 24 L 214 31 L 221 34 L 214 37 L 211 44 L 208 37 L 201 34 L 208 31 Z" fill="#F59E0B" />
          <path d="M 142 26 L 144.5 31.5 L 150 34 L 144.5 36.5 L 142 42 L 139.5 36.5 L 134 34 L 139.5 31.5 Z" fill="#22C55E" />
        </g>
      </g>

      <g class="mg-body-group">
        <g v-if="normalizedStage >= 3" class="mg-cape">
          <path
            d="M 62 128 C 40 144, 34 176, 40 198 C 56 202, 74 198, 92 195 L 122 195 C 142 198, 158 201, 170 194 C 173 174, 168 145, 150 128 Z"
            fill="url(#webCapeGrad)"
            stroke="#0F172A"
            stroke-width="2.2"
            stroke-linejoin="round"
          />
          <path d="M 44 191 Q 105 201 166 189" fill="none" stroke="#FBBF24" stroke-width="2.2" stroke-linecap="round" opacity="0.88" />
        </g>

        <ellipse cx="83" cy="200" rx="15" ry="9.5" fill="#633922" stroke="#3B1F10" stroke-width="2.4" />
        <ellipse cx="81" cy="197.5" rx="7" ry="3.2" fill="rgba(255, 232, 214, 0.18)" />
        <ellipse cx="129" cy="200" rx="15" ry="9.5" fill="#633922" stroke="#3B1F10" stroke-width="2.4" />
        <ellipse cx="127" cy="197.5" rx="7" ry="3.2" fill="rgba(255, 232, 214, 0.18)" />

        <path
          d="M 106 84
             C 122 84, 136 89, 146 99
             C 155 101, 162 110, 159 122
             C 166 132, 167 148, 160 162
             C 158 178, 146 193, 129 198
             C 114 202, 98 202, 83 198
             C 66 193, 54 178, 52 162
             C 45 148, 46 132, 53 122
             C 50 110, 57 101, 66 99
             C 76 89, 90 84, 106 84 Z"
          fill="url(#webMgFur)"
          stroke="#3B1F10"
          stroke-width="2.6"
          stroke-linejoin="round"
        />
        <path
          d="M 106 86 C 122 86, 135 91, 144 100 C 132 95, 118 93, 104 94 C 82 95, 65 108, 57 127 C 53 114, 58 103, 68 100 C 78 91, 91 86, 106 86 Z"
          fill="url(#webMgFurHighlight)"
        />
        <path
          d="M 55 162 C 58 179, 70 192, 85 196 C 98 200, 114 200, 127 196 C 142 192, 154 179, 157 162 C 149 180, 132 190, 106 190 C 80 190, 63 180, 55 162 Z"
          fill="url(#webMgFurShade)"
        />
        <path d="M 53 136 Q 47 139 51 144" fill="none" stroke="#3B1F10" stroke-width="2" stroke-linecap="round" />
        <path d="M 159 136 Q 165 139 161 144" fill="none" stroke="#3B1F10" stroke-width="2" stroke-linecap="round" />

        <g class="mg-ahoge">
          <path
            d="M 101 86 C 95 66, 113 54, 125 65 C 116 66, 110 74, 111 86 Z"
            fill="#9A6240"
            stroke="#3B1F10"
            stroke-width="2.4"
            stroke-linejoin="round"
          />
          <path
            v-if="normalizedStage >= 2"
            d="M 95 87 C 84 72, 89 60, 99 69 C 96 75, 97 80, 101 86"
            fill="#B27853"
            stroke="#3B1F10"
            stroke-width="2.2"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </g>

        <g v-if="normalizedStage >= 4" class="mg-crown" filter="url(#webGoldGlow)">
          <path
            d="M 88 80 L 84 62 L 97 70 L 106 56 L 115 70 L 128 62 L 124 80 Q 106 84 88 80 Z"
            fill="url(#webCrownGrad)"
            stroke="#78350F"
            stroke-width="2"
            stroke-linejoin="round"
          />
          <circle cx="106" cy="72" r="3.2" fill="#22C55E" stroke="#14532D" stroke-width="1" />
          <circle cx="95" cy="74" r="1.8" fill="#FEF08A" />
          <circle cx="117" cy="74" r="1.8" fill="#FEF08A" />
        </g>

        <ellipse cx="106" cy="170" rx="34" ry="23" fill="url(#webMgBelly)" />
        <path d="M 106 157 Q 104 166 106 174" stroke="#CDA57E" stroke-width="1.8" stroke-linecap="round" fill="none" opacity="0.65" />

        <g v-if="normalizedStage >= 2">
          <path d="M 106 151 L 94 145 L 94 157 Z" fill="url(#webBowGrad)" stroke="#4C0519" stroke-width="1.6" stroke-linejoin="round" />
          <path d="M 106 151 L 118 145 L 118 157 Z" fill="url(#webBowGrad)" stroke="#4C0519" stroke-width="1.6" stroke-linejoin="round" />
          <circle cx="106" cy="151" r="3.4" fill="#FDA4AF" stroke="#4C0519" stroke-width="1.5" />
        </g>

        <g v-if="normalizedStage >= 3">
          <polygon points="129,165 125,175 130,173 135,175 131,165" fill="#EF4444" />
          <circle cx="130" cy="162" r="6.5" fill="url(#webCrownGrad)" stroke="#78350F" stroke-width="1.5" />
          <path d="M 130 158.5 L 131.1 160.8 L 133.6 161.2 L 131.8 162.9 L 132.2 165.4 L 130 164.2 L 127.8 165.4 L 128.2 162.9 L 126.4 161.2 L 128.9 160.8 Z" fill="#FFFBEB" />
        </g>

        <ellipse
          cx="72"
          cy="142"
          rx="10"
          ry="5.5"
          :fill="mood === 'shy' || mood === 'eating' ? '#FB7185' : mood === 'puffed' ? '#EF4444' : '#FB923C'"
          :opacity="mood === 'shy' || mood === 'eating' ? 0.82 : mood === 'puffed' ? 0.65 : 0.44"
        />
        <ellipse
          cx="140"
          cy="142"
          rx="10"
          ry="5.5"
          :fill="mood === 'shy' || mood === 'eating' ? '#FB7185' : mood === 'puffed' ? '#EF4444' : '#FB923C'"
          :opacity="mood === 'shy' || mood === 'eating' ? 0.82 : mood === 'puffed' ? 0.65 : 0.44"
        />

        <g v-if="mood === 'puffed'">
          <path d="M 148 93 L 155 99 M 155 93 L 148 99" stroke="#EF4444" stroke-width="3" stroke-linecap="round" />
          <path d="M 141 87 Q 146 93 140 97 M 157 88 Q 152 93 158 98" fill="none" stroke="#EF4444" stroke-width="2.2" stroke-linecap="round" />
        </g>

        <g v-if="mood === 'levelup'">
          <path d="M 85 114 L 88.5 123.5 L 98 127 L 88.5 130.5 L 85 140 L 81.5 130.5 L 72 127 L 81.5 123.5 Z" fill="#FBBF24" stroke="#78350F" stroke-width="1.6" stroke-linejoin="round" />
          <path d="M 127 114 L 130.5 123.5 L 140 127 L 130.5 130.5 L 127 140 L 123.5 130.5 L 114 127 L 123.5 123.5 Z" fill="#FBBF24" stroke="#78350F" stroke-width="1.6" stroke-linejoin="round" />
        </g>
        <g v-else-if="mood === 'happy' || mood === 'eating'">
          <path d="M 74 130 Q 85 116 96 130" fill="none" stroke="#2A140A" stroke-width="3.6" stroke-linecap="round" />
          <path d="M 116 130 Q 127 116 138 130" fill="none" stroke="#2A140A" stroke-width="3.6" stroke-linecap="round" />
        </g>
        <g v-else-if="mood === 'puffed'">
          <path d="M 74 121 L 94 128 L 74 135" fill="none" stroke="#2A140A" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round" />
          <path d="M 138 121 L 118 128 L 138 135" fill="none" stroke="#2A140A" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round" />
        </g>
        <g v-else-if="mood === 'sleepy'">
          <path d="M 74 128 Q 85 136 96 128" fill="none" stroke="#2A140A" stroke-width="3.2" stroke-linecap="round" />
          <path d="M 116 128 Q 127 136 138 128" fill="none" stroke="#2A140A" stroke-width="3.2" stroke-linecap="round" />
          <g class="mg-zzz" fill="#64748B" font-family="'JetBrains Mono',sans-serif" font-weight="700">
            <text x="140" y="102" font-size="11">z</text>
            <text x="150" y="90" font-size="14">Z</text>
          </g>
        </g>
        <g v-else>
          <g class="mg-eye-blink">
            <ellipse cx="85" cy="127" rx="11.2" ry="12.2" fill="#2A140A" />
            <g :style="{ transform: eyeTransform }">
              <ellipse cx="85" cy="129.2" rx="7.8" ry="8.4" fill="url(#webMgIris)" />
              <circle cx="85" cy="127" r="4.4" fill="#2A140A" />
              <circle cx="81" cy="122" r="3.3" fill="#FFFFFF" />
              <circle cx="89" cy="131.5" r="1.5" fill="#FFFFFF" />
              <circle v-if="mood === 'hungry'" cx="89" cy="123" r="1.7" fill="rgba(255,255,255,0.85)" />
            </g>
          </g>
          <g class="mg-eye-blink">
            <ellipse cx="127" cy="127" rx="11.2" ry="12.2" fill="#2A140A" />
            <g :style="{ transform: eyeTransform }">
              <ellipse cx="127" cy="129.2" rx="7.8" ry="8.4" fill="url(#webMgIris)" />
              <circle cx="127" cy="127" r="4.4" fill="#2A140A" />
              <circle cx="123" cy="122" r="3.3" fill="#FFFFFF" />
              <circle cx="131" cy="131.5" r="1.5" fill="#FFFFFF" />
              <circle v-if="mood === 'hungry'" cx="131" cy="123" r="1.7" fill="rgba(255,255,255,0.85)" />
            </g>
          </g>
        </g>

        <g v-if="showGlasses" stroke="#1E293B" stroke-width="2.1" fill="rgba(255,255,255,0.18)">
          <circle cx="85" cy="128" r="15.2" />
          <circle cx="127" cy="128" r="15.2" />
          <path d="M 100.2 128 Q 106 125.5 111.8 128" fill="none" />
          <line x1="77" y1="120" x2="82" y2="125" stroke="rgba(255,255,255,0.55)" stroke-width="1.6" stroke-linecap="round" />
          <line x1="119" y1="120" x2="124" y2="125" stroke="rgba(255,255,255,0.55)" stroke-width="1.6" stroke-linecap="round" />
        </g>

        <g v-if="mood === 'happy' || mood === 'levelup'">
          <path d="M 96 140 Q 106 156 116 140 Z" fill="#E11D48" stroke="#2A140A" stroke-width="2.2" stroke-linejoin="round" />
          <path d="M 101 147 Q 106 144 111 147 Q 106 152 101 147 Z" fill="#FDA4AF" />
        </g>
        <g v-else-if="mood === 'eating'">
          <ellipse class="mg-chomp" cx="106" cy="144" rx="7" ry="6.2" fill="#E11D48" stroke="#2A140A" stroke-width="2.1" />
          <path class="mg-eating-fish" d="M 111 144 L 122 139 L 120 144 L 123 149 Z" fill="#F59E0B" stroke="#78350F" stroke-width="1.5" stroke-linejoin="round" />
        </g>
        <ellipse v-else-if="mood === 'thinking'" cx="106" cy="144" rx="4.2" ry="4.8" fill="#2A140A" />
        <g v-else-if="mood === 'hungry'">
          <path d="M 97 145 Q 101.5 141 106 145 Q 110.5 141 115 145" fill="none" stroke="#2A140A" stroke-width="2.4" stroke-linecap="round" />
          <path d="M 113 146 Q 115 151 112 152 Q 110 151 112 146 Z" fill="#7DD3FC" opacity="0.88" />
        </g>
        <path v-else-if="mood === 'puffed'" d="M 96 148 Q 106 139 116 148" fill="none" stroke="#2A140A" stroke-width="2.8" stroke-linecap="round" />
        <path v-else-if="mood === 'sleepy'" d="M 101 143 Q 106 147 111 143" fill="none" stroke="#2A140A" stroke-width="2.4" stroke-linecap="round" />
        <path v-else d="M 96 141 Q 101 147 106 142 Q 111 147 116 141" fill="none" stroke="#2A140A" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" />

        <ellipse v-if="mood === 'happy' || mood === 'levelup'" cx="50" cy="134" rx="12.5" ry="9.2" transform="rotate(-36 50 134)" fill="#9A6240" stroke="#3B1F10" stroke-width="2.4" />
        <ellipse v-else-if="mood === 'thinking'" cx="86" cy="154" rx="11.5" ry="8.5" transform="rotate(24 86 154)" fill="#AA6F4B" stroke="#3B1F10" stroke-width="2.4" />
        <ellipse v-else-if="mood === 'eating'" cx="78" cy="151" rx="11.5" ry="8.5" transform="rotate(-22 78 151)" fill="#AA6F4B" stroke="#3B1F10" stroke-width="2.4" />
        <ellipse v-else cx="55" cy="156" rx="12.5" ry="9.2" transform="rotate(18 55 156)" fill="#9A6240" stroke="#3B1F10" stroke-width="2.4" />

        <ellipse
          cx="155"
          cy="154"
          rx="12.5"
          ry="9.2"
          :transform="mood === 'happy' || mood === 'levelup' ? 'rotate(-30 155 144)' : 'rotate(-16 155 154)'"
          fill="#9A6240"
          stroke="#3B1F10"
          stroke-width="2.4"
        />
      </g>
    </svg>

    <svg v-for="fid in flyingFishes" :key="fid" viewBox="0 0 32 20" class="mg-flying-fish" aria-hidden="true">
      <path d="M25 10c-4-5.5-10-7.2-15.5-4.8L3 2v16l6.5-3.2C15 17.2 21 15.5 25 10Z" fill="#F59E0B" stroke="#78350F" stroke-width="1.6" stroke-linejoin="round" />
      <path d="M14 6.5 L12.5 13.5 M18 6.8 L16.8 13.2" stroke="#B45309" stroke-width="1.3" stroke-linecap="round" />
      <circle cx="20.5" cy="8.8" r="1.4" fill="#2D160B" />
    </svg>

    <span
      v-for="p in burstParticles"
      :key="p.id"
      class="mg-particle mono"
      :class="p.tone"
      :style="{ '--dx': p.dx + 'px', '--dy': p.dy + 'px' }"
    >
      {{ p.text }}
    </span>
  </button>
</template>

<style scoped>
.maoguai-wrap {
  position: relative;
  display: inline-grid;
  place-items: center;
  padding: 0;
  border: 0;
  background: transparent;
  cursor: pointer;
  user-select: none;
  -webkit-tap-highlight-color: transparent;
}
.maoguai-wrap:active {
  transform: none;
}
.maoguai-svg {
  width: 100%;
  height: 100%;
  overflow: visible;
}

.balloon-green .mg-balloon-orb { fill: url(#webBalloon-green); stroke: #14532D; }
.balloon-green .mg-balloon-knot { fill: #15803D; }
.balloon-cyan .mg-balloon-orb { fill: url(#webBalloon-cyan); stroke: #155E75; }
.balloon-cyan .mg-balloon-knot { fill: #0E7490; }
.balloon-blue .mg-balloon-orb { fill: url(#webBalloon-blue); stroke: #1E3A8A; }
.balloon-blue .mg-balloon-knot { fill: #1D4ED8; }
.balloon-purple .mg-balloon-orb { fill: url(#webBalloon-purple); stroke: #581C87; }
.balloon-purple .mg-balloon-knot { fill: #6B21A8; }
.balloon-orange .mg-balloon-orb { fill: url(#webBalloon-orange); stroke: #7C2D12; }
.balloon-orange .mg-balloon-knot { fill: #C2410C; }
.balloon-red .mg-balloon-orb { fill: url(#webBalloon-red); stroke: #7F1D1D; }
.balloon-red .mg-balloon-knot { fill: #B91C1C; }
.balloon-gold .mg-balloon-orb { fill: url(#webBalloon-gold); stroke: #78350F; }
.balloon-gold .mg-balloon-knot { fill: #B45309; }

.mg-body-group {
  transform-origin: 106px 200px;
  animation: mgBreathe 3.2s ease-in-out infinite;
}
.mood-happy .mg-body-group,
.mood-levelup .mg-body-group {
  animation: mgHop 0.7s cubic-bezier(0.34, 1.56, 0.64, 1) infinite;
}
.mood-eating .mg-body-group {
  animation: mgEatBounce 0.42s ease-in-out infinite;
}
.mood-sleepy .mg-body-group {
  animation: mgSleep 4.5s ease-in-out infinite;
}
.mood-shy .mg-body-group {
  animation: mgWiggle 0.55s ease-in-out infinite;
}
.mood-puffed .mg-body-group {
  animation: mgPuffed 0.36s ease-in-out infinite;
}
.bouncing .mg-body-group {
  animation: mgSquish 0.5s cubic-bezier(0.34, 1.56, 0.64, 1) !important;
}

.mg-balloon-group {
  transform-origin: 148px 156px;
  animation: mgBalloonSway 3.8s ease-in-out infinite;
}
.mood-happy .mg-balloon-group,
.mood-levelup .mg-balloon-group {
  animation: mgBalloonSway 1.8s ease-in-out infinite;
}
.mg-ahoge {
  transform-origin: 106px 86px;
  animation: mgAhoge 4.2s ease-in-out infinite;
}
.mg-cape {
  transform-origin: 106px 132px;
  animation: mgCapeSway 3.2s ease-in-out infinite;
}
.mg-crown {
  transform-origin: 106px 76px;
  animation: mgCrownFloat 2.8s ease-in-out infinite;
}
.mg-royal-halo {
  transform-origin: 106px 144px;
  animation: mgHaloSpin 26s linear infinite;
}
.mg-eye-blink {
  transform-origin: center 127px;
  animation: mgBlink 4.6s infinite;
}
.mg-chomp {
  transform-origin: 106px 144px;
  animation: mgChomp 0.28s ease-in-out infinite;
}
.mg-eating-fish {
  transform-origin: 111px 144px;
  animation: mgFishWiggle 0.28s ease-in-out infinite;
}
.mg-zzz {
  animation: mgZzz 2.6s ease-in-out infinite;
}
.mg-shadow {
  transform-origin: 106px 212px;
  animation: mgShadow 3.2s ease-in-out infinite;
}

.mg-shockwave {
  position: absolute;
  left: 50%;
  top: 50%;
  width: 24px;
  height: 24px;
  border-radius: 999px;
  border: 3px solid #f59e0b;
  box-shadow: 0 0 22px rgba(245, 158, 11, 0.65);
  pointer-events: none;
  animation: shockwave 0.9s cubic-bezier(0.16, 1, 0.3, 1) forwards;
}

.mg-flying-fish {
  position: absolute;
  left: 50%;
  bottom: 8px;
  width: 28px;
  height: 18px;
  pointer-events: none;
  z-index: 10;
  filter: drop-shadow(0 3px 6px rgba(245, 158, 11, 0.5));
  animation: tossFish 0.52s cubic-bezier(0.22, 0.85, 0.36, 1) forwards;
}

.mg-particle {
  position: absolute;
  left: 50%;
  top: 28%;
  font-size: 13px;
  font-weight: 800;
  color: #16a34a;
  pointer-events: none;
  animation: mgParticlePop 0.88s cubic-bezier(0.16, 1, 0.3, 1) forwards;
}
.mg-particle.gold {
  color: #d97706;
}

@keyframes tossFish {
  0% { opacity: 0; transform: translate(-50%, 14px) scale(0.6) rotate(-25deg); }
  28% { opacity: 1; transform: translate(-34%, -32px) scale(1.1) rotate(12deg); }
  80% { opacity: 1; transform: translate(-52%, -64px) scale(0.9) rotate(26deg); }
  100% { opacity: 0; transform: translate(-54%, -54px) scale(0.25) rotate(40deg); }
}
@keyframes shockwave {
  0% { opacity: 0.95; transform: translate(-50%, -50%) scale(0.5); }
  100% { opacity: 0; transform: translate(-50%, -50%) scale(7.5); }
}
@keyframes mgBreathe {
  0%, 100% { transform: scale(1, 1) translateY(0); }
  50% { transform: scale(1.024, 0.976) translateY(1.5px); }
}
@keyframes mgHop {
  0%, 100% { transform: translateY(0) scale(1.03, 0.96); }
  45% { transform: translateY(-13px) scale(0.97, 1.05); }
}
@keyframes mgEatBounce {
  0%, 100% { transform: scale(1.03, 0.96) translateY(1px); }
  50% { transform: scale(0.98, 1.03) translateY(-3px); }
}
@keyframes mgSleep {
  0%, 100% { transform: scale(1.03, 0.95) translateY(3px); }
  50% { transform: scale(1.06, 0.92) translateY(5px); }
}
@keyframes mgWiggle {
  0%, 100% { transform: rotate(-2.4deg) scale(1.02, 0.98); }
  50% { transform: rotate(2.4deg) scale(0.98, 1.02); }
}
@keyframes mgPuffed {
  0%, 100% { transform: scale(1.08, 1.05) translateX(-1.8px); }
  50% { transform: scale(1.11, 1.03) translateX(1.8px); }
}
@keyframes mgSquish {
  0% { transform: scale(1, 1); }
  25% { transform: scale(1.14, 0.84) translateY(5px); }
  55% { transform: scale(0.93, 1.1) translateY(-10px); }
  80% { transform: scale(1.04, 0.97) translateY(1px); }
  100% { transform: scale(1, 1); }
}
@keyframes mgBalloonSway {
  0%, 100% { transform: rotate(-4deg) translateY(0); }
  50% { transform: rotate(5deg) translateY(-4px); }
}
@keyframes mgAhoge {
  0%, 88%, 100% { transform: rotate(0deg); }
  92% { transform: rotate(-10deg); }
  96% { transform: rotate(7deg); }
}
@keyframes mgCapeSway {
  0%, 100% { transform: rotate(-1.6deg) scaleX(1); }
  50% { transform: rotate(1.8deg) scaleX(1.02); }
}
@keyframes mgCrownFloat {
  0%, 100% { transform: translateY(0) rotate(-3deg); }
  50% { transform: translateY(-2.5px) rotate(2deg); }
}
@keyframes mgHaloSpin {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}
@keyframes mgBlink {
  0%, 92%, 100% { transform: scaleY(1); }
  95% { transform: scaleY(0.08); }
}
@keyframes mgChomp {
  0%, 100% { transform: scaleY(0.42); }
  50% { transform: scaleY(1.08); }
}
@keyframes mgFishWiggle {
  0%, 100% { transform: rotate(-8deg); }
  50% { transform: rotate(10deg); }
}
@keyframes mgZzz {
  0%, 100% { opacity: 0.35; transform: translate(0, 0); }
  50% { opacity: 0.95; transform: translate(4px, -6px); }
}
@keyframes mgShadow {
  0%, 100% { transform: scaleX(1); opacity: 0.9; }
  50% { transform: scaleX(1.04); opacity: 1; }
}
@keyframes mgParticlePop {
  0% { opacity: 1; transform: translate(-50%, 0) scale(0.7); }
  100% { opacity: 0; transform: translate(calc(-50% + var(--dx)), var(--dy)) scale(1.22); }
}
</style>

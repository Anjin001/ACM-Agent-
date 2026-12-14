<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'

export type PetMood = 'idle' | 'happy' | 'thinking' | 'sleepy' | 'shy' | 'puffed'

const props = withDefaults(
  defineProps<{
    mood?: PetMood
    size?: number
    trackPointer?: boolean
    pokeKey?: number
  }>(),
  {
    mood: 'idle',
    size: 148,
    trackPointer: true,
    pokeKey: 0,
  },
)

const emit = defineEmits<{
  poke: []
}>()

const rootRef = ref<HTMLElement | null>(null)
const lookX = ref(0)
const lookY = ref(0)
const bouncing = ref(false)
const burstParticles = ref<{ id: number; text: string; dx: number; dy: number }[]>([])
let bounceTimer: ReturnType<typeof setTimeout>
let particleSeq = 0

function triggerBounce(particleText = '✦') {
  bouncing.value = false
  requestAnimationFrame(() => {
    bouncing.value = true
    clearTimeout(bounceTimer)
    bounceTimer = setTimeout(() => {
      bouncing.value = false
    }, 520)
  })
  const id = ++particleSeq
  const dx = (Math.random() - 0.5) * 44
  const dy = -26 - Math.random() * 20
  burstParticles.value.push({ id, text: particleText, dx, dy })
  setTimeout(() => {
    burstParticles.value = burstParticles.value.filter((p) => p.id !== id)
  }, 850)
}

watch(
  () => props.pokeKey,
  (val, oldVal) => {
    if (val !== oldVal) triggerBounce(props.mood === 'happy' ? 'AC!' : '♥')
  },
)

function onClickMascot() {
  triggerBounce(props.mood === 'happy' ? 'AC!' : '♪')
  emit('poke')
}

function handlePointerMove(event: PointerEvent) {
  if (!props.trackPointer || !rootRef.value || props.mood === 'sleepy' || props.mood === 'puffed') {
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

const eyeTransform = computed(
  () => `translate(${lookX.value.toFixed(2)}px, ${lookY.value.toFixed(2)}px)`,
)

onMounted(() => {
  if (props.trackPointer) {
    window.addEventListener('pointermove', handlePointerMove, { passive: true })
  }
})
onUnmounted(() => {
  window.removeEventListener('pointermove', handlePointerMove)
  clearTimeout(bounceTimer)
})
</script>

<template>
  <button
    ref="rootRef"
    type="button"
    class="maoguai-wrap"
    :class="['mood-' + mood, { bouncing }]"
    :style="{ width: size + 'px', height: size + 'px' }"
    aria-label="戳一戳毛怪桌宠"
    @click="onClickMascot"
  >
    <svg viewBox="0 0 220 220" class="maoguai-svg" xmlns="http://www.w3.org/2000/svg">
      <defs>
        <!-- Warm chestnut fur gradient -->
        <radialGradient id="mgFur" cx="42%" cy="32%" r="65%">
          <stop offset="0%" stop-color="#B07A56" />
          <stop offset="58%" stop-color="#8A5739" />
          <stop offset="100%" stop-color="#6B3F27" />
        </radialGradient>
        <!-- Soft cream belly -->
        <radialGradient id="mgBelly" cx="50%" cy="40%" r="60%">
          <stop offset="0%" stop-color="#F7E6D4" />
          <stop offset="100%" stop-color="#E4C6A8" />
        </radialGradient>
        <!-- Glossy emerald AC balloon -->
        <radialGradient id="acBalloon" cx="35%" cy="28%" r="70%">
          <stop offset="0%" stop-color="#86EFAC" />
          <stop offset="38%" stop-color="#22C55E" />
          <stop offset="100%" stop-color="#15803D" />
        </radialGradient>
        <!-- Eye amber-crimson iris -->
        <linearGradient id="mgIris" x1="0%" y1="0%" x2="0%" y2="100%">
          <stop offset="0%" stop-color="#9A3412" />
          <stop offset="55%" stop-color="#EA580C" />
          <stop offset="100%" stop-color="#FBBF24" />
        </linearGradient>
        <filter id="acGlow" x="-30%" y="-30%" width="160%" height="160%">
          <feDropShadow dx="0" dy="3" stdDeviation="4" flood-color="#22C55E" flood-opacity="0.32" />
        </filter>
      </defs>

      <!-- Soft ground shadow -->
      <ellipse cx="96" cy="196" rx="46" ry="9" fill="rgba(17, 24, 39, 0.1)" class="mg-shadow" />

      <!-- Floating AC Balloon Assembly (Independent gentle pendulum sway) -->
      <g class="mg-balloon-group">
        <!-- Curved balloon string down to right paw -->
        <path
          d="M 164 82 Q 158 112 146 132 T 136 146"
          fill="none"
          stroke="#9CA3AF"
          stroke-width="2"
          stroke-linecap="round"
        />
        <!-- Balloon knot -->
        <polygon points="164,81 159,88 169,88" fill="#15803D" />
        <!-- Glossy Emerald AC Balloon -->
        <g :filter="mood === 'happy' ? 'url(#acGlow)' : undefined">
          <ellipse cx="164" cy="52" rx="28" ry="32" fill="url(#acBalloon)" stroke="#14532D" stroke-width="2.2" />
          <!-- Specular highlight -->
          <ellipse cx="152" cy="39" rx="6" ry="11" transform="rotate(-22 152 39)" fill="rgba(255,255,255,0.45)" />
          <circle cx="147" cy="52" r="2.2" fill="rgba(255,255,255,0.5)" />
          <!-- Crisp AC Badge Text -->
          <text
            x="164"
            y="59"
            text-anchor="middle"
            font-family="'JetBrains Mono', 'Segoe UI', sans-serif"
            font-weight="800"
            font-size="20"
            letter-spacing="0.5"
            fill="#FFFFFF"
          >
            AC
          </text>
        </g>
        <!-- Celebration sparkles around balloon when happy -->
        <g v-if="mood === 'happy'" class="mg-sparkles">
          <path d="M 196 24 L 199 31 L 206 34 L 199 37 L 196 44 L 193 37 L 186 34 L 193 31 Z" fill="#F59E0B" />
          <path d="M 130 22 L 132 27 L 137 29 L 132 31 L 130 36 L 128 31 L 123 29 L 128 27 Z" fill="#22C55E" />
        </g>
      </g>

      <!-- MaoGuai Body Group (Breathing / Hopping / Squish physics) -->
      <g class="mg-body-group">
        <!-- Stubby little feet -->
        <ellipse cx="75" cy="187" rx="14" ry="9" fill="#6B3F27" stroke="#3F2212" stroke-width="2.4" />
        <ellipse cx="117" cy="187" rx="14" ry="9" fill="#6B3F27" stroke="#3F2212" stroke-width="2.4" />

        <!-- Fluffy Chestnut Furball Silhouette (Organic plump cloud-like tufts) -->
        <path
          d="M 96 76
             C 113 76, 128 82, 137 93
             C 146 96, 151 107, 148 118
             C 154 128, 154 144, 147 156
             C 145 170, 134 182, 118 186
             C 104 190, 88 190, 74 186
             C 58 182, 47 170, 45 156
             C 38 144, 38 128, 44 118
             C 41 107, 46 96, 55 93
             C 64 82, 79 76, 96 76 Z"
          fill="url(#mgFur)"
          stroke="#3F2212"
          stroke-width="2.6"
          stroke-linejoin="round"
        />

        <!-- Signature Bouncy Ahoge / Hair Tuft on Top -->
        <g class="mg-ahoge">
          <path
            d="M 91 77 C 86 58, 102 47, 113 57 C 105 58, 100 66, 101 77 Z"
            fill="#8A5739"
            stroke="#3F2212"
            stroke-width="2.4"
            stroke-linejoin="round"
          />
          <path
            d="M 85 78 C 76 66, 81 56, 89 63 C 87 68, 88 73, 91 77"
            fill="#9E6846"
            stroke="#3F2212"
            stroke-width="2.2"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </g>

        <!-- Cozy Cream Belly Patch -->
        <ellipse cx="96" cy="158" rx="31" ry="22" fill="url(#mgBelly)" />
        <!-- Tiny playful vertical fluff mark (nod to the classic fan joke, subtle & cute) -->
        <path d="M 96 146 Q 94 154 96 162" stroke="#C79F7A" stroke-width="1.8" stroke-linecap="round" fill="none" opacity="0.7" />

        <!-- Subtle cheek fur highlights -->
        <ellipse
          cx="64"
          cy="133"
          rx="9"
          ry="5.2"
          :fill="mood === 'shy' ? '#FB7185' : mood === 'puffed' ? '#EF4444' : '#FB923C'"
          :opacity="mood === 'shy' ? 0.85 : mood === 'puffed' ? 0.65 : 0.42"
        />
        <ellipse
          cx="128"
          cy="133"
          rx="9"
          ry="5.2"
          :fill="mood === 'shy' ? '#FB7185' : mood === 'puffed' ? '#EF4444' : '#FB923C'"
          :opacity="mood === 'shy' ? 0.85 : mood === 'puffed' ? 0.65 : 0.42"
        />

        <g v-if="mood === 'puffed'">
          <path d="M 136 86 L 143 92 M 143 86 L 136 92" stroke="#EF4444" stroke-width="3" stroke-linecap="round" />
          <path d="M 129 80 Q 134 86 128 90 M 145 81 Q 140 86 146 91" fill="none" stroke="#EF4444" stroke-width="2.2" stroke-linecap="round" />
        </g>

        <!-- EYES BY MOOD -->
        <g v-if="mood === 'happy'" class="mg-eyes-happy">
          <!-- Joyful ^ ^ curved eyes -->
          <path d="M 66 122 Q 76 110 86 122" fill="none" stroke="#2D160B" stroke-width="3.4" stroke-linecap="round" />
          <path d="M 106 122 Q 116 110 126 122" fill="none" stroke="#2D160B" stroke-width="3.4" stroke-linecap="round" />
        </g>

        <g v-else-if="mood === 'puffed'" class="mg-eyes-puffed">
          <path d="M 66 114 L 84 121 L 66 127" fill="none" stroke="#2D160B" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round" />
          <path d="M 126 114 L 108 121 L 126 127" fill="none" stroke="#2D160B" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round" />
        </g>

        <g v-else-if="mood === 'sleepy'" class="mg-eyes-sleepy">
          <!-- Cozy closed curved eyes -->
          <path d="M 66 121 Q 76 128 86 121" fill="none" stroke="#2D160B" stroke-width="3" stroke-linecap="round" />
          <path d="M 106 121 Q 116 128 126 121" fill="none" stroke="#2D160B" stroke-width="3" stroke-linecap="round" />
          <!-- Floating Zzz -->
          <g class="mg-zzz" fill="#64748B" font-family="'JetBrains Mono', sans-serif" font-weight="700">
            <text x="128" y="95" font-size="11">z</text>
            <text x="137" y="84" font-size="14">Z</text>
          </g>
        </g>

        <g v-else class="mg-eyes-open">
          <!-- Left Eye -->
          <g class="mg-eye-blink">
            <ellipse cx="76" cy="119" rx="10.5" ry="11.5" fill="#2D160B" />
            <g :style="{ transform: eyeTransform }">
              <ellipse cx="76" cy="121" rx="7.2" ry="7.8" fill="url(#mgIris)" />
              <circle cx="76" cy="119" r="4.2" fill="#2D160B" />
              <circle cx="72.5" cy="114.5" r="3" fill="#FFFFFF" />
              <circle cx="79.5" cy="123" r="1.4" fill="#FFFFFF" />
            </g>
          </g>
          <!-- Right Eye -->
          <g class="mg-eye-blink">
            <ellipse cx="116" cy="119" rx="10.5" ry="11.5" fill="#2D160B" />
            <g :style="{ transform: eyeTransform }">
              <ellipse cx="116" cy="121" rx="7.2" ry="7.8" fill="url(#mgIris)" />
              <circle cx="116" cy="119" r="4.2" fill="#2D160B" />
              <circle cx="112.5" cy="114.5" r="3" fill="#FFFFFF" />
              <circle cx="119.5" cy="123" r="1.4" fill="#FFFFFF" />
            </g>
          </g>

          <!-- Cute Round Coder Glasses when Thinking -->
          <g v-if="mood === 'thinking'" stroke="#1F2937" stroke-width="2.2" fill="rgba(255,255,255,0.22)">
            <circle cx="76" cy="120" r="14.5" />
            <circle cx="116" cy="120" r="14.5" />
            <line x1="90.5" y1="120" x2="101.5" y2="120" />
          </g>
        </g>

        <!-- MOUTH BY MOOD -->
        <path
          v-if="mood === 'happy'"
          d="M 87 132 Q 96 146 105 132 Z"
          fill="#EF4444"
          stroke="#2D160B"
          stroke-width="2.2"
          stroke-linejoin="round"
        />
        <ellipse
          v-else-if="mood === 'thinking'"
          cx="96"
          cy="136"
          rx="4"
          ry="4.5"
          fill="#2D160B"
        />
        <path
          v-else-if="mood === 'puffed'"
          d="M 86 139 Q 96 130 106 139"
          fill="none"
          stroke="#2D160B"
          stroke-width="2.8"
          stroke-linecap="round"
        />
        <path
          v-else-if="mood === 'sleepy'"
          d="M 91 134 Q 96 138 101 134"
          fill="none"
          stroke="#2D160B"
          stroke-width="2.4"
          stroke-linecap="round"
        />
        <path
          v-else
          d="M 86 132 Q 91 138 96 133 Q 101 138 106 132"
          fill="none"
          stroke="#2D160B"
          stroke-width="2.4"
          stroke-linecap="round"
          stroke-linejoin="round"
        />

        <!-- Stubby Cute Paws -->
        <!-- Left Paw -->
        <ellipse
          v-if="mood === 'happy'"
          cx="44"
          cy="126"
          rx="12"
          ry="9"
          transform="rotate(-35 44 126)"
          fill="#8A5739"
          stroke="#3F2212"
          stroke-width="2.4"
        />
        <ellipse
          v-else-if="mood === 'thinking'"
          cx="78"
          cy="144"
          rx="11"
          ry="8.5"
          transform="rotate(24 78 144)"
          fill="#9E6846"
          stroke="#3F2212"
          stroke-width="2.4"
        />
        <ellipse
          v-else
          cx="49"
          cy="146"
          rx="12"
          ry="9"
          transform="rotate(18 49 146)"
          fill="#8A5739"
          stroke="#3F2212"
          stroke-width="2.4"
        />

        <!-- Right Paw (Holding Balloon String) -->
        <ellipse
          cx="141"
          cy="144"
          rx="12"
          ry="9"
          :transform="mood === 'happy' ? 'rotate(-30 141 134)' : 'rotate(-16 141 144)'"
          fill="#8A5739"
          stroke="#3F2212"
          stroke-width="2.4"
        />
      </g>
    </svg>

    <!-- Floating Poke / Celebrate Particles -->
    <span
      v-for="p in burstParticles"
      :key="p.id"
      class="mg-particle mono"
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

/* Organic idle breathing */
.mg-body-group {
  transform-origin: 96px 186px;
  animation: mgBreathe 3.2s ease-in-out infinite;
}
.mood-happy .mg-body-group {
  animation: mgHop 0.72s cubic-bezier(0.34, 1.56, 0.64, 1) infinite;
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

/* Balloon independent sway */
.mg-balloon-group {
  transform-origin: 136px 146px;
  animation: mgBalloonSway 3.8s ease-in-out infinite;
}
.mood-happy .mg-balloon-group {
  animation: mgBalloonSway 1.8s ease-in-out infinite;
}

/* Ahoge subtle wiggle */
.mg-ahoge {
  transform-origin: 96px 77px;
  animation: mgAhoge 4.2s ease-in-out infinite;
}

/* Natural eye blink */
.mg-eye-blink {
  transform-origin: center 119px;
  animation: mgBlink 4.6s infinite;
}

/* Floating Zzz */
.mg-zzz {
  animation: mgZzz 2.6s ease-in-out infinite;
}

/* Shadow pulse */
.mg-shadow {
  transform-origin: 96px 196px;
  animation: mgShadow 3.2s ease-in-out infinite;
}
.mood-happy .mg-shadow {
  animation: mgShadowHop 0.72s ease-in-out infinite;
}

/* Burst particles */
.mg-particle {
  position: absolute;
  left: 50%;
  top: 28%;
  font-size: 13px;
  font-weight: 800;
  color: #16a34a;
  pointer-events: none;
  animation: mgParticlePop 0.85s cubic-bezier(0.16, 1, 0.3, 1) forwards;
}

@keyframes mgBreathe {
  0%, 100% { transform: scale(1, 1) translateY(0); }
  50% { transform: scale(1.025, 0.975) translateY(1.5px); }
}
@keyframes mgHop {
  0%, 100% { transform: translateY(0) scale(1.03, 0.96); }
  45% { transform: translateY(-13px) scale(0.97, 1.05); }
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
  0%, 100% { transform: scale(1.09, 1.05) translateX(-1.8px); }
  50% { transform: scale(1.12, 1.03) translateX(1.8px); }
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
@keyframes mgBlink {
  0%, 92%, 100% { transform: scaleY(1); }
  95% { transform: scaleY(0.08); }
}
@keyframes mgZzz {
  0%, 100% { opacity: 0.35; transform: translate(0, 0); }
  50% { opacity: 0.95; transform: translate(4px, -6px); }
}
@keyframes mgShadow {
  0%, 100% { transform: scaleX(1); opacity: 0.9; }
  50% { transform: scaleX(1.04); opacity: 1; }
}
@keyframes mgShadowHop {
  0%, 100% { transform: scaleX(1.05); opacity: 0.95; }
  45% { transform: scaleX(0.75); opacity: 0.45; }
}
@keyframes mgParticlePop {
  0% { opacity: 1; transform: translate(-50%, 0) scale(0.7); }
  100% { opacity: 0; transform: translate(calc(-50% + var(--dx)), var(--dy)) scale(1.2); }
}
</style>

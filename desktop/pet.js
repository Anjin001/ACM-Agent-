const bridge = window.maoguaiPet

const mascotZone = document.getElementById('mascot-zone')
const miniPanel = document.getElementById('mini-panel')
const speechBubble = document.getElementById('speech-bubble')
const speechText = document.getElementById('speech-text')
const speechActions = document.getElementById('speech-actions')
const todayListEl = document.getElementById('today-list')
const upsolvingListEl = document.getElementById('upsolving-list')
const upsolveCountEl = document.getElementById('upsolve-count')
const mpStatusEl = document.getElementById('mp-status')
const askForm = document.getElementById('ask-form')
const askInput = document.getElementById('ask-input')
const askAnswer = document.getElementById('ask-answer')
const petDock = document.querySelector('.pet-dock')
const idePill = document.getElementById('ide-submit-pill')
const idePillBadge = document.getElementById('ide-pill-badge')
const idePillCode = document.getElementById('ide-pill-code')
const idePillMeta = document.getElementById('ide-pill-meta')
const ideSubmitBtn = document.getElementById('ide-submit-btn')
const ideSubmitLabel = document.getElementById('ide-submit-label')

const levelupRing = document.getElementById('levelup-ring')
const balloonBadgeText = document.getElementById('balloon-badge-text')
const mpLvPill = document.getElementById('mp-lv-pill')
const mpStageName = document.getElementById('mp-stage-name')
const mpExpText = document.getElementById('mp-exp-text')
const mpExpFill = document.getElementById('mp-exp-fill')
const mpQuickFeed = document.getElementById('mp-quick-feed')
const mpFishCount = document.getElementById('mp-fish-count')
const hudLv = document.getElementById('hud-lv')
const hudFishCount = document.getElementById('hud-fish-count')
const hudExpFill = document.getElementById('hud-exp-fill')
const dockFishBadge = document.getElementById('dock-fish-badge')
const petMicroHud = document.getElementById('pet-micro-hud')
const petNextEvo = document.getElementById('pet-next-evo')
const petStagesGrid = document.getElementById('pet-stages-grid')
const petBalloonLabel = document.getElementById('pet-balloon-label')
const petBalloonRow = document.getElementById('pet-balloon-row')
const petTotalStat = document.getElementById('pet-total-stat')
const petLogsList = document.getElementById('pet-logs-list')

const STAGE_ICONS = ['🐾', '🤓', '🦸', '👑']

let currentState = null
let petState = null
let upsolving = []
let profileModel = null
let activeIdeContext = null
let submittingNow = false
let feedingNow = false
let retryFeed = null
let accountEpoch = 0
let refreshId = 0
const foodButtons = document.querySelectorAll('#pet-bag [data-food]')
for (const button of foodButtons) {
  button.addEventListener('click', () => void feedTreat(button.dataset.food))
}
function updateFoodButtons() {
  const stock = { fish: petState?.fish, snack: petState?.snacks, star: petState?.stars }
  for (const button of foodButtons) {
    const amount = stock[button.dataset.food] || 0
    button.querySelector('b').textContent = String(amount)
    button.disabled = feedingNow || !amount
  }
  mpQuickFeed.disabled = feedingNow || !stock.fish
}
function resetAccount() {
  accountEpoch++
  refreshId++
  retryFeed = null
  feedingNow = false
  currentState = null
  profileModel = null
  upsolving = []
  askInput.value = ''
  askAnswer.textContent = ''
  speechText.textContent = ''
  speechActions.replaceChildren()
  speechBubble.classList.add('hidden')
  clearTimeout(bubbleTimer)
  todayListEl.replaceChildren()
  upsolvingListEl.replaceChildren()
  renderIdePill(null)
  applyPetState({})
  mpStatusEl.textContent = '正在切换训练空间…'
}
let activeTab = 'today'
let panelOpen = false
let bubbleTimer = null
let moodTimer = null
let dragging = false
let pointerDown = false
let downX = 0
let downY = 0
let pokeIdx = 0
let rapidPokes = []

const pokeQuotes = [
  '别光戳我，赶紧过一道题给毛怪赚小鱼干呀！',
  '毛怪提醒：数组开够了吗？long long 开了吗？多测清空了吗？',
  '卡壳了可以按 Alt+Space 呼出全局指令岛，或者右键找我！',
  '摸头一次 +10% 灵感！祝你下一发直接 AC！',
]

const shyQuotes = [
  '诶呀别一直戳肚子啦，毛怪怕痒～',
  '再戳我就要把你的二分边界藏起来啦（害羞）！',
]

const puffedQuotes = [
  '哼！再戳毛要炸成蒲公英啦！快去写题或者投喂小鱼干哄我！',
  '炸毛警告！手速这么快不如去敲一发快速幂呀！',
]

/* ==================== Click-Through Hit Testing ==================== */
let ignoringMouse = true
function updateMouseIgnore(event) {
  if (dragging) {
    if (ignoringMouse) {
      ignoringMouse = false
      bridge.setIgnoreMouse(false)
    }
    return
  }
  const el = document.elementFromPoint(event.clientX, event.clientY)
  const overInteractive = !!(el && el.closest('.interactive'))
  if (overInteractive && ignoringMouse) {
    ignoringMouse = false
    bridge.setIgnoreMouse(false)
  } else if (!overInteractive && !ignoringMouse) {
    ignoringMouse = true
    bridge.setIgnoreMouse(true)
  }
}
window.addEventListener('mousemove', updateMouseIgnore, { passive: true })

/* ==================== Mood Chain, Fish Toss & Celebration FX ==================== */
const ALL_MOODS = [
  'mood-idle',
  'mood-happy',
  'mood-thinking',
  'mood-sleepy',
  'mood-shy',
  'mood-puffed',
  'mood-eating',
  'mood-hungry',
  'mood-levelup',
]

function setMood(mood, resetMs = 0) {
  mascotZone.classList.remove(...ALL_MOODS)
  mascotZone.classList.add('mood-' + mood)
  clearTimeout(moodTimer)
  if (resetMs > 0) {
    moodTimer = setTimeout(() => {
      moodTimer = null
      applyAutoMood()
    }, resetMs)
  }
}

function applyAutoMood() {
  const days = profileModel?.activityHeatmap || []
  const latest = days.length ? days[days.length - 1] : null
  const todayActions = latest ? latest.cfAccepted + latest.reviews : 0
  if (todayActions > 0) {
    setMood('idle')
    return
  }
  const hour = new Date().getHours()
  if (hour >= 23 || hour < 5) {
    setMood('sleepy')
  } else if (upsolving.length >= 3) {
    setMood('thinking')
  } else if (petState && petState.fish > 0 && petState.energy < 60) {
    setMood('hungry')
  } else {
    setMood('idle')
  }
}

function showBubble(text, ms = 5400, actions = []) {
  if (!text) return
  speechText.textContent = text
  speechActions.innerHTML = ''
  if (Array.isArray(actions) && actions.length) {
    speechActions.classList.remove('hidden')
    actions.forEach((act) => {
      const btn = document.createElement('button')
      btn.type = 'button'
      btn.className = 'speech-act-btn' + (act.variant ? ' ' + act.variant : act.accent ? ' accent' : '')
      btn.textContent = act.label
      btn.addEventListener('click', (e) => {
        e.stopPropagation()
        speechBubble.classList.add('hidden')
        act.onClick()
      })
      speechActions.appendChild(btn)
    })
  } else {
    speechActions.classList.add('hidden')
  }
  speechBubble.classList.remove('hidden')
  clearTimeout(bubbleTimer)
  if (ms > 0) {
    bubbleTimer = setTimeout(() => {
      speechBubble.classList.add('hidden')
    }, ms)
  }
}

function bounceAndSpark(label = 'AC!', burstCount = 1, tone = '') {
  mascotZone.classList.remove('bouncing')
  void mascotZone.offsetWidth
  mascotZone.classList.add('bouncing')
  setTimeout(() => mascotZone.classList.remove('bouncing'), 520)

  const symbols =
    burstCount > 1
      ? tone === 'gold'
        ? ['✦', '+20 EXP', '★', '♥', '✦', 'Lv UP!']
        : ['🎈AC', '✦', 'AC!', '★', '🎈']
      : [label]
  for (let i = 0; i < burstCount; i++) {
    const span = document.createElement('span')
    span.className = 'burst-particle mono' + (tone ? ' ' + tone : '')
    span.textContent = i === 0 && label ? label : symbols[i % symbols.length]
    span.style.setProperty('--dx', `${Math.round((Math.random() - 0.5) * 96)}px`)
    span.style.setProperty('--dy', `${Math.round(-40 - Math.random() * 52)}px`)
    span.style.animationDelay = `${i * 65}ms`
    mascotZone.appendChild(span)
    setTimeout(() => span.remove(), 1120)
  }
}

function launchFlyingFood(item) {
  const svgNS = 'http://www.w3.org/2000/svg'
  const svg = document.createElementNS(svgNS, 'svg')
  svg.setAttribute('viewBox', '0 0 32 20')
  svg.classList.add('flying-fish')
  svg.innerHTML = `
    <path d="M25 10c-4-5.5-10-7.2-15.5-4.8L3 2v16l6.5-3.2C15 17.2 21 15.5 25 10Z" fill="#F59E0B" stroke="#78350F" stroke-width="1.6" stroke-linejoin="round"/>
    <path d="M14 6.5 L12.5 13.5 M18 6.8 L16.8 13.2" stroke="#B45309" stroke-width="1.3" stroke-linecap="round"/>
    <circle cx="20.5" cy="8.8" r="1.4" fill="#2D160B"/>
  `
  if (item !== 'fish') {
    const glyph = document.createElementNS(svgNS, 'text')
    glyph.textContent = item === 'snack' ? '🍪' : '⭐'
    glyph.setAttribute('x', '5')
    glyph.setAttribute('y', '16')
    svg.replaceChildren(glyph)
  }
  mascotZone.appendChild(svg)
  setTimeout(() => svg.remove(), 580)
}

function triggerLevelupShockwave() {
  if (!levelupRing) return
  levelupRing.classList.remove('active')
  void levelupRing.offsetWidth
  levelupRing.classList.add('active')
  setTimeout(() => levelupRing.classList.remove('active'), 950)
}

function celebrateAc(text, fishEarned = 0) {
  setMood('happy', 6200)
  bounceAndSpark(fishEarned > 0 ? `+${fishEarned} 🐟` : 'AC!', 6, fishEarned > 0 ? 'gold' : '')
  const actions =
    fishEarned > 0 || (petState && petState.fish > 0)
      ? [{ label: '🐟 立刻投喂毛怪', variant: 'fish', onClick: () => void feedTreat() }]
      : []
  showBubble(text || '漂亮！又攻克一题，毛怪为你放飞 AC 气球！', 7200, actions)
}

/* ==================== Pet Growth Rendering ==================== */
function applyPetState(pet) {
  if (!pet) return
  petState = pet
  updateFoodButtons()

  mascotZone.classList.remove('stage-1', 'stage-2', 'stage-3', 'stage-4')
  const stage = Math.max(1, Math.min(4, Number(pet.stage || 1)))
  mascotZone.classList.add('stage-' + stage)

  const allBalloons = ['green', 'cyan', 'blue', 'purple', 'orange', 'red', 'gold']
  allBalloons.forEach((c) => mascotZone.classList.remove('balloon-' + c))
  const activeBalloon = allBalloons.includes(pet.balloonColor) ? pet.balloonColor : 'green'
  mascotZone.classList.add('balloon-' + activeBalloon)
  if (balloonBadgeText) {
    balloonBadgeText.textContent = activeBalloon === 'gold' ? '★AC' : 'AC'
    balloonBadgeText.setAttribute('font-size', activeBalloon === 'gold' ? '16.5' : '20')
  }

  const pct = Math.max(0, Math.min(100, Math.round((pet.progress || 0) * 100)))
  const fish = Number(pet.fish || 0)
  const lv = Number(pet.level || 1)

  hudLv.textContent = `Lv.${lv}`
  hudFishCount.textContent = String(fish)
  hudExpFill.style.width = `${pct}%`
  dockFishBadge.textContent = String(fish)

  mpLvPill.textContent = `Lv.${lv}`
  mpStageName.textContent = pet.stageName || '奶团毛怪'
  mpExpText.textContent = `${pet.levelExp ?? 0}/${pet.nextLevelExp ?? 40}`
  mpExpFill.style.width = `${pct}%`
  mpFishCount.textContent = String(fish)
  mpQuickFeed.classList.toggle('empty', fish <= 0)

  petNextEvo.textContent = pet.nextStageLevel ? `Lv.${pet.nextStageLevel} 进化下一形态` : '已达最高形态 👑'
  petTotalStat.textContent = '累计 ' + (pet.exp ?? 0) + ' 经验'

  renderPetStages(pet)
  renderBalloonSkins(pet)
  renderPetLogs(pet)
}

function renderPetStages(pet) {
  const stages = Array.isArray(pet.stages) ? pet.stages : []
  petStagesGrid.innerHTML = ''
  stages.forEach((st) => {
    const node = document.createElement('div')
    node.className = 'stage-node' + (st.unlocked ? ' unlocked' : '') + (st.stage === pet.stage ? ' current' : '')
    node.title = `${st.name}（Lv.${st.minLevel}+）：${st.subtitle}`
    node.innerHTML = `
      <span class="stage-node-icon">${STAGE_ICONS[st.stage - 1] || '🐾'}</span>
      <span class="stage-node-name">${st.name}</span>
      <span class="stage-node-lv mono">Lv.${st.minLevel}+</span>
    `
    petStagesGrid.appendChild(node)
  })
}

function renderBalloonSkins(pet) {
  const skins = Array.isArray(pet.balloonSkins) ? pet.balloonSkins : []
  petBalloonRow.innerHTML = ''
  const active = skins.find((s) => s.id === pet.balloonColor)
  petBalloonLabel.textContent = active ? `${active.name} · ${active.rankLabel}` : '经典 AC 绿'

  skins.forEach((skin) => {
    const btn = document.createElement('button')
    btn.type = 'button'
    btn.className = 'balloon-swatch' + (skin.id === pet.balloonColor ? ' active' : '')
    btn.dataset.color = skin.id
    btn.disabled = !skin.unlocked
    btn.title = skin.unlocked
      ? `切换为「${skin.name}」(${skin.rankLabel})`
      : `${skin.name} · Lv.${skin.unlockLevel} 解锁`
    btn.textContent = skin.unlocked ? (skin.id === 'gold' ? '★' : 'AC') : `L${skin.unlockLevel}`
    btn.addEventListener('click', () => void equipBalloon(skin.id))
    petBalloonRow.appendChild(btn)
  })
}

function renderPetLogs(pet) {
  const logs = Array.isArray(pet.recentLogs) ? pet.recentLogs : []
  petLogsList.innerHTML = ''
  if (!logs.length) {
    petLogsList.innerHTML = '<div class="mp-empty">过一道题就能赚到第一条小鱼干！</div>'
    return
  }
  logs.slice(0, 5).forEach((row) => {
    const el = document.createElement('div')
    el.className = 'pet-log-row'
    const reason = document.createElement('span')
    reason.className = 'pet-log-reason'
    reason.textContent = row.reason || '日常互动'
    const delta = document.createElement('span')
    delta.className = 'pet-log-delta mono ' + (row.action === 'earn' ? 'earn' : 'feed')
    const items = [[row.deltaFish, '🐟'], [row.deltaSnacks, '🍪'], [row.deltaStars, '⭐'], [row.deltaExp, 'EXP']]
    delta.textContent = items.filter(([n]) => n).map(([n, what]) => (n > 0 ? '+' : '') + n + ' ' + what).join(' ')
    el.append(reason, delta)
    petLogsList.appendChild(el)
  })
}

async function equipBalloon(colorId) {
  const owner = accountEpoch
  try {
    const res = await bridge.api('/pet/customize', 'POST', { balloonColor: colorId })
    if (res?.pet && owner === accountEpoch) {
      refreshId++
      applyPetState(res.pet)
      bounceAndSpark('🎈', 2)
    }
  } catch {
    showBubble('切换气球配色失败，请稍后重试。', 3200)
  }
}

async function feedTreat(item = 'fish') {
  if (feedingNow || !currentState) return
  const owner = accountEpoch
  if (retryFeed?.item !== item) retryFeed = { item, requestId: crypto.randomUUID(), count: 1 }
  feedingNow = true
  updateFoodButtons()
  rapidPokes = []
  try {
    const res = await bridge.api('/pet/feed', 'POST', retryFeed)
    if (owner !== accountEpoch) return
    retryFeed = null
    refreshId++
    if (res?.pet) applyPetState(res.pet)
    if (!res?.ok) {
      setMood('hungry', 3800)
      bounceAndSpark('🐟?', 1, 'gold')
      showBubble(res?.message || '小鱼干罐头空啦！快去过一道题赚小鱼干吧～', 5200, [
        {
          label: '📋 看今日任务',
          accent: true,
          onClick: () => {
            togglePanel(true)
            switchTab('today')
          },
        },
      ])
      return
    }

    launchFlyingFood(item)
    setTimeout(() => {
      if (owner !== accountEpoch) return
      if (res.evolved || res.leveledUp) {
        triggerLevelupShockwave()
        setMood('levelup', 4800)
        bounceAndSpark(res.evolved ? `进化! Lv.${res.newLevel}` : `Lv.${res.newLevel}!`, res.evolved ? 9 : 6, 'gold')
      } else {
        setMood('eating', 2100)
        bounceAndSpark(`+${res.expGained} EXP`, 3, 'gold')
      }
      if (!panelOpen) {
        showBubble(res.message, res.evolved ? 7000 : 4200)
      } else if (res.evolved || res.leveledUp) {
        showBubble(res.message, 6200)
      }
    }, 340)
  } catch {
    if (owner === accountEpoch) showBubble('还没收到结果，再点同一种食物重试。', 3800)
  } finally {
    setTimeout(() => {
      if (owner !== accountEpoch) return
      feedingNow = false
      updateFoodButtons()
    }, 420)
  }
}

/* ==================== Eye Tracking ==================== */
window.addEventListener(
  'pointermove',
  (event) => {
    if (
      pointerDown ||
      dragging ||
      mascotZone.classList.contains('mood-sleepy') ||
      mascotZone.classList.contains('mood-puffed') ||
      mascotZone.classList.contains('mood-eating') ||
      mascotZone.classList.contains('mood-levelup')
    ) {
      return
    }
    const rect = mascotZone.getBoundingClientRect()
    const cx = rect.left + rect.width * 0.44
    const cy = rect.top + rect.height * 0.52
    const dx = event.clientX - cx
    const dy = event.clientY - cy
    const dist = Math.hypot(dx, dy) || 1
    const factor = Math.min(1, dist / 160)
    const tx = ((dx / dist) * 3.1 * factor).toFixed(2)
    const ty = ((dy / dist) * 2.2 * factor).toFixed(2)
    document.querySelectorAll('.eye-pupil').forEach((g) => {
      g.style.transform = `translate(${tx}px, ${ty}px)`
    })
  },
  { passive: true },
)

/* ==================== Smooth Native Drag + Tap Mood Chain ==================== */
let activePointerId = null

function finishDrag(triggerTap = false) {
  if (!pointerDown) return
  const wasDrag = dragging
  pointerDown = false
  dragging = false
  mascotZone.classList.remove('is-dragging')
  if (activePointerId !== null) {
    try {
      mascotZone.releasePointerCapture(activePointerId)
    } catch {
      // ignore if already released
    }
    activePointerId = null
  }
  bridge.dragEnd()

  if (triggerTap && !wasDrag) {
    const now = Date.now()
    rapidPokes = rapidPokes.filter((t) => now - t < 4200)
    rapidPokes.push(now)

    if (rapidPokes.length >= 4) {
      setMood('puffed', 4800)
      bounceAndSpark('💢', 2, 'pink')
      showBubble(puffedQuotes[pokeIdx % puffedQuotes.length], 4800, [
        { label: '🐟 投喂安抚', variant: 'fish', onClick: () => void feedTreat() },
      ])
    } else if (rapidPokes.length >= 2) {
      setMood('shy', 2800)
      bounceAndSpark('♡', 2, 'pink')
      showBubble(shyQuotes[pokeIdx % shyQuotes.length], 3800)
    } else {
      const line = pokeQuotes[pokeIdx % pokeQuotes.length]
      setMood('happy', 2200)
      bounceAndSpark('♪', 1)
      showBubble(line, 4200)
    }
    pokeIdx++
  }
}

mascotZone.addEventListener('pointerdown', (event) => {
  if (event.button !== 0 || event.target.closest('.pet-dock') || event.target.closest('.pet-micro-hud')) return
  pointerDown = true
  dragging = false
  downX = event.screenX
  downY = event.screenY
  activePointerId = event.pointerId
  try {
    mascotZone.setPointerCapture(event.pointerId)
  } catch {
    // ignore
  }
  if (ignoringMouse) {
    ignoringMouse = false
    bridge.setIgnoreMouse(false)
  }
  mascotZone.classList.remove('edge-left', 'edge-right')
  mascotZone.classList.add('is-dragging')
  bridge.dragStart()
})

mascotZone.addEventListener('pointermove', (event) => {
  if (!pointerDown) return
  if (event.buttons === 0) {
    finishDrag(false)
    return
  }
  const dist = Math.hypot(event.screenX - downX, event.screenY - downY)
  if (dist > 4) dragging = true
})

mascotZone.addEventListener('pointerup', () => finishDrag(true))
mascotZone.addEventListener('pointercancel', () => finishDrag(false))
window.addEventListener('blur', () => finishDrag(false))

mascotZone.addEventListener('contextmenu', (event) => {
  event.preventDefault()
  togglePanel()
})

mascotZone.addEventListener('dblclick', (event) => {
  if (event.target.closest('.pet-dock') || event.target.closest('.pet-micro-hud')) return
  togglePanel()
})

/* ==================== Mini Panel & Tabs ==================== */
function switchTab(tab) {
  activeTab = tab
  document.querySelectorAll('.mp-tab').forEach((b) => b.classList.toggle('active', b.dataset.tab === tab))
  document.getElementById('tab-today').classList.toggle('hidden', tab !== 'today')
  document.getElementById('tab-upsolving').classList.toggle('hidden', tab !== 'upsolving')
  document.getElementById('tab-pet').classList.toggle('hidden', tab !== 'pet')
  document.getElementById('tab-ask').classList.toggle('hidden', tab !== 'ask')
}

function togglePanel(forceState) {
  panelOpen = typeof forceState === 'boolean' ? forceState : !panelOpen
  miniPanel.classList.toggle('hidden', !panelOpen)
  petDock.classList.toggle('visible', panelOpen)
  mascotZone.classList.toggle('panel-active', panelOpen)
  if (panelOpen) {
    speechBubble.classList.add('hidden')
    if (typeof bridge.fitPanel === 'function') bridge.fitPanel()
    void refreshData()
  }
}

document.getElementById('dock-panel').addEventListener('click', () => togglePanel())
document.getElementById('dock-spot').addEventListener('click', () => bridge.openSpotlight())
document.getElementById('dock-feed').addEventListener('click', () => void feedTreat())
mpQuickFeed.addEventListener('click', () => void feedTreat())
petMicroHud.addEventListener('click', (e) => {
  e.stopPropagation()
  void feedTreat()
})
document.getElementById('dock-main').addEventListener('click', () => bridge.openMain('dashboard'))
document.getElementById('dock-hide').addEventListener('click', () => {
  togglePanel(false)
  bridge.hidePet()
})
document.getElementById('mp-close').addEventListener('click', () => togglePanel(false))
document.getElementById('mp-open-main').addEventListener('click', () => bridge.openMain('dashboard'))
document.getElementById('mp-login-cf').addEventListener('click', () => {
  togglePanel(false)
  void bridge.openOjLogin('CF')
  showBubble('已打开 Codeforces 登录窗口，登录一次后会话会长期保留！', 4500)
})
document.getElementById('mp-login-lg').addEventListener('click', () => {
  togglePanel(false)
  void bridge.openOjLogin('LG')
  showBubble('已打开洛谷登录窗口，登录一次后会话会长期保留！', 4500)
})

/* ==================== IDE Active Context & Pet Submit Pipeline ==================== */
function platformName(platform) {
  return String(platform || 'CF').toUpperCase() === 'LG' ? '洛谷' : 'Codeforces'
}

function renderIdePill(ctx) {
  activeIdeContext = ctx || null
  if (!activeIdeContext || (!activeIdeContext.problemId && !activeIdeContext.code)) {
    idePill.classList.add('hidden')
    return
  }
  const isLg = String(activeIdeContext.platform || 'CF').toUpperCase() === 'LG'
  idePillBadge.textContent = isLg ? '洛谷' : 'CF'
  idePillBadge.classList.toggle('lg', isLg)
  idePillBadge.classList.toggle('cf', !isLg)
  idePillCode.textContent = `${activeIdeContext.code || activeIdeContext.problemId}${activeIdeContext.dirty ? ' ●' : ''}`

  const check = activeIdeContext.lastCheck
  idePill.classList.remove('verdict-ac', 'verdict-fail')
  if (check) {
    if (check.passedLocal) {
      idePill.classList.add('verdict-ac')
      idePillMeta.textContent =
        check.totalCount > 0 ? `样例 ${check.passedCount}/${check.totalCount} AC · 可交 OJ` : '静态检查通过 · 可交 OJ'
    } else {
      idePill.classList.add('verdict-fail')
      idePillMeta.textContent = `本地 ${check.localVerdict} · 点提交重测`
    }
  } else {
    const sampleHint = activeIdeContext.sampleCount > 0 ? `${activeIdeContext.sampleCount}组样例` : 'C++20'
    idePillMeta.textContent = `${activeIdeContext.fileName || 'main.cpp'} · ${sampleHint}`
  }

  idePill.classList.remove('hidden')
}

async function handleLaunchOjSubmit(checkId) {
  if (!activeIdeContext) return
  const plat = platformName(activeIdeContext.platform)
  setMood('thinking')
  showBubble(`正在准备提交至 ${plat}…`, 6500)
  try {
    const res = await bridge.launchOjSubmit({ silent: true, checkId })
    if (!res?.ok) {
      setMood('puffed', 4000)
      showBubble(res?.error || '提交至 OJ 失败', 5000)
    }
  } catch (err) {
    setMood('puffed', 4000)
    showBubble(`提交至 OJ 失败：${err.message || err}`, 5000)
  }
}

async function handleRecordLocalComplete(checkId) {
  if (!activeIdeContext) return
  try {
    const label = activeIdeContext.platform + ' ' + activeIdeContext.code
    const owner = accountEpoch
    const res = await bridge.recordLocalComplete({ markCompleted: false, checkId })
    if (owner !== accountEpoch) return
    if (res?.ok) {
      if (res.pet) applyPetState(res.pet)
      showBubble(label + (res.taskUpdated ? ' 已更新计划。' : ' 已保存本地记录。原站通过后再更新计划和奖励。'), 5000)
      void refreshData()
    } else {
      showBubble(res?.error || '记录训练状态失败', 4500)
    }
  } catch (err) {
    showBubble(`同步训练状态失败：${err.message || err}`, 4500)
  }
}

async function triggerPetSubmit() {
  if (submittingNow) return
  if (!activeIdeContext) {
    showBubble('先在 VS Code 侧边栏点开一道训练题（或在我面板里点「IDE写」），写完再点我提交！', 5500)
    return
  }
  const owner = accountEpoch
  const { problemId, taskId, filePath } = activeIdeContext
  submittingNow = true
  ideSubmitBtn.disabled = true
  ideSubmitLabel.textContent = '评测中…'
  togglePanel(false)
  setMood('thinking')
  const plat = platformName(activeIdeContext.platform)
  showBubble(`收到！毛怪正在用 g++ 编译 ${activeIdeContext.code} 并跑样例 + 防罚时审查…`, 0)

  try {
    const res = await bridge.runPetSubmit({ autoSubmitOj: true, target: { problemId, taskId, filePath } })
    if (owner !== accountEpoch) return
    if (!res || !res.ok) {
      setMood('puffed', 4500)
      showBubble(res?.message || '本地评测未能启动，请检查代码文件和 g++ 工具链。', 6500)
      return
    }
    const checkId = res.context?.lastCheck?.id
    // The main process broadcasts the matching check before resolving this request.
    if (!checkId || activeIdeContext?.lastCheck?.id !== checkId) return

    if (!res.passedLocal) {
      setMood('puffed', 6500)
      bounceAndSpark('⚠', 2, 'pink')
      let msg = ''
      if (res.localVerdict === 'CE') {
        const firstErr = String(res.compilerError || '').split(/\r?\n/).find(Boolean) || '编译错误'
        msg = `编译失败 (CE)：${firstErr.slice(0, 110)}`
      } else if (res.firstFail) {
        msg = `防罚时拦截！第 ${res.firstFail.index} 组样例 ${res.firstFail.verdict}（通过 ${res.passedCount}/${res.totalCount}）`
        if (res.firstFail.verdict === 'WA') {
          const exp = res.firstFail.expected.replace(/\s+/g, ' ').slice(0, 36)
          const act = res.firstFail.actual.replace(/\s+/g, ' ').slice(0, 36)
          msg += ` · 期望「${exp}」实际「${act}」`
        }
      } else {
        msg = res.sampleMessage || '本地样例未全部通过，已拦截！'
      }
      if (res.topFindings && res.topFindings.length > 0) {
        const top = res.topFindings[0]
        msg += `\n代码提示 L${top.line}：${top.message}`
      }
      showBubble(msg, 12000, [
        { label: '🔁 改完重测', accent: true, onClick: () => void triggerPetSubmit() },
        { label: `强行交 ${plat}`, onClick: () => void handleLaunchOjSubmit(checkId) },
      ])
      return
    }

    if (!res.autoOjLaunched) {
      showBubble(res.ojError || '本地样例通过，尚未提交原站。', 7000)
      return
    }
    setMood('thinking')
    bounceAndSpark('⚡', 2)
    idePillMeta.textContent = `本地全AC · 静默交${activeIdeContext.platform === 'LG' ? '洛谷' : 'CF'}…`
    const sampleText =
      res.totalCount > 0 ? `本地 ${res.passedCount}/${res.totalCount} 样例全 AC（${res.compileMs}ms）` : '本地静态检查通过'
    let warnText = ''
    if (res.findingsCount > 0 && res.topFindings?.length) {
      const top = res.topFindings[0]
      warnText = `（提醒 L${top.line}：${top.message}）`
    }
    showBubble(`${sampleText}${warnText}！正在后台一键提交至 ${plat} 并盯判题结果…`, 0, [
      { label: '👁 查看提交页', onClick: () => void bridge.showOjWindow() },
      { label: '✅ 改为记本地结果', onClick: () => void handleRecordLocalComplete(checkId) },
    ])
  } catch (err) {
    setMood('puffed', 4500)
    showBubble(`评测过程出错：${err.message || err}`, 6000)
  } finally {
    submittingNow = false
    ideSubmitBtn.disabled = false
    ideSubmitLabel.textContent = '提交'
  }
}

ideSubmitBtn.addEventListener('click', (e) => {
  e.stopPropagation()
  void triggerPetSubmit()
})

document.querySelectorAll('.mp-tab').forEach((btn) => {
  btn.addEventListener('click', () => switchTab(btn.dataset.tab))
})

/* ==================== Backend Live Data ==================== */
function renderToday() {
  const tasks = currentState?.workspace?.plan?.tasks || []
  const problems = Object.fromEntries((currentState?.problems || []).map((p) => [p.id, p]))
  const pending = tasks.filter((t) => t.status === 'todo')
  todayListEl.innerHTML = ''
  if (!pending.length) {
    todayListEl.innerHTML = tasks.length
      ? '<div class="mp-empty">本周暂无待练题目。</div>'
      : '<div class="mp-empty">还没有本周任务，去教练页预览计划吧。</div>'
    return
  }
  pending.slice(0, 4).forEach((task) => {
    const p = problems[task.problemId]
    const row = document.createElement('div')
    row.className = 'mp-row'
    const main = document.createElement('div')
    main.className = 'mp-row-main'
    const title = document.createElement('div')
    title.className = 'mp-row-title'
    title.textContent = p ? `${p.code} ${p.title}` : task.problemId
    const meta = document.createElement('div')
    meta.className = 'mp-row-meta mono'
    meta.textContent = (p?.rating ? 'CF ' + p.rating + ' · ' : '') + '预计 ' + task.minutes + ' 分钟' + (task.reviewClaimId ? ' · 复测' : '')
    main.append(title, meta)

    const actions = document.createElement('div')
    actions.className = 'mp-row-actions'

    const ideBtn = document.createElement('button')
    ideBtn.className = 'mp-btn accent'
    ideBtn.textContent = 'IDE写'
    ideBtn.title = '生成本地 C++ 模板并在 IDE 打开，同时锁定毛怪提交'
    ideBtn.addEventListener('click', async () => {
      togglePanel(false)
      setMood('thinking', 3000)
      showBubble(`正在为 ${p ? p.code : task.problemId} 准备本地 C++ 模板并拉起 IDE…`, 4500)
      try {
        const res = await bridge.openProblemInIde({
          problemId: task.problemId,
          taskId: task.id,
          launchVsCode: true,
        })
        if (res?.ok) {
          showBubble(`已打开 ${p ? p.code : task.problemId}！写完直接点我身上的「🚀 提交」就能赚小鱼干～`, 5500)
        }
      } catch (err) {
        showBubble(`打开 IDE 失败：${err.message || err}`, 4500)
      }
    })

    const btn = document.createElement('button')
    btn.className = 'mp-btn'
    btn.textContent = '原题'
    btn.addEventListener('click', () => {
      if (p?.url) bridge.openExternal(p.url)
    })

    actions.append(ideBtn, btn)
    row.append(main, actions)
    todayListEl.appendChild(row)
  })
}

function renderUpsolving() {
  upsolveCountEl.textContent = String(upsolving.length)
  upsolvingListEl.innerHTML = ''
  if (!upsolving.length) {
    upsolvingListEl.innerHTML = '<div class="mp-empty">暂无待补 CF 题目，干得漂亮！</div>'
    return
  }
  upsolving.slice(0, 5).forEach((item) => {
    const row = document.createElement('div')
    row.className = 'mp-row'
    const main = document.createElement('div')
    main.className = 'mp-row-main'
    const title = document.createElement('div')
    title.className = 'mp-row-title'
    title.textContent = item.problem ? `${item.problem.code} ${item.problem.title}` : item.problemId
    const meta = document.createElement('div')
    meta.className = 'mp-row-meta mono'
    meta.textContent = `${item.attempts} 发未过${item.problem?.rating ? ' · CF ' + item.problem.rating : ''}`
    main.append(title, meta)

    const btn = document.createElement('button')
    btn.className = 'mp-btn'
    btn.textContent = '原题 ↗'
    btn.addEventListener('click', () => {
      const url = item.problem?.url || 'https://codeforces.com/problemset'
      bridge.openExternal(url)
    })
    row.append(main, btn)
    upsolvingListEl.appendChild(row)
  })
}

async function refreshData() {
  const id = ++refreshId
  try {
    const st = await bridge.api('/bootstrap')
    const [up, mod] = await Promise.all([
      bridge.api('/cf/upsolving').catch(() => []),
      bridge.api('/profile/model').catch(() => null),
    ])
    if (id !== refreshId) return
    if (currentState && st?.username !== currentState.username) resetAccount()
    if (st?.pet) applyPetState(st.pet)
    const previous = currentState?.workspace?.sync
    const sync = st?.workspace?.sync
    if (previous?.syncedAt && sync?.syncedAt && sync.syncedAt !== previous.syncedAt
        && sync.handle?.toLowerCase() === previous.handle?.toLowerCase() && sync.newAcceptedCount > 0) {
      const gained = sync.fishEarned || 0
      const food = gained > 0 ? '，小鱼干 +' + gained : ''
      celebrateAc('CF 新通过 ' + sync.newAcceptedCount + ' 题' + food + '！', gained)
    }
    currentState = st
    upsolving = Array.isArray(up) ? up : []
    profileModel = mod

    const streak = mod?.currentStreak ?? 0
    mpStatusEl.textContent = `连击 ${streak} 天 · 已完成同步`
    renderToday()
    renderUpsolving()
    if (!moodTimer) applyAutoMood()
  } catch {
    if (id === refreshId) mpStatusEl.textContent = '等待连接本地服务…'
  }
}

/* ==================== Ask Non-Spoiler Hint ==================== */
async function submitHintQuery(q) {
  if (!q) return
  const owner = accountEpoch
  askAnswer.textContent = '毛怪戴上眼镜帮你看切入点…'
  setMood('thinking')
  try {
    const res = await bridge.api('/pet/hint', 'POST', { question: q })
    if (owner !== accountEpoch) return
    askAnswer.innerHTML = ''
    const p = document.createElement('div')
    p.textContent = res.reply || '试着先手推一个小样例吧！'
    askAnswer.appendChild(p)
    if (res.nextCheck) {
      const sm = document.createElement('small')
      sm.textContent = '自检：' + res.nextCheck
      askAnswer.appendChild(sm)
    }
    askInput.value = ''
  } catch {
    if (owner === accountEpoch) askAnswer.textContent = '刚才没连上服务，请稍后再试。'
  }
}

askForm.addEventListener('submit', async (event) => {
  event.preventDefault()
  await submitHintQuery(askInput.value.trim())
})

/* ==================== Listen to Main Window / Clipboard / Companion Events ==================== */
bridge.onCoachEvent((payload) => {
  if (!payload) return
  if (payload.type === 'account-changed') {
    resetAccount()
    void refreshData()
  } else if (payload.type === 'pet-sync') {
    void refreshData()
  } else if (payload.type === 'celebrate') {
    celebrateAc(payload.text, Number(payload.fishEarned || 0))
    void refreshData()
  } else if (payload.type === 'oj-detected' && payload.problem) {
    const p = payload.problem
    setMood('thinking', 5000)
    bounceAndSpark('👀', 1)
    showBubble(`检测到剪贴板题链 ${p.code}！要不要问思路或直接拉入本地对拍？`, 8500, [
      {
        label: '💬 问思路',
        accent: true,
        onClick: () => {
          togglePanel(true)
          switchTab('ask')
          askInput.value = `${p.code} 怎么切入？`
          void submitHintQuery(askInput.value)
        },
      },
      {
        label: '🧪 拉入对拍',
        onClick: () => bridge.openAction({ type: 'drawer', drawer: 'runner', problem: p }),
      },
    ])
  } else if (payload.type === 'companion-captured' && payload.problem) {
    const p = payload.problem
    setMood('happy', 5200)
    bounceAndSpark('⚡', 2)
    showBubble(`收到浏览器推题 ${p.code || p.name}（${(p.tests || []).length} 组样例）！已送进本地对拍台～`, 7500, [
      {
        label: '🧪 打开对拍台',
        accent: true,
        onClick: () => bridge.openAction({ type: 'drawer', drawer: 'runner', problem: p }),
      },
    ])
  } else if (payload.text) {
    showBubble(payload.text, 4800)
  }
})

bridge.onEdgeState((edge) => {
  mascotZone.classList.remove('edge-left', 'edge-right')
  if (edge === 'left') {
    mascotZone.classList.add('edge-left')
    showBubble('毛怪贴边躲好啦，鼠标滑过来我就探头！', 3200)
  } else if (edge === 'right') {
    mascotZone.classList.add('edge-right')
    showBubble('毛怪贴边躲好啦，鼠标滑过来我就探头！', 3200)
  }
})

bridge.onIdeContext((ctx) => {
  const prevId = activeIdeContext?.problemId
  renderIdePill(ctx)
  if (ctx && ctx.problemId && ctx.problemId !== prevId) {
    const plat = platformName(ctx.platform)
    setMood('happy', 2600)
    bounceAndSpark('⚡', 1)
    showBubble(`已锁定 ${plat} ${ctx.code}（${ctx.fileName}），写完直接点「🚀 提交」找毛怪赚小鱼干！`, 4800)
  }
})

bridge.onOjStatus((status) => {
  if (!status) return
  const checkId = status.problem?.checkId
  if (!checkId || checkId !== activeIdeContext?.lastCheck?.id) return
  const plat = status.platform === 'LG' ? '洛谷' : 'CF'
  if (status.phase === 'submitting') {
    setMood('thinking')
    idePillMeta.textContent = `正在静默提交 ${plat}…`
  } else if (status.phase === 'judging') {
    setMood('thinking')
    idePillMeta.textContent =
      typeof status.passedTestCount === 'number' && status.passedTestCount > 0
        ? `${plat} 评测中 (过 ${status.passedTestCount} 组)…`
        : `${plat} 评测中…`
  } else if (status.phase === 'ready-to-submit' || status.phase === 'challenge' || status.phase === 'need-login') {
    setMood('thinking')
    idePillMeta.textContent = status.phase === 'need-login' ? `等待登录 ${plat}…` : '需窗口内确认校验'
  } else if (status.phase === 'error' || status.phase === 'timeout') {
    setMood('puffed', 5500)
    idePillMeta.textContent = `${plat} 提交异常`
  }
  if (status.text) {
    const acts = []
    if (status.phase === 'judging' || status.phase === 'submitting') {
      acts.push({ label: '👁 查看评测页', onClick: () => void bridge.showOjWindow() })
      acts.push({ label: '✅ 记本地结果', onClick: () => void handleRecordLocalComplete(checkId) })
    } else if (status.phase === 'error' || status.phase === 'timeout') {
      acts.push({ label: '🔁 重试提交', accent: true, onClick: () => void handleLaunchOjSubmit(checkId) })
      acts.push({ label: '✅ 记本地结果', onClick: () => void handleRecordLocalComplete(checkId) })
    }
    showBubble(status.text, status.phase === 'judging' || status.phase === 'submitting' ? 0 : 9500, acts)
  }
})

bridge.onOjVerdict((verdict) => {
  if (!verdict) return
  const code = verdict.problem?.code || ''
  const syncNote = !verdict.saved ? '本地记录保存失败，请到原站核对。'
    : verdict.taskUpdated ? '计划已更新，独立性待确认。' : '已保存判题记录，计划未更改。'
  if (!verdict.problem?.checkId || activeIdeContext?.lastCheck?.id !== verdict.problem.checkId) {
    showBubble(code + ' · ' + verdict.verdict + '。' + syncNote, 8000)
    void refreshData()
    return
  }
  if (verdict.accepted) {
    idePill.classList.remove('verdict-fail')
    idePill.classList.add('verdict-ac')
    idePillMeta.textContent = `${verdict.platform} AC 🎉`
    const stats = verdict.timeMs ? `（${verdict.timeMs}ms${verdict.memoryKb ? ` · ${verdict.memoryKb}KB` : ''}）` : ''
    const reward = Number(verdict.petReward || 0)
    const fishLine = reward > 0 ? `\n🐟 奖励 +${reward} 条小鱼干已入罐！` : ''
    setMood('happy', 8500)
    bounceAndSpark(reward > 0 ? `+${reward} 🐟` : '🎈AC', 7, reward > 0 ? 'gold' : '')
    showBubble(`🎉 ${verdict.platform} ${code} Accepted！${stats}${fishLine}\n${syncNote}`, 12000, [
      { label: '🐟 立刻投喂毛怪', variant: 'fish', onClick: () => void feedTreat() },
      { label: '查看训练计划 ↗', onClick: () => bridge.openMain('plan') },
      ...(verdict.submissionUrl
        ? [{ label: '评测记录', onClick: () => bridge.openExternal(verdict.submissionUrl) }]
        : []),
    ])
    void refreshData()
  } else {
    idePill.classList.remove('verdict-ac')
    idePill.classList.add('verdict-fail')
    idePillMeta.textContent = `${verdict.platform} ${verdict.verdict}`
    setMood('puffed', 7000)
    bounceAndSpark('💢', 2, 'pink')
    showBubble(`${verdict.platform} ${code} 判题结果：${verdict.verdict}。${syncNote}`, 12000, [
      {
        label: '💬 问毛怪思路',
        accent: true,
        onClick: () => {
          togglePanel(true)
          switchTab('ask')
          askInput.value = `${code} 提交出现 ${verdict.verdict}，可能漏了什么边界？`
          void submitHintQuery(askInput.value)
        },
      },
      ...(verdict.submissionUrl
        ? [{ label: '看评测详情 ↗', onClick: () => bridge.openExternal(verdict.submissionUrl) }]
        : []),
    ])
  }
})

/* Initial boot greeting */
void bridge
  .getIdeContext()
  .then((ctx) => {
    if (ctx) renderIdePill(ctx)
  })
  .catch(() => {})

void refreshData().then(() => {
  const fish = petState?.fish ?? 0
  const lv = petState?.level ?? 1
  const greet =
    fish > 0
      ? `毛怪 Lv.${lv} 回来啦！罐头里有 ${fish} 条小鱼干，点我脚边徽章就能投喂升级哦～`
      : '毛怪回来啦！过一道题就能赚小鱼干喂我进化，右键面板可看成长路线和换气球～'
  if (currentState && new Date().getHours() >= 7 && new Date().getHours() < 23) showBubble(greet, 6500)
})
setInterval(refreshData, 45000)

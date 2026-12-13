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

let currentState = null
let upsolving = []
let profileModel = null
let activeTab = 'today'
let panelOpen = false
let bubbleTimer = null
let moodTimer = null
let treatsFed = 0
let dragging = false
let pointerDown = false
let downX = 0
let downY = 0
let lastSolvedCount = null
let pokeIdx = 0
let rapidPokes = []

const pokeQuotes = [
  '别光戳我，赶紧过一道题给 AC 气球充气呀！',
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

/* ==================== Mood Chain & Speech Bubble ==================== */
function setMood(mood, resetMs = 0) {
  mascotZone.classList.remove('mood-idle', 'mood-happy', 'mood-thinking', 'mood-sleepy', 'mood-shy', 'mood-puffed')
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
  const todayActions = latest ? (latest.cfAccepted + latest.reviews) : 0
  if (todayActions > 0) {
    setMood('idle')
    return
  }
  const hour = new Date().getHours()
  if (hour >= 23 || hour < 5) {
    setMood('sleepy')
  } else if (upsolving.length >= 3) {
    setMood('thinking')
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
      btn.className = 'speech-act-btn' + (act.accent ? ' accent' : '')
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

function bounceAndSpark(label = 'AC!', burstCount = 1) {
  mascotZone.classList.remove('bouncing')
  void mascotZone.offsetWidth
  mascotZone.classList.add('bouncing')
  setTimeout(() => mascotZone.classList.remove('bouncing'), 520)

  const symbols = burstCount > 1 ? ['🎈AC', '✦', 'AC!', '★', '🎈'] : [label]
  for (let i = 0; i < burstCount; i++) {
    const span = document.createElement('span')
    span.className = 'burst-particle mono'
    span.textContent = symbols[i % symbols.length]
    span.style.setProperty('--dx', `${Math.round((Math.random() - 0.5) * 84)}px`)
    span.style.setProperty('--dy', `${Math.round(-36 - Math.random() * 44)}px`)
    span.style.animationDelay = `${i * 70}ms`
    mascotZone.appendChild(span)
    setTimeout(() => span.remove(), 1100)
  }
}

function celebrateAc(text) {
  setMood('happy', 6000)
  bounceAndSpark('AC!', 5)
  showBubble(text || '漂亮！又攻克一题，毛怪为你放飞 AC 气球！', 6000)
}

/* ==================== Eye Tracking ==================== */
window.addEventListener('pointermove', (event) => {
  if (mascotZone.classList.contains('mood-sleepy') || mascotZone.classList.contains('mood-puffed')) return
  const rect = mascotZone.getBoundingClientRect()
  const cx = rect.left + rect.width * 0.44
  const cy = rect.top + rect.height * 0.52
  const dx = event.clientX - cx
  const dy = event.clientY - cy
  const dist = Math.hypot(dx, dy) || 1
  const factor = Math.min(1, dist / 160)
  const tx = ((dx / dist) * 3.0 * factor).toFixed(2)
  const ty = ((dy / dist) * 2.2 * factor).toFixed(2)
  document.querySelectorAll('.eye-pupil').forEach((g) => {
    g.style.transform = `translate(${tx}px, ${ty}px)`
  })
}, { passive: true })

/* ==================== Smooth Native Drag + Tap Mood Chain ==================== */
mascotZone.addEventListener('pointerdown', (event) => {
  if (event.button !== 0 || event.target.closest('.pet-dock')) return
  pointerDown = true
  dragging = false
  downX = event.screenX
  downY = event.screenY
  bridge.dragStart()
})

window.addEventListener('pointermove', (event) => {
  if (!pointerDown) return
  const dist = Math.hypot(event.screenX - downX, event.screenY - downY)
  if (dist > 4) dragging = true
  if (dragging) bridge.dragMove()
})

window.addEventListener('pointerup', () => {
  if (!pointerDown) return
  const wasDrag = dragging
  pointerDown = false
  dragging = false
  bridge.dragEnd()
  if (!wasDrag) {
    const now = Date.now()
    rapidPokes = rapidPokes.filter((t) => now - t < 4200)
    rapidPokes.push(now)

    if (rapidPokes.length >= 4) {
      setMood('puffed', 4800)
      bounceAndSpark('💢', 2)
      showBubble(puffedQuotes[pokeIdx % puffedQuotes.length], 4800, [
        { label: '🍓 投喂安抚', accent: true, onClick: () => feedTreat() },
      ])
    } else if (rapidPokes.length >= 2) {
      setMood('shy', 2800)
      bounceAndSpark('♡', 2)
      showBubble(shyQuotes[pokeIdx % shyQuotes.length], 3800)
    } else {
      const line = pokeQuotes[pokeIdx % pokeQuotes.length]
      setMood('happy', 2200)
      bounceAndSpark('♪', 1)
      showBubble(line, 4200)
    }
    pokeIdx++
  }
})

mascotZone.addEventListener('contextmenu', (event) => {
  event.preventDefault()
  togglePanel()
})

mascotZone.addEventListener('dblclick', (event) => {
  if (event.target.closest('.pet-dock')) return
  togglePanel()
})

/* ==================== Mini Panel & Tabs ==================== */
function switchTab(tab) {
  activeTab = tab
  document.querySelectorAll('.mp-tab').forEach((b) => b.classList.toggle('active', b.dataset.tab === tab))
  document.getElementById('tab-today').classList.toggle('hidden', tab !== 'today')
  document.getElementById('tab-upsolving').classList.toggle('hidden', tab !== 'upsolving')
  document.getElementById('tab-ask').classList.toggle('hidden', tab !== 'ask')
}

function togglePanel(forceState) {
  panelOpen = typeof forceState === 'boolean' ? forceState : !panelOpen
  miniPanel.classList.toggle('hidden', !panelOpen)
  petDock.classList.toggle('visible', panelOpen)
  mascotZone.classList.toggle('panel-active', panelOpen)
  if (panelOpen) {
    speechBubble.classList.add('hidden')
    void refreshData()
  }
}

function feedTreat() {
  treatsFed++
  rapidPokes = []
  setMood('happy', 3500)
  bounceAndSpark('♥', 3)
  showBubble(`咔哧咔哧！收到第 ${treatsFed} 块小鱼干，毛怪立刻顺毛满血陪你 AC！`, 4000)
}

document.getElementById('dock-panel').addEventListener('click', () => togglePanel())
document.getElementById('dock-spot').addEventListener('click', () => bridge.openSpotlight())
document.getElementById('dock-feed').addEventListener('click', feedTreat)
document.getElementById('dock-main').addEventListener('click', () => bridge.openMain('dashboard'))
document.getElementById('dock-hide').addEventListener('click', () => {
  togglePanel(false)
  bridge.hidePet()
})
document.getElementById('mp-close').addEventListener('click', () => togglePanel(false))
document.getElementById('mp-open-main').addEventListener('click', () => bridge.openMain('dashboard'))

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
    todayListEl.innerHTML = '<div class="mp-empty">本周计划任务已全部完成！毛怪为你鼓掌！</div>'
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
    meta.textContent = `${p?.rating ? 'CF ' + p.rating + ' · ' : ''}估 ${task.minutes}m`
    main.append(title, meta)

    const btn = document.createElement('button')
    btn.className = 'mp-btn'
    btn.textContent = '原题 ↗'
    btn.addEventListener('click', () => {
      if (p?.url) bridge.openExternal(p.url)
    })
    row.append(main, btn)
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
  try {
    const st = await bridge.api('/bootstrap')
    const [up, mod] = await Promise.all([
      bridge.api('/cf/upsolving').catch(() => []),
      bridge.api('/profile/model').catch(() => null),
    ])
    const solved = st?.workspace?.sync?.solvedCount ?? 0
    if (lastSolvedCount !== null && solved > lastSolvedCount) {
      celebrateAc(`检测到新 AC！已通过 ${solved} 题，AC 气球亮度 +1！`)
    }
    lastSolvedCount = solved
    currentState = st
    upsolving = Array.isArray(up) ? up : []
    profileModel = mod

    const streak = mod?.currentStreak ?? 0
    mpStatusEl.textContent = `连击 ${streak} 天 · CF ${solved} AC`
    renderToday()
    renderUpsolving()
    if (!moodTimer) applyAutoMood()
  } catch {
    mpStatusEl.textContent = '等待连接本地服务…'
  }
}

/* ==================== Ask Non-Spoiler Hint ==================== */
async function submitHintQuery(q) {
  if (!q) return
  askAnswer.textContent = '毛怪戴上眼镜帮你看切入点…'
  setMood('thinking')
  try {
    const res = await bridge.api('/pet/hint', 'POST', { question: q })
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
    askAnswer.textContent = '刚才没连上服务，请稍后再试。'
  }
}

askForm.addEventListener('submit', async (event) => {
  event.preventDefault()
  await submitHintQuery(askInput.value.trim())
})

/* ==================== Listen to Main Window / Clipboard / Companion Events ==================== */
bridge.onCoachEvent((payload) => {
  if (!payload) return
  if (payload.type === 'celebrate') {
    celebrateAc(payload.text)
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
    showBubble(
      `收到浏览器推题 ${p.code || p.name}（${(p.tests || []).length} 组样例）！已送进本地对拍台～`,
      7500,
      [
        {
          label: '🧪 打开对拍台',
          accent: true,
          onClick: () => bridge.openAction({ type: 'drawer', drawer: 'runner', problem: p }),
        },
      ],
    )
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

/* Initial boot greeting */
void refreshData().then(() => {
  showBubble('毛怪上线啦！连戳有彩蛋，拖到屏幕边缘可贴边探头，按 Alt+Space 随时呼出全局指令岛～', 6000)
})
setInterval(refreshData, 45000)

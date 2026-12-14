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

let currentState = null
let upsolving = []
let profileModel = null
let activeIdeContext = null
let submittingNow = false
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
        check.totalCount > 0
          ? `样例 ${check.passedCount}/${check.totalCount} AC · 可交 OJ`
          : '静态检查通过 · 可交 OJ'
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

async function handleLaunchOjSubmit(silent = false) {
  if (!activeIdeContext) return
  const plat = platformName(activeIdeContext.platform)
  setMood('thinking')
  showBubble(
    silent
      ? `正在后台静默提交至 ${plat}…`
      : `正在打开 ${plat} 提交窗口并自动填入 C++ 代码…`,
    6500,
  )
  try {
    const res = await bridge.launchOjSubmit({ silent })
    if (!res?.ok) {
      setMood('puffed', 4000)
      showBubble(res?.error || '提交至 OJ 失败', 5000)
    }
  } catch (err) {
    setMood('puffed', 4000)
    showBubble(`提交至 OJ 失败：${err.message || err}`, 5000)
  }
}

async function handleRecordLocalComplete() {
  if (!activeIdeContext) return
  try {
    const res = await bridge.recordLocalComplete({ markCompleted: true })
    if (res?.ok) {
      celebrateAc(`已将 ${activeIdeContext.platform} ${activeIdeContext.code} 记为本地通过并同步到本周训练计划！`)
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
    showBubble('先在 VS Code 侧边栏点开一道训练题（或在我面板里点「写」），写完再点我提交！', 5500)
    return
  }
  submittingNow = true
  ideSubmitBtn.disabled = true
  ideSubmitLabel.textContent = '评测中…'
  togglePanel(false)
  setMood('thinking')
  const plat = platformName(activeIdeContext.platform)
  showBubble(`收到！毛怪正在用 g++ 编译 ${activeIdeContext.code} 并跑样例 + 防罚时审查…`, 0)

  try {
    const res = await bridge.runPetSubmit({ autoSubmitOj: true })
    if (!res || !res.ok) {
      setMood('puffed', 4500)
      showBubble(res?.message || '本地评测未能启动，请检查代码文件和 g++ 工具链。', 6500)
      return
    }
    if (res.context) renderIdePill(res.context)

    if (!res.passedLocal) {
      setMood('puffed', 6500)
      bounceAndSpark('⚠', 2)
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
        { label: `强行交 ${plat}`, onClick: () => void handleLaunchOjSubmit(true) },
      ])
      return
    }

    // Local samples passed -> auto silent submit already launched!
    setMood('thinking')
    bounceAndSpark('⚡', 2)
    idePillMeta.textContent = `本地全AC · 静默交${activeIdeContext.platform === 'LG' ? '洛谷' : 'CF'}…`
    const sampleText =
      res.totalCount > 0
        ? `本地 ${res.passedCount}/${res.totalCount} 样例全 AC（${res.compileMs}ms）`
        : '本地静态检查通过'
    let warnText = ''
    if (res.findingsCount > 0 && res.topFindings?.length) {
      const top = res.topFindings[0]
      warnText = `（提醒 L${top.line}：${top.message}）`
    }
    showBubble(`${sampleText}${warnText}！正在后台一键提交至 ${plat} 并盯判题结果…`, 0, [
      { label: '👁 查看提交页', onClick: () => void bridge.showOjWindow() },
      { label: '✅ 改为记本地完成', onClick: () => void handleRecordLocalComplete() },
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
          showBubble(`已打开 ${p ? p.code : task.problemId}！写完直接点我身上的「🚀 提交」就行～`, 5500)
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

bridge.onIdeContext((ctx) => {
  const prevId = activeIdeContext?.problemId
  renderIdePill(ctx)
  if (ctx && ctx.problemId && ctx.problemId !== prevId) {
    const plat = platformName(ctx.platform)
    setMood('happy', 2600)
    bounceAndSpark('⚡', 1)
    showBubble(`已锁定 ${plat} ${ctx.code}（${ctx.fileName}），写完直接点「🚀 提交」找我！`, 4800)
  }
})

bridge.onOjStatus((status) => {
  if (!status) return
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
      acts.push({ label: '✅ 记本地完成', onClick: () => void handleRecordLocalComplete() })
    } else if (status.phase === 'error' || status.phase === 'timeout') {
      acts.push({ label: '🔁 重试提交', accent: true, onClick: () => void handleLaunchOjSubmit(true) })
      acts.push({ label: '✅ 记本地完成', onClick: () => void handleRecordLocalComplete() })
    }
    showBubble(status.text, status.phase === 'judging' || status.phase === 'submitting' ? 0 : 9500, acts)
  }
})

bridge.onOjVerdict((verdict) => {
  if (!verdict) return
  const code = verdict.problem?.code || ''
  if (verdict.accepted) {
    idePill.classList.remove('verdict-fail')
    idePill.classList.add('verdict-ac')
    idePillMeta.textContent = `${verdict.platform} AC 🎉`
    const stats = verdict.timeMs ? `（${verdict.timeMs}ms${verdict.memoryKb ? ` · ${verdict.memoryKb}KB` : ''}）` : ''
    setMood('happy', 8500)
    bounceAndSpark('🎈AC', 7)
    showBubble(
      `🎉 ${verdict.platform} ${code} Accepted！${stats}\n毛怪已自动同步到本周训练计划，放飞 AC 气球！`,
      12000,
      [
        { label: '查看训练计划 ↗', accent: true, onClick: () => bridge.openMain('plan') },
        ...(verdict.submissionUrl
          ? [{ label: '查看评测记录', onClick: () => bridge.openExternal(verdict.submissionUrl) }]
          : []),
      ],
    )
    void refreshData()
  } else {
    idePill.classList.remove('verdict-ac')
    idePill.classList.add('verdict-fail')
    idePillMeta.textContent = `${verdict.platform} ${verdict.verdict}`
    setMood('puffed', 7000)
    bounceAndSpark('💢', 2)
    showBubble(
      `${verdict.platform} ${code} 判题结果：${verdict.verdict}。别灰心，毛怪陪你一起找卡点！`,
      12000,
      [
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
      ],
    )
  }
})

/* Initial boot greeting */
void bridge.getIdeContext().then((ctx) => {
  if (ctx) renderIdePill(ctx)
}).catch(() => {})

void refreshData().then(() => {
  showBubble('毛怪上线啦！在 IDE 点开训练题写完代码，直接点我身上的「🚀 提交」就能测样例 + 一键交 CF/洛谷～', 6500)
})
setInterval(refreshData, 45000)

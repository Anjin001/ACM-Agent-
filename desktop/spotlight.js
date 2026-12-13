const bridge = window.xunlianSpotlight

const inputEl = document.getElementById('spot-input')
const hotkeyEl = document.getElementById('spot-hotkey')
const clipBanner = document.getElementById('clip-banner')
const clipCodeEl = document.getElementById('clip-code')
const clipUrlEl = document.getElementById('clip-url')
const hintBox = document.getElementById('hint-box')
const hintReply = document.getElementById('hint-reply')
const hintCheck = document.getElementById('hint-check')
const actionListEl = document.getElementById('action-list')
const matchLabelEl = document.getElementById('match-label')
const matchListEl = document.getElementById('match-list')
const statusEl = document.getElementById('spot-status')

let cachedProblems = []
let cachedUpsolving = []
let latestClip = null
let visibleItems = []
let selectedIndex = 0

async function refreshBackend() {
  try {
    const st = await bridge.api('/bootstrap')
    cachedProblems = Array.isArray(st?.problems) ? st.problems : []
    const up = await bridge.api('/cf/upsolving').catch(() => [])
    cachedUpsolving = Array.isArray(up) ? up : []
    statusEl.textContent = `已连接循练 · ${cachedProblems.length} 题库 · ${cachedUpsolving.length} 道待补`
  } catch {
    statusEl.textContent = '等待本地服务就绪…'
  }
}

async function askMaoGuai(queryText) {
  const q = (queryText || inputEl.value || '').trim()
  if (!q) return
  hintBox.classList.remove('hidden')
  hintReply.textContent = '毛怪戴上眼镜帮你看切入点…'
  hintCheck.classList.add('hidden')
  try {
    const res = await bridge.api('/pet/hint', 'POST', { question: q })
    hintReply.textContent = res.reply || '试着先手推一个小样例找出单调性或状态定义吧！'
    if (res.nextCheck) {
      hintCheck.textContent = '自检：' + res.nextCheck
      hintCheck.classList.remove('hidden')
    }
  } catch {
    hintReply.textContent = '刚才没连上服务，请稍后重试。'
  }
}

function buildItems(query) {
  const q = query.trim()
  const ql = q.toLowerCase()
  const actions = []

  if (q) {
    actions.push({
      id: 'ask-now',
      icon: '🎈',
      title: `向毛怪提问：「${q}」`,
      desc: '获取不剧透的 ACM 算法切入点与边界自检',
      tag: 'Enter 提问',
      run: () => askMaoGuai(q),
    })
  } else {
    actions.push({
      id: 'ask-default',
      icon: '🎈',
      title: '向毛怪问思路（直接输入题号或报错）',
      desc: '例如输入 1324D、455A 或 TLE / WA 排查',
      tag: 'AI 伴侣',
      run: () => {
        inputEl.value = cachedUpsolving[0]?.problem?.code
          ? `${cachedUpsolving[0].problem.code} 怎么切入？`
          : 'TLE 怎么排查？'
        askMaoGuai(inputEl.value)
      },
    })
  }

  actions.push(
    {
      id: 'open-runner',
      icon: '🧪',
      title: '打开本地 g++ 对拍 & 收题台',
      desc: '拉出右侧抽屉本地编译样例、监听 Competitive Companion',
      tag: '桌面专属',
      run: () => bridge.openAction({ type: 'drawer', drawer: 'runner' }),
    },
    {
      id: 'open-upsolving',
      icon: '🔥',
      title: `查看 CF 补题清单 (${cachedUpsolving.length} 题)`,
      desc: '从右侧景深抽屉快速挑选未 AC 题目加入计划',
      tag: '补题抽屉',
      run: () => bridge.openAction({ type: 'drawer', drawer: 'upsolving' }),
    },
    {
      id: 'open-coach',
      icon: '📝',
      title: '打开复盘档案与代码工作台',
      desc: '查看最近复盘、教练记忆或扫描本地代码目录',
      tag: '复盘抽屉',
      run: () => bridge.openAction({ type: 'drawer', drawer: 'coach' }),
    },
    {
      id: 'toggle-pet',
      icon: '🐾',
      title: '显示 / 隐藏桌面毛怪桌宠',
      desc: '呼出透明置顶毛怪陪伴刷题',
      tag: '桌宠',
      run: () => {
        bridge.togglePet()
        bridge.hide()
      },
    },
  )

  const matches = []
  if (ql.length >= 2 && cachedProblems.length) {
    for (const p of cachedProblems) {
      const hay = `${p.code || ''} ${p.title || ''} ${(p.tags || []).join(' ')}`.toLowerCase()
      if (hay.includes(ql)) {
        matches.push({
          id: `prob-${p.id}`,
          icon: '📘',
          title: `${p.code} · ${p.title}`,
          desc: `${p.rating ? 'CF ' + p.rating + ' · ' : ''}${(p.tags || []).slice(0, 3).join(' / ')}`,
          tag: '打开原题 ↗',
          run: () => {
            if (p.url) bridge.openExternal(p.url)
            bridge.hide()
          },
        })
        if (matches.length >= 5) break
      }
    }
  }

  return { actions, matches }
}

function renderList() {
  const { actions, matches } = buildItems(inputEl.value)
  visibleItems = [...actions, ...matches]
  if (selectedIndex >= visibleItems.length) selectedIndex = 0

  const renderGroup = (container, list, offset) => {
    container.innerHTML = ''
    list.forEach((item, idx) => {
      const globalIdx = offset + idx
      const btn = document.createElement('button')
      btn.type = 'button'
      btn.className = 'spot-item' + (globalIdx === selectedIndex ? ' selected' : '')
      btn.innerHTML = `
        <span class="spot-item-left">
          <span class="spot-icon">${item.icon}</span>
          <span class="spot-text">
            <span class="spot-title"></span>
            <span class="spot-desc"></span>
          </span>
        </span>
        <span class="spot-tag mono"></span>
      `
      btn.querySelector('.spot-title').textContent = item.title
      btn.querySelector('.spot-desc').textContent = item.desc
      btn.querySelector('.spot-tag').textContent = item.tag
      btn.addEventListener('mouseenter', () => {
        selectedIndex = globalIdx
        updateSelectionHighlight()
      })
      btn.addEventListener('click', () => item.run())
      container.appendChild(btn)
    })
  }

  renderGroup(actionListEl, actions, 0)
  if (matches.length) {
    matchLabelEl.classList.remove('hidden')
    renderGroup(matchListEl, matches, actions.length)
  } else {
    matchLabelEl.classList.add('hidden')
    matchListEl.innerHTML = ''
  }
}

function updateSelectionHighlight() {
  const nodes = document.querySelectorAll('.spot-item')
  nodes.forEach((el, i) => el.classList.toggle('selected', i === selectedIndex))
}

function applyContext(ctx) {
  if (!ctx) return
  if (ctx.shortcut) hotkeyEl.textContent = ctx.shortcut
  latestClip = ctx.clipboardProblem || null
  if (latestClip && latestClip.code) {
    clipCodeEl.textContent = latestClip.code
    clipUrlEl.textContent = latestClip.url || ''
    clipBanner.classList.remove('hidden')
  } else {
    clipBanner.classList.add('hidden')
  }
}

document.getElementById('clip-ask').addEventListener('click', () => {
  if (!latestClip) return
  inputEl.value = `${latestClip.code} 怎么切入？`
  askMaoGuai(inputEl.value)
})

document.getElementById('clip-runner').addEventListener('click', () => {
  if (!latestClip) return
  bridge.openAction({
    type: 'drawer',
    drawer: 'runner',
    problem: latestClip,
  })
})

document.getElementById('hint-clear').addEventListener('click', () => {
  hintBox.classList.add('hidden')
})

inputEl.addEventListener('input', () => {
  selectedIndex = 0
  renderList()
})

window.addEventListener('keydown', (event) => {
  if (event.key === 'Escape') {
    event.preventDefault()
    bridge.hide()
  } else if (event.key === 'ArrowDown') {
    event.preventDefault()
    if (visibleItems.length) {
      selectedIndex = (selectedIndex + 1) % visibleItems.length
      updateSelectionHighlight()
    }
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    if (visibleItems.length) {
      selectedIndex = (selectedIndex - 1 + visibleItems.length) % visibleItems.length
      updateSelectionHighlight()
    }
  } else if (event.key === 'Enter') {
    event.preventDefault()
    const item = visibleItems[selectedIndex]
    if (item) item.run()
  }
})

bridge.onShown((ctx) => {
  applyContext(ctx)
  inputEl.value = ''
  selectedIndex = 0
  renderList()
  void refreshBackend().then(renderList)
  setTimeout(() => inputEl.focus(), 30)
})

void bridge.getContext().then((ctx) => {
  applyContext(ctx)
  renderList()
  void refreshBackend().then(renderList)
})

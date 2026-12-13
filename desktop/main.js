const {
  app,
  BrowserWindow,
  Tray,
  Menu,
  ipcMain,
  screen,
  shell,
  session,
  nativeImage,
  globalShortcut,
  clipboard,
  dialog,
} = require('electron')
const path = require('path')
const fs = require('fs')
const http = require('http')
const { spawn } = require('child_process')
const { detectToolchains, runSamples, runStressTest } = require('./local-runner')
const { createCompanionServer } = require('./companion-server')

const PORT = Number(process.env.XUNLIAN_PORT || 18080)
const BASE_URL = `http://127.0.0.1:${PORT}`
const ROOT_DIR = path.resolve(__dirname, '..')
const JAR_PATH = path.join(ROOT_DIR, 'backend', 'target', 'acm-coach-0.1.0.jar')
const ICON_PATH = path.join(__dirname, 'assets', 'icon.png')
const TRAY_PATH = path.join(__dirname, 'assets', 'tray.png')

let mainWin = null
let petWin = null
let spotlightWin = null
let tray = null
let backendProc = null
let quitting = false
let dragAnchor = null
let spotlightShortcut = 'Alt+Space'
let clipboardTimer = null
let lastClipboardText = ''
let latestClipboardProblem = null
let activeWatcher = null
let watchedPath = ''
let watchDebounce = null

const companion = createCompanionServer({
  onProblem(problem) {
    if (mainWin && !mainWin.isDestroyed()) {
      mainWin.webContents.send('companion:problem', problem)
    }
    if (petWin && !petWin.isDestroyed()) {
      petWin.showInactive()
      petWin.webContents.send('pet:coach-event', {
        type: 'companion-captured',
        problem,
      })
    }
  },
})

const singleInstance = app.requestSingleInstanceLock()
if (!singleInstance) {
  app.quit()
} else {
  app.on('second-instance', () => {
    showMainWindow()
  })
}

function checkHealth() {
  return new Promise((resolve) => {
    const req = http.get(`${BASE_URL}/api/health`, { timeout: 1200 }, (res) => {
      res.resume()
      resolve(res.statusCode === 200)
    })
    req.on('error', () => resolve(false))
    req.on('timeout', () => {
      req.destroy()
      resolve(false)
    })
  })
}

async function ensureBackend() {
  if (await checkHealth()) {
    return true
  }
  if (!fs.existsSync(JAR_PATH)) {
    console.error('Backend JAR not found:', JAR_PATH)
    return false
  }
  const javaExe = process.env.XUNLIAN_JAVA_EXE || 'java'
  backendProc = spawn(javaExe, ['-jar', JAR_PATH], {
    cwd: ROOT_DIR,
    env: { ...process.env, XUNLIAN_PORT: String(PORT) },
    stdio: 'ignore',
    windowsHide: true,
  })
  backendProc.on('exit', () => {
    backendProc = null
  })
  for (let i = 0; i < 45; i++) {
    await new Promise((r) => setTimeout(r, 500))
    if (await checkHealth()) return true
  }
  return false
}

function parseOjClipboard(raw) {
  const text = String(raw || '').trim()
  if (!text || text.length > 360) return null
  const cf = text.match(/https?:\/\/(?:www\.)?codeforces\.com\/(?:problemset\/problem|contest)\/(\d+)\/(?:problem\/)?([A-Za-z]\d?)/i)
  if (cf) {
    return {
      source: 'Codeforces',
      code: `${cf[1]}${cf[2].toUpperCase()}`,
      url: cf[0],
      name: `CF ${cf[1]}${cf[2].toUpperCase()}`,
    }
  }
  const lg = text.match(/https?:\/\/(?:www\.)?luogu\.com\.cn\/problem\/([A-Za-z0-9_]+)/i)
  if (lg) {
    return {
      source: '洛谷',
      code: lg[1].toUpperCase(),
      url: lg[0],
      name: `洛谷 ${lg[1].toUpperCase()}`,
    }
  }
  const atc = text.match(/https?:\/\/atcoder\.jp\/contests\/([^/\s]+)\/tasks\/([^/?#\s]+)/i)
  if (atc) {
    return {
      source: 'AtCoder',
      code: atc[2].toUpperCase(),
      url: atc[0],
      name: `AtCoder ${atc[2].toUpperCase()}`,
    }
  }
  return null
}

function startClipboardWatcher() {
  try {
    lastClipboardText = clipboard.readText() || ''
  } catch {
    lastClipboardText = ''
  }
  clipboardTimer = setInterval(() => {
    let text = ''
    try {
      text = clipboard.readText() || ''
    } catch {
      return
    }
    if (!text || text === lastClipboardText) return
    lastClipboardText = text
    const detected = parseOjClipboard(text)
    if (!detected) return
    latestClipboardProblem = { ...detected, detectedAt: new Date().toISOString() }
    if (mainWin && !mainWin.isDestroyed()) {
      mainWin.webContents.send('clipboard:problem', latestClipboardProblem)
    }
    if (petWin && !petWin.isDestroyed() && petWin.isVisible()) {
      petWin.webContents.send('pet:coach-event', {
        type: 'oj-detected',
        problem: latestClipboardProblem,
      })
    }
  }, 1200)
}

function createMainWindow() {
  mainWin = new BrowserWindow({
    width: 1380,
    height: 890,
    minWidth: 1020,
    minHeight: 680,
    frame: false,
    title: '循练 · ACM 竞赛训练客户端',
    icon: fs.existsSync(ICON_PATH) ? ICON_PATH : undefined,
    autoHideMenuBar: true,
    backgroundColor: '#eef2f7',
    webPreferences: {
      preload: path.join(__dirname, 'preload-main.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  })

  mainWin.loadURL(BASE_URL)

  mainWin.on('maximize', () => {
    if (mainWin && !mainWin.isDestroyed()) mainWin.webContents.send('window:maximized-changed', true)
  })
  mainWin.on('unmaximize', () => {
    if (mainWin && !mainWin.isDestroyed()) mainWin.webContents.send('window:maximized-changed', false)
  })

  mainWin.webContents.setWindowOpenHandler(({ url }) => {
    if (url.startsWith('http://') || url.startsWith('https://')) {
      shell.openExternal(url)
    }
    return { action: 'deny' }
  })

  mainWin.on('close', (event) => {
    if (!quitting) {
      event.preventDefault()
      mainWin.hide()
      if (petWin && !petWin.isDestroyed()) {
        petWin.showInactive()
        petWin.webContents.send('pet:coach-event', {
          type: 'notice',
          text: `主窗已收到托盘，按 ${spotlightShortcut} 可随时呼出全局指令岛～`,
        })
      }
    }
  })

  mainWin.on('closed', () => {
    mainWin = null
  })
}

function createSpotlightWindow() {
  spotlightWin = new BrowserWindow({
    width: 660,
    height: 458,
    show: false,
    frame: false,
    transparent: true,
    alwaysOnTop: true,
    skipTaskbar: true,
    resizable: false,
    maximizable: false,
    minimizable: false,
    fullscreenable: false,
    hasShadow: false,
    backgroundColor: '#00000000',
    webPreferences: {
      preload: path.join(__dirname, 'preload-spotlight.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  })

  spotlightWin.setAlwaysOnTop(true, 'floating')
  spotlightWin.loadFile(path.join(__dirname, 'spotlight.html'))

  spotlightWin.on('blur', () => {
    if (spotlightWin && !spotlightWin.isDestroyed() && spotlightWin.isVisible()) {
      spotlightWin.hide()
    }
  })

  spotlightWin.on('closed', () => {
    spotlightWin = null
  })
}

function toggleSpotlightWindow(forceShow) {
  if (!spotlightWin || spotlightWin.isDestroyed()) {
    createSpotlightWindow()
  }
  const shouldShow = typeof forceShow === 'boolean' ? forceShow : !spotlightWin.isVisible()
  if (!shouldShow) {
    spotlightWin.hide()
    return
  }
  const cursor = screen.getCursorScreenPoint()
  const display = screen.getDisplayNearestPoint(cursor)
  const work = display.workArea
  const [w] = spotlightWin.getSize()
  const x = Math.round(work.x + (work.width - w) / 2)
  const y = Math.round(work.y + Math.min(110, work.height * 0.14))
  spotlightWin.setPosition(x, y)
  spotlightWin.show()
  spotlightWin.focus()
  spotlightWin.webContents.send('spotlight:shown', {
    shortcut: spotlightShortcut,
    clipboardProblem: latestClipboardProblem,
  })
}

function defaultPetBounds() {
  const work = screen.getPrimaryDisplay().workArea
  const width = 344
  const height = 456
  return {
    width,
    height,
    x: Math.round(work.x + work.width - width - 16),
    y: Math.round(work.y + work.height - height - 8),
  }
}

function notifyPetVisibility() {
  const visible = !!(petWin && !petWin.isDestroyed() && petWin.isVisible())
  if (mainWin && !mainWin.isDestroyed()) {
    mainWin.webContents.send('desktop:pet-visibility', visible)
  }
}

function createPetWindow() {
  const bounds = defaultPetBounds()
  petWin = new BrowserWindow({
    ...bounds,
    transparent: true,
    frame: false,
    alwaysOnTop: true,
    skipTaskbar: true,
    resizable: false,
    maximizable: false,
    minimizable: false,
    fullscreenable: false,
    hasShadow: false,
    backgroundColor: '#00000000',
    webPreferences: {
      preload: path.join(__dirname, 'preload-pet.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  })

  petWin.setAlwaysOnTop(true, 'screen-saver')
  petWin.setIgnoreMouseEvents(true, { forward: true })
  petWin.loadFile(path.join(__dirname, 'pet.html'))
  petWin.on('show', notifyPetVisibility)
  petWin.on('hide', notifyPetVisibility)
  petWin.on('closed', () => {
    petWin = null
    notifyPetVisibility()
  })
}

function showMainWindow(hash = '') {
  if (!mainWin || mainWin.isDestroyed()) {
    createMainWindow()
  }
  if (hash) {
    mainWin.loadURL(`${BASE_URL}/#${hash.replace(/^#/, '')}`)
  }
  if (mainWin.isMinimized()) mainWin.restore()
  mainWin.show()
  mainWin.focus()
}

function dispatchMainAction(payload) {
  showMainWindow()
  const sendNow = () => {
    if (mainWin && !mainWin.isDestroyed()) {
      mainWin.webContents.send('desktop:navigate-action', payload)
    }
  }
  if (mainWin.webContents.isLoading()) {
    mainWin.webContents.once('did-finish-load', sendNow)
  } else {
    sendNow()
  }
}

function togglePetWindow() {
  if (!petWin || petWin.isDestroyed()) {
    createPetWindow()
    return
  }
  if (petWin.isVisible()) {
    petWin.hide()
  } else {
    petWin.showInactive()
  }
}

function resetPetPosition() {
  if (!petWin || petWin.isDestroyed()) {
    createPetWindow()
    return
  }
  const b = defaultPetBounds()
  petWin.setPosition(b.x, b.y)
  petWin.webContents.send('pet:edge-state', 'none')
  petWin.showInactive()
}

function registerHotkeys() {
  const candidates = ['Alt+Space', 'CommandOrControl+Shift+Space']
  for (const acc of candidates) {
    try {
      if (globalShortcut.register(acc, () => toggleSpotlightWindow())) {
        spotlightShortcut = acc
        break
      }
    } catch {
      // try next shortcut
    }
  }
  try {
    globalShortcut.register('CommandOrControl+Shift+M', () => togglePetWindow())
  } catch {
    // ignore optional pet hotkey collision
  }
}

function stopFileWatcher() {
  if (activeWatcher) {
    try {
      activeWatcher.close()
    } catch {
      // ignore
    }
    activeWatcher = null
  }
  clearTimeout(watchDebounce)
  watchedPath = ''
}

function createTray() {
  const icon = fs.existsSync(TRAY_PATH)
    ? nativeImage.createFromPath(TRAY_PATH)
    : fs.existsSync(ICON_PATH)
      ? nativeImage.createFromPath(ICON_PATH).resize({ width: 20, height: 20 })
      : nativeImage.createEmpty()
  tray = new Tray(icon)
  tray.setToolTip('循练 · ACM 桌面客户端与毛怪伴侣')

  const buildMenu = () =>
    Menu.buildFromTemplate([
      { label: '打开循练主窗口', click: () => showMainWindow() },
      { label: `全局指令岛 (${spotlightShortcut})`, click: () => toggleSpotlightWindow(true) },
      { label: '打开本地 g++ 对拍台', click: () => dispatchMainAction({ type: 'drawer', drawer: 'runner' }) },
      { type: 'separator' },
      { label: '显示 / 隐藏毛怪桌宠', click: () => togglePetWindow() },
      { label: '毛怪回到桌面右下角', click: () => resetPetPosition() },
      {
        label: '让毛怪举气球打招呼',
        click: () => {
          if (petWin && !petWin.isDestroyed()) {
            petWin.showInactive()
            petWin.webContents.send('pet:coach-event', {
              type: 'celebrate',
              text: '毛怪报到！举着 AC 气球随时待命～',
            })
          }
        },
      },
      { type: 'separator' },
      {
        label: '退出循练',
        click: () => {
          quitting = true
          app.quit()
        },
      },
    ])

  tray.setContextMenu(buildMenu())
  tray.on('click', () => showMainWindow())
}

/* ==================== IPC Handlers ==================== */
ipcMain.on('window:minimize', () => {
  if (mainWin && !mainWin.isDestroyed()) mainWin.minimize()
})
ipcMain.on('window:toggle-maximize', () => {
  if (!mainWin || mainWin.isDestroyed()) return
  if (mainWin.isMaximized()) mainWin.unmaximize()
  else mainWin.maximize()
})
ipcMain.on('window:close', () => {
  if (mainWin && !mainWin.isDestroyed()) mainWin.close()
})
ipcMain.handle('window:is-maximized', () => !!(mainWin && !mainWin.isDestroyed() && mainWin.isMaximized()))

ipcMain.on('desktop:toggle-pet', () => togglePetWindow())
ipcMain.handle('desktop:pet-visible', () => !!(petWin && !petWin.isDestroyed() && petWin.isVisible()))
ipcMain.on('desktop:open-spotlight', () => toggleSpotlightWindow(true))
ipcMain.handle('desktop:spotlight-shortcut', () => spotlightShortcut)

ipcMain.on('desktop:notify-event', (_event, payload) => {
  if (petWin && !petWin.isDestroyed()) {
    petWin.webContents.send('pet:coach-event', payload || { type: 'celebrate' })
  }
})

ipcMain.on('spotlight:hide', () => {
  if (spotlightWin && !spotlightWin.isDestroyed()) spotlightWin.hide()
})
ipcMain.handle('spotlight:context', () => ({
  shortcut: spotlightShortcut,
  clipboardProblem: latestClipboardProblem,
}))
ipcMain.on('spotlight:action', (_event, payload) => {
  if (spotlightWin && !spotlightWin.isDestroyed()) spotlightWin.hide()
  dispatchMainAction(payload)
})

/* ==================== Local Runner & Companion IPC ==================== */
ipcMain.handle('runner:toolchains', () => detectToolchains())
ipcMain.handle('runner:run', async (_event, req) => {
  const res = await runSamples(req || {})
  if (res.ok && res.allPassed && petWin && !petWin.isDestroyed()) {
    petWin.webContents.send('pet:coach-event', {
      type: 'celebrate',
      text: `本地对拍全部 ${res.totalCount} 组样例 AC！快去提交拿绿气球！`,
    })
  }
  return res
})

ipcMain.handle('runner:stress', async (_event, req) => {
  const res = await runStressTest(req || {})
  if (petWin && !petWin.isDestroyed()) {
    if (res.ok && res.allPassed) {
      petWin.webContents.send('pet:coach-event', {
        type: 'celebrate',
        text: `暴力随机对拍 ${res.totalRounds} 组零反例全通过！可以放心交题啦！`,
      })
    } else if (res.ok && res.hackCase) {
      petWin.webContents.send('pet:coach-event', {
        type: 'notice',
        text: `第 ${res.hackCase.round} 组抓到 Hack 反例 (${res.hackCase.verdict})！省下一发罚时！`,
      })
    }
  }
  return res
})

ipcMain.handle('runner:pick-file', async () => {
  const result = await dialog.showOpenDialog(mainWin || undefined, {
    title: '选择本地代码文件进行实时对拍',
    properties: ['openFile'],
    filters: [
      { name: 'ACM 源码', extensions: ['cpp', 'cc', 'cxx', 'c', 'py', 'java'] },
      { name: '所有文件', extensions: ['*'] },
    ],
  })
  if (result.canceled || !result.filePaths.length) return null
  const filePath = result.filePaths[0]
  const content = fs.readFileSync(filePath, 'utf8')
  const ext = path.extname(filePath).toLowerCase()
  const language = ext === '.py' ? 'python' : ext === '.java' ? 'java' : 'cpp'
  return { path: filePath, name: path.basename(filePath), content, language }
})

ipcMain.handle('runner:read-file', (_event, filePath) => {
  if (!filePath || typeof filePath !== 'string' || !fs.existsSync(filePath)) return null
  return { path: filePath, content: fs.readFileSync(filePath, 'utf8') }
})

ipcMain.handle('runner:watch-file', (_event, filePath) => {
  stopFileWatcher()
  if (!filePath || typeof filePath !== 'string' || !fs.existsSync(filePath)) {
    return { watching: false, path: '' }
  }
  watchedPath = filePath
  try {
    activeWatcher = fs.watch(filePath, () => {
      clearTimeout(watchDebounce)
      watchDebounce = setTimeout(() => {
        try {
          if (!fs.existsSync(watchedPath)) return
          const content = fs.readFileSync(watchedPath, 'utf8')
          if (mainWin && !mainWin.isDestroyed()) {
            mainWin.webContents.send('runner:file-changed', {
              path: watchedPath,
              name: path.basename(watchedPath),
              content,
              updatedAt: new Date().toISOString(),
            })
          }
        } catch {
          // ignore transient editor save lock
        }
      }, 180)
    })
    return { watching: true, path: watchedPath }
  } catch (err) {
    return { watching: false, path: '', error: err.message }
  }
})

ipcMain.handle('runner:unwatch-file', () => {
  stopFileWatcher()
  return { watching: false }
})

ipcMain.handle('companion:status', () => companion.getStatus())
ipcMain.handle('companion:simulate', () => companion.simulateDemoCapture())

/* ==================== Pet IPC ==================== */
ipcMain.on('pet:set-ignore-mouse', (_event, ignore) => {
  if (petWin && !petWin.isDestroyed()) {
    petWin.setIgnoreMouseEvents(!!ignore, { forward: true })
  }
})

ipcMain.on('pet:drag-start', () => {
  if (!petWin || petWin.isDestroyed()) return
  const cursor = screen.getCursorScreenPoint()
  const [winX, winY] = petWin.getPosition()
  dragAnchor = { dx: cursor.x - winX, dy: cursor.y - winY }
})

ipcMain.on('pet:drag-move', () => {
  if (!petWin || petWin.isDestroyed() || !dragAnchor) return
  const cursor = screen.getCursorScreenPoint()
  petWin.setPosition(Math.round(cursor.x - dragAnchor.dx), Math.round(cursor.y - dragAnchor.dy))
})

ipcMain.on('pet:drag-end', () => {
  dragAnchor = null
  if (!petWin || petWin.isDestroyed()) return
  const [x, y] = petWin.getPosition()
  const [w, h] = petWin.getSize()
  const display = screen.getDisplayNearestPoint({ x: x + w / 2, y: y + h / 2 })
  const work = display.workArea
  let edge = 'none'
  if (x + w >= work.x + work.width - 24) {
    edge = 'right'
    petWin.setPosition(work.x + work.width - w + 10, Math.min(Math.max(y, work.y), work.y + work.height - h))
  } else if (x <= work.x + 24) {
    edge = 'left'
    petWin.setPosition(work.x - 10, Math.min(Math.max(y, work.y), work.y + work.height - h))
  }
  petWin.webContents.send('pet:edge-state', edge)
})

ipcMain.on('pet:open-main', (_event, hash) => showMainWindow(hash))
ipcMain.on('pet:action', (_event, payload) => dispatchMainAction(payload))
ipcMain.on('pet:hide', () => {
  if (petWin && !petWin.isDestroyed()) petWin.hide()
})
ipcMain.on('pet:open-external', (_event, url) => {
  if (typeof url === 'string' && (url.startsWith('http://') || url.startsWith('https://'))) {
    shell.openExternal(url)
  }
})

ipcMain.handle('pet:api', async (_event, { path: apiPath, method, body }) => {
  const url = `${BASE_URL}/api${apiPath.startsWith('/') ? apiPath : '/' + apiPath}`
  const opts = {
    method: method || 'GET',
    credentials: 'include',
    headers: { 'Content-Type': 'application/json' },
  }
  if (body !== undefined && method !== 'GET') {
    opts.body = JSON.stringify(body)
  }
  const resp = await session.defaultSession.fetch(url, opts)
  const text = await resp.text()
  const data = text ? JSON.parse(text) : null
  if (!resp.ok) {
    throw new Error((data && data.message) || `HTTP ${resp.status}`)
  }
  return data
})

app.whenReady().then(async () => {
  await ensureBackend()
  companion.start()
  registerHotkeys()
  startClipboardWatcher()
  createTray()
  createMainWindow()
  createPetWindow()
  createSpotlightWindow()
})

app.on('will-quit', () => {
  globalShortcut.unregisterAll()
  clearInterval(clipboardTimer)
  stopFileWatcher()
  companion.stop()
})

app.on('before-quit', () => {
  quitting = true
  if (backendProc && !backendProc.killed) {
    try {
      backendProc.kill()
    } catch {
      // ignore
    }
  }
})

app.on('window-all-closed', () => {
  if (quitting) app.quit()
})

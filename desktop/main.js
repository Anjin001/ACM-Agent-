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
const { createHash, randomUUID } = require('node:crypto')
const http = require('http')
const { spawn } = require('child_process')
const { detectToolchains, runSamples, runStressTest } = require('./local-runner')
const { createCompanionServer } = require('./companion-server')
const {
  DEFAULT_WORKSPACE_ROOT,
  prepareProblemWorkspace,
  parseMetaForFile,
} = require('./ide-workspace')
const { createOjSubmitter } = require('./oj-submitter')
const { createTemplateStore } = require('./template-store')

const PORT = Number(process.env.XUNLIAN_PORT || 18082)
if (!Number.isInteger(PORT) || PORT < 1024 || PORT > 65535) throw new Error('Invalid XUNLIAN_PORT')
const SMOKE_HIDDEN = process.env.XUNLIAN_DESKTOP_SMOKE === '1'
// Interactive QA runs against an isolated profile without registering shortcuts or reading the clipboard.
const PREVIEW = process.env.XUNLIAN_DESKTOP_SMOKE === 'preview'
const BASE_URL = `http://127.0.0.1:${PORT}`
// Revalidate the HTML entry on each launch without clearing user data or hashed assets.
const CLIENT_URL = `${BASE_URL}/?launch=${Date.now()}`
const ROOT_DIR = path.resolve(__dirname, '..')
const JAR_PATH = path.join(ROOT_DIR, 'backend', 'target', 'acm-coach.jar')
const desktopProfile = path.resolve(process.env.XUNLIAN_DESKTOP_PROFILE || path.join(ROOT_DIR, 'data', 'desktop-profile'))
fs.mkdirSync(desktopProfile, { recursive: true })
app.setPath('userData', desktopProfile)
const ICON_PATH = path.join(__dirname, 'assets', 'icon.png')
const TRAY_PATH = path.join(__dirname, 'assets', 'tray.png')
const templateStore = createTemplateStore({
  filePath: path.join(SMOKE_HIDDEN ? desktopProfile : path.join(ROOT_DIR, 'data'), 'cpp-templates.json'),
})

const PET_WIDTH = 388
const PET_HEIGHT = 592

let mainWin = null
let petWin = null
let spotlightWin = null
let tray = null
let backendProc = null
let quitting = false
let dragAnchor = null
let dragTimer = null
let spotlightShortcut = 'Alt+Space'
let clipboardTimer = null
let lastClipboardText = ''
let latestClipboardProblem = null
let activeWatcher = null
let watchedPath = ''
let watchDebounce = null
let ideWorkspaceWatcher = null
let ideWorkspaceDebounce = null
let ideWorkspaceRoot = process.env.XUNLIAN_IDE_WORKSPACE_ROOT || DEFAULT_WORKSPACE_ROOT
let activeIdeContext = null
let ideContextVersion = 0
let accountEpoch = 0
// The same small recognizer serves the IDE, the editor and the local test drawer.
const ideDiagnosis = import('./ide-diagnosis.mjs').then(({ createIdeDiagnosis }) =>
  createIdeDiagnosis(backendApi, diagnosis => {
    if (mainWin && !mainWin.isDestroyed()) mainWin.webContents.send('desktop:navigate-action', { type: 'diagnosis', diagnosis })
  }, () => accountEpoch)
).catch(() => null)
let lastSubmitOutcome = null
const pendingSaveResolvers = new Map()

async function backendApi(apiPath, method = 'GET', body = undefined) {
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
    const err = new Error((data && data.message) || `HTTP ${resp.status}`)
    err.statusCode = resp.status
    throw err
  }
  return data
}

function sameIdePath(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || !a || !b) return false
  return path.relative(a, b) === ''
}

function currentIdeTarget(ctx) {
  return !!ctx && !!activeIdeContext && ctx.accountEpoch === accountEpoch &&
    ctx.problemId === activeIdeContext.problemId && ctx.taskId === activeIdeContext.taskId &&
    sameIdePath(ctx.filePath, activeIdeContext.filePath)
}

function stillCurrent(ctx, source) {
  if (!currentIdeTarget(ctx) || activeIdeContext.dirty) return false
  try { return fs.readFileSync(ctx.filePath, 'utf8') === source } catch { return false }
}

function sourceDigest(code) {
  return createHash('sha256').update(code).digest('hex')
}

// A completed check authorizes actions on one saved revision only.
function matchesCheck(ctx, checkId, code) {
  if (!checkId || ctx?.lastCheck?.id !== checkId || ctx.dirty) return false
  try {
    return ctx.checkedDigest === sourceDigest(code ?? fs.readFileSync(ctx.filePath, 'utf8'))
  } catch {
    return false
  }
}

function sanitizeIdeContext(ctx) {
  if (!ctx) return null
  return {
    problemId: ctx.problemId || '',
    taskId: ctx.taskId || '',
    platform: ctx.platform || 'CF',
    code: ctx.code || '',
    title: ctx.title || '',
    url: ctx.url || '',
    filePath: ctx.filePath || '',
    fileName: ctx.fileName || (ctx.filePath ? path.basename(ctx.filePath) : 'main.cpp'),
    timeLimitMs: ctx.timeLimitMs || 2000,
    memoryLimitMb: ctx.memoryLimitMb || 256,
    sampleCount: Array.isArray(ctx.samples) ? ctx.samples.length : 0,
    dirty: !!ctx.dirty,
    editor: ctx.editor || 'workspace',
    updatedAt: ctx.updatedAt || new Date().toISOString(),
    lastCheck: ctx.lastCheck || null,
  }
}

function broadcastIdeContext() {
  const safe = sanitizeIdeContext(activeIdeContext)
  if (petWin && !petWin.isDestroyed()) {
    petWin.webContents.send('pet:ide-context', safe)
  }
  companion.broadcastIdeEvent('active-context', safe || {})
}

async function hydrateIdeContext(incoming) {
  if (!incoming) return null
  const filePath = incoming.filePath || activeIdeContext?.filePath || ''
  const parsed = filePath ? parseMetaForFile(filePath, incoming.content || null) : null
  const sameFile = sameIdePath(filePath, activeIdeContext?.filePath)
  // A new unbound file in the watched directory must not inherit the last exercise.
  if (!sameFile && !parsed && !incoming.problemId && !incoming.code) return null
  const boundTask = incoming.taskId || parsed?.taskId || ''
  const declared = !!(boundTask || (incoming.content && /@xunlian\s+problemId:/.test(incoming.content.slice(0,500))))
  const merged = {
    problemId: incoming.problemId || parsed?.problemId || (sameFile ? activeIdeContext?.problemId : '') || '',
    taskId: boundTask || (sameFile ? activeIdeContext?.taskId : '') || '',
    accountEpoch,
    traceLinked: declared && !!(incoming.problemId || parsed?.problemId),
    platform: (incoming.platform || parsed?.platform || 'CF').toUpperCase(),
    code: (incoming.code || parsed?.code || '').toUpperCase(),
    title: incoming.title || parsed?.title || incoming.code || '',
    url: incoming.url || parsed?.url || '',
    filePath,
    fileName: incoming.fileName || parsed?.fileName || (filePath ? path.basename(filePath) : 'main.cpp'),
    timeLimitMs: Number(incoming.timeLimitMs) || parsed?.timeLimitMs || 2000,
    memoryLimitMb: Number(incoming.memoryLimitMb) || parsed?.memoryLimitMb || 256,
    samples: Array.isArray(incoming.samples) && incoming.samples.length
      ? incoming.samples
      : (parsed?.samples || []),
    dirty: !!incoming.dirty,
    contentSnapshot: typeof incoming.content === 'string' ? incoming.content : null,
    editor: incoming.editor || 'vscode',
    updatedAt: new Date().toISOString(),
    lastCheck: null,
  }
  if (!merged.problemId && !merged.code) return null
  const version = ++ideContextVersion

  // If samples/metadata missing, try enriching once from backend statement API
  if ((!merged.samples.length || !merged.url) && (merged.problemId || merged.code)) {
    try {
      const key = merged.problemId || merged.code
      const data = await backendApi(`/ide/problems/${encodeURIComponent(key)}/statement`, 'GET')
      if (data?.problem) {
        merged.problemId = data.problem.id || merged.problemId
        merged.platform = (data.problem.platform || merged.platform).toUpperCase()
        merged.code = (data.problem.code || merged.code).toUpperCase()
        merged.title = data.problem.title || merged.title
        merged.url = data.problem.url || merged.url
      }
      if (data?.statement) {
        merged.timeLimitMs = Number(data.statement.timeLimitMs) || merged.timeLimitMs
        merged.memoryLimitMb = Number(data.statement.memoryLimitMb) || merged.memoryLimitMb
        if (Array.isArray(data.statement.samples) && data.statement.samples.length) {
          merged.samples = data.statement.samples.map((s) => ({
            input: String(s.input ?? ''),
            expected: String(s.output ?? s.expected ?? ''),
          }))
        }
      }
    } catch {
      // keep local metadata
    }
  }

  // An older statement fetch must not take over after a newer editor selection.
  if (merged.accountEpoch !== accountEpoch || version !== ideContextVersion) return null
  if (!merged.dirty && currentIdeTarget(merged) &&
      matchesCheck(activeIdeContext, activeIdeContext.lastCheck?.id, merged.contentSnapshot)) {
    merged.lastCheck = activeIdeContext.lastCheck
    merged.checkedDigest = activeIdeContext.checkedDigest
  } else {
    lastSubmitOutcome = null
  }
  activeIdeContext = merged
  if (merged.traceLinked && !merged.dirty && merged.contentSnapshot) {
    void ideDiagnosis.then(trace => trace?.saved(merged, merged.contentSnapshot))
  }
  broadcastIdeContext()
  return activeIdeContext
}

async function openProblemWorkspace({ problemId, taskId = '', launchVsCode = false, rootDir = '', overwrite = false, templateId = '' }) {
  const owner = accountEpoch
  const data = await backendApi(`/ide/problems/${encodeURIComponent(problemId)}/statement`, 'GET')
  if (owner !== accountEpoch) throw new Error('账号已切换，请重新打开题目。')
  const problem = data.problem
  const statement = data.statement
  const targetRoot = rootDir || ideWorkspaceRoot
  const rendered = templateStore.renderStarterCode({ problem, taskId, templateId })
  const prep = prepareProblemWorkspace({
    problem,
    statement,
    taskId,
    rootDir: targetRoot,
    overwrite: !!overwrite,
    starterCode: rendered.code,
  })
  await hydrateIdeContext({
    problemId: problem.id,
    taskId,
    platform: problem.platform,
    code: problem.code,
    title: problem.title,
    url: problem.url,
    filePath: prep.codePath,
    fileName: path.basename(prep.codePath),
    timeLimitMs: prep.meta.timeLimitMs,
    memoryLimitMb: prep.meta.memoryLimitMb,
    samples: prep.meta.samples,
    dirty: false,
    editor: launchVsCode ? 'vscode' : 'workspace',
  })

  if (launchVsCode) {
    try {
      const child = spawn(process.platform === 'win32' ? 'code.cmd' : 'code', ['-r', prep.workspaceRoot, prep.codePath], {
        detached: true,
        stdio: 'ignore',
        windowsHide: true,
      })
      child.on('error', () => {
        shell.openPath(prep.codePath)
      })
      child.unref()
    } catch {
      shell.openPath(prep.codePath)
    }
  }

  return {
    ok: true,
    problem,
    statement,
    taskId,
    ...prep,
  }
}

function requestIdeSave(filePath) {
  if (!filePath || companion.getIdeClientCount() === 0) return Promise.resolve(null)
  return new Promise((resolve) => {
    const requestId = `save-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`
    const timer = setTimeout(() => {
      pendingSaveResolvers.delete(requestId)
      resolve(null)
    }, 1100)
    pendingSaveResolvers.set(requestId, (payload) => {
      if (!sameIdePath(filePath, payload?.filePath)) return
      clearTimeout(timer)
      pendingSaveResolvers.delete(requestId)
      resolve(payload)
    })
    companion.broadcastIdeEvent('request-save', { requestId, filePath })
  })
}

async function runPetSubmitCheck(options = {}) {
  let ctx = activeIdeContext
  if (!ctx && options?.problemId) {
    await openProblemWorkspace({ problemId: options.problemId, taskId: options.taskId || '' })
    ctx = activeIdeContext
  }
  if (!ctx) {
    return {
      ok: false,
      stage: 'no-context',
      message: '毛怪还没锁定你在写的题目！先在 VS Code 侧边栏点开一道训练题，或在本地工作区保存 .cpp 文件吧～',
    }
  }

  // Only compile the file selected at the start of this check. Never compile another
  // editor's active buffer or silently reuse cached text after an empty/failed save.
  const changed = () => {
    const message = '题目或代码已变更，请保存当前解法后重新评测。'
    companion.broadcastIdeEvent('submit-progress', { stage: 'cancelled', code: ctx.code, text: message })
    return { ok: false, stage: 'target-changed', message }
  }
  if (options.target && !currentIdeTarget({ ...options.target, accountEpoch })) return changed()
  const ack = await requestIdeSave(ctx.filePath)
  if (!currentIdeTarget(ctx)) return changed()
  if ((ack && ack.saved !== true) || (!ack && (ctx.dirty || activeIdeContext.dirty))) {
    return { ok: false, stage: 'save', message: '未能确认代码已保存，请在 VS Code 保存后重试。' }
  }
  let latestCode
  try {
    latestCode = fs.readFileSync(ctx.filePath, 'utf8')
  } catch {
    return { ok: false, stage: 'read', message: '无法读取当前题目的代码文件，请检查文件路径后重试。' }
  }
  if (ctx !== activeIdeContext && activeIdeContext.dirty) return changed()
  ctx = activeIdeContext
  if (ack?.saved) ctx.dirty = false
  if (!latestCode || !latestCode.trim()) {
    return {
      ok: false,
      stage: 'empty-code',
      message: '代码文件是空的，先敲几行 C++ 再点毛怪提交呀！',
      context: sanitizeIdeContext(ctx),
    }
  }

  // Ensure samples are populated
  if (!ctx.samples || !ctx.samples.length) {
    await hydrateIdeContext({ ...ctx, content: latestCode })
    if (!stillCurrent(ctx, latestCode)) return changed()
    ctx = activeIdeContext
  }

  companion.broadcastIdeEvent('submit-progress', {
    stage: 'checking',
    problemId: ctx.problemId,
    code: ctx.code,
    platform: ctx.platform,
    text: `毛怪正在为 ${ctx.platform} ${ctx.code} 编译并跑本地样例 + 防罚时代码检查…`,
  })

  // 1. Local C++ sample check
  let sampleResult = {
    ok: true,
    stage: 'skipped',
    allPassed: false,
    passedCount: 0,
    totalCount: 0,
    compileMs: 0,
    message: '暂无公开样例，未核对输出，请自行确认后再提交。',
    results: [],
  }
  if (ctx.samples && ctx.samples.length > 0) {
    sampleResult = await runSamples({
      language: 'cpp',
      code: latestCode,
      tests: ctx.samples,
      timeLimitMs: ctx.timeLimitMs || 2000,
    })
  }

  if (!stillCurrent(ctx, latestCode)) return changed()
  void ideDiagnosis.then(trace => trace?.checked(ctx, latestCode, sampleResult))

  // 2. Local lint only. AI diagnosis uses the redacted trace above, never this IDE buffer.
  let reviewResult = null
  try {
    reviewResult = await backendApi('/code/precheck', 'POST', {
      taskId: ctx.taskId || null,
      problemId: ctx.problemId || null,
      files: [{ name: ctx.fileName || 'main.cpp', content: latestCode }],
    })
  } catch {
    reviewResult = null
  }

  const findings = Array.isArray(reviewResult?.findings) ? reviewResult.findings : []
  const highFindings = findings.filter((f) => f.severity === 'high')
  const firstFail = Array.isArray(sampleResult.results)
    ? sampleResult.results.find((r) => r.verdict !== 'AC' && r.verdict !== 'DONE')
    : null

  const passedLocal = !!(sampleResult.ok && sampleResult.allPassed)
  const localVerdict = !sampleResult.ok
    ? (sampleResult.stage === 'compile' ? 'CE' : 'ERR')
    : (sampleResult.allPassed ? 'AC' : (firstFail?.verdict || '未核对'))

  const summaryPayload = {
    ok: true,
    passedLocal,
    localVerdict,
    compileMs: sampleResult.compileMs || 0,
    compilerError: sampleResult.compilerError || '',
    sampleMessage: sampleResult.message || '',
    passedCount: sampleResult.passedCount || 0,
    totalCount: sampleResult.totalCount || 0,
    firstFail: firstFail
      ? {
          index: firstFail.index,
          verdict: firstFail.verdict,
          expected: String(firstFail.expected || '').slice(0, 140),
          actual: String(firstFail.actual || '').slice(0, 140),
          elapsedMs: firstFail.elapsedMs,
        }
      : null,
    findingsCount: findings.length,
    highFindingsCount: highFindings.length,
    topFindings: findings.slice(0, 3).map((f) => ({
      line: f.line,
      severity: f.severity,
      kind: f.kind,
      message: f.message,
      suggestion: f.suggestion,
    })),
    reviewSummary: reviewResult?.summary || '',
    codeLength: latestCode.length,
    checkedAt: new Date().toISOString(),
  }

  if (!stillCurrent(ctx, latestCode)) return changed()
  ctx = activeIdeContext
  // Keep a flat snapshot. Embedding the prior context here would grow on each re-run.
  ctx.lastCheck = { ...summaryPayload, id: randomUUID() }
  ctx.checkedDigest = sourceDigest(latestCode)
  summaryPayload.context = sanitizeIdeContext(ctx)
  lastSubmitOutcome = summaryPayload
  broadcastIdeContext()
  companion.broadcastIdeEvent('submit-progress', {
    stage: passedLocal ? 'local-passed' : 'local-failed',
    autoSubmitOj: options?.autoSubmitOj !== false,
    problemId: ctx.problemId,
    code: ctx.code,
    platform: ctx.platform,
    localVerdict,
    compileMs: summaryPayload.compileMs,
    compilerError: summaryPayload.compilerError ? summaryPayload.compilerError.slice(0, 260) : '',
    sampleMessage: summaryPayload.sampleMessage,
    passedCount: summaryPayload.passedCount,
    totalCount: summaryPayload.totalCount,
    firstFail: summaryPayload.firstFail,
    findingsCount: summaryPayload.findingsCount,
    topFindings: summaryPayload.topFindings,
  })

  if (passedLocal && options?.autoSubmitOj !== false) {
    const result = await launchOjSubmitFromPet({ silent: true }, { ctx, code: latestCode })
    if (result?.stage === 'target-changed') return changed()
    summaryPayload.autoOjLaunched = !!result?.ok
    if (!result?.ok) summaryPayload.ojError = result?.error || '未启动原站提交。'
  }

  return summaryPayload
}

async function launchOjSubmitFromPet({ silent = true, checkId } = {}, verified = null) {
  const ctx = verified?.ctx || activeIdeContext
  if (!ctx) {
    return { ok: false, error: '当前没有锁定的题目' }
  }
  const id = verified ? ctx.lastCheck?.id : checkId
  const changed = { ok: false, stage: 'target-changed', error: '题目或代码已变更，请重新评测。' }
  if (!matchesCheck(ctx, id, verified?.code)) return changed
  let code = verified?.code
  if (!verified) {
    try {
      code = fs.readFileSync(ctx.filePath, 'utf8')
    } catch {
      return { ok: false, error: '无法读取当前解法，请检查文件路径。' }
    }
  }
  if (!code?.trim()) {
    return { ok: false, error: '读取代码失败，请先保存文件' }
  }
  let handle = ''
  try {
    const tasksData = await backendApi('/ide/tasks', 'GET')
    handle = tasksData?.handle || ''
  } catch {
    // ignore
  }
  if (!stillCurrent(ctx, code) || !matchesCheck(activeIdeContext, id, code)) return changed
  return ojSubmitter.openSubmit({
    problem: {
      accountEpoch,
      checkId: id,
      traceLinked: !!ctx.traceLinked,
      id: ctx.problemId,
      platform: ctx.platform,
      code: ctx.code,
      title: ctx.title,
      url: ctx.url,
    },
    code,
    handle,
    localCheck: ctx.lastCheck,
    taskId: ctx.taskId || '',
    silent,
  })
}

async function recordSubmitToBackend({ markCompleted = true, ojPlatform = '', ojVerdict = '', ojSubmissionUrl = '', note = '' } = {}, ctx = activeIdeContext) {
  if (!ctx) return { ok: false, error: '当前没有锁定的题目' }
  const check = ctx.lastCheck || {}
  const res = await backendApi('/ide/submit-record', 'POST', {
    taskId: ctx.taskId || '',
    problemId: ctx.problemId || ctx.code,
    mode: ojVerdict ? 'local+oj' : 'local',
    localVerdict: check.localVerdict || '未核对',
    passedSamples: check.passedCount || 0,
    totalSamples: check.totalCount || 0,
    findingsCount: check.findingsCount || 0,
    reviewSummary: check.reviewSummary || '',
    ojPlatform,
    ojVerdict,
    ojSubmissionUrl,
    minutes: null,
    markCompleted: !!markCompleted,
    note: note || '',
  })
  companion.broadcastIdeEvent('tasks-updated', {
    problemId: ctx.problemId,
    taskId: ctx.taskId,
    taskUpdated: !!res.taskUpdated,
    ojVerdict,
  })
  if (mainWin && !mainWin.isDestroyed()) {
    mainWin.webContents.send('desktop:navigate-action', { type: 'refresh-state' })
  }
  return res
}

function startIdeWorkspaceWatcher() {
  clearTimeout(ideWorkspaceDebounce)
  if (ideWorkspaceWatcher) {
    try {
      ideWorkspaceWatcher.close()
    } catch {
      // ignore
    }
    ideWorkspaceWatcher = null
  }
  try {
    fs.mkdirSync(ideWorkspaceRoot, { recursive: true })
    ideWorkspaceWatcher = fs.watch(ideWorkspaceRoot, { recursive: true }, (_eventType, filename) => {
      if (!filename || !/\.(cpp|cc|cxx)$/i.test(filename)) return
      const fullPath = path.join(ideWorkspaceRoot, filename)
      clearTimeout(ideWorkspaceDebounce)
      const version = ideContextVersion
      ideWorkspaceDebounce = setTimeout(() => {
        // An explicit editor selection takes precedence over an older disk notification.
        if (version !== ideContextVersion || !fs.existsSync(fullPath)) return
        void hydrateIdeContext({
          filePath: fullPath,
          dirty: false,
          editor: companion.getIdeClientCount() > 0 ? 'vscode' : 'workspace',
        })
      }, 260)
    })
  } catch {
    // ignore watch error on platforms lacking recursive watch
  }
}

const ojSubmitter = createOjSubmitter({
  iconPath: fs.existsSync(ICON_PATH) ? ICON_PATH : undefined,
  backendApi,
  isCheckCurrent: id => matchesCheck(activeIdeContext, id),
  onStatus(status) {
    if (petWin && !petWin.isDestroyed()) {
      petWin.showInactive()
      petWin.webContents.send('pet:oj-status', status)
    }
    companion.broadcastIdeEvent('oj-status', status)
  },
  async onVerdict(verdict, localCheck) {
    // The editor may have switched problems while the judge was running.
    const submitted = verdict.problem
    if (!submitted?.id || submitted.accountEpoch !== accountEpoch) return
    const ctx = {
      problemId: submitted.id, taskId: verdict.taskId || '',
      lastCheck: localCheck,
    }
    void ideDiagnosis.then(trace => trace?.judged({ ...ctx, accountEpoch: submitted.accountEpoch,
      traceLinked: !!submitted.traceLinked }, verdict.verdict))
    let receipt
    try {
      receipt = await recordSubmitToBackend({
        markCompleted: !!verdict.accepted,
        ojPlatform: verdict.platform,
        ojVerdict: verdict.verdict,
        ojSubmissionUrl: verdict.submissionUrl || '',
      }, ctx)
    } catch {
      // The platform result remains useful even when the local record failed.
    }
    if (submitted.accountEpoch !== accountEpoch) return
    const enriched = {
      ...verdict, saved: !!receipt?.ok, taskUpdated: !!receipt?.taskUpdated,
      petReward: Number(receipt?.petReward || 0),
    }
    if (petWin && !petWin.isDestroyed()) {
      petWin.showInactive()
      petWin.webContents.send('pet:oj-verdict', enriched)
    }
    companion.broadcastIdeEvent('oj-verdict', enriched)
  },
})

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
  async ideHandler({ method, pathname, body, sseClientCount }) {
    if (pathname === '/ide/health' && method === 'GET') {
      return {
        ok: true,
        service: 'xunlian-ide-bridge',
        workspaceRoot: ideWorkspaceRoot,
        ideClients: sseClientCount,
        activeContext: sanitizeIdeContext(activeIdeContext),
        lastSubmitOutcome,
      }
    }
    if (pathname === '/ide/tasks' && method === 'GET') {
      const data = await backendApi('/ide/tasks', 'GET')
      return {
        ...data,
        workspaceRoot: ideWorkspaceRoot,
        activeContext: sanitizeIdeContext(activeIdeContext),
      }
    }
    const stmtMatch = pathname.match(/^\/ide\/problem\/([^/]+)\/statement$/)
    if (stmtMatch && method === 'GET') {
      const key = decodeURIComponent(stmtMatch[1])
      return await backendApi(`/ide/problems/${encodeURIComponent(key)}/statement`, 'GET')
    }
    if (pathname === '/ide/open' && method === 'POST') {
      if (!body?.problemId) {
        const err = new Error('缺少 problemId')
        err.statusCode = 400
        throw err
      }
      if (body.workspaceRoot && typeof body.workspaceRoot === 'string') {
        ideWorkspaceRoot = body.workspaceRoot
        startIdeWorkspaceWatcher()
      }
      return await openProblemWorkspace({
        problemId: body.problemId,
        taskId: body.taskId || '',
        launchVsCode: false,
        rootDir: body.workspaceRoot || ideWorkspaceRoot,
        overwrite: !!body.overwrite,
        templateId: body.templateId || '',
      })
    }
    if (pathname === '/ide/templates' && method === 'GET') {
      return { ok: true, ...templateStore.list() }
    }
    if (pathname === '/ide/templates' && method === 'POST') {
      const res = templateStore.saveTemplate(body || {})
      companion.broadcastIdeEvent('templates-updated', { activeStarterId: res.data.activeStarterId })
      return res
    }
    const delTplMatch = pathname.match(/^\/ide\/templates\/([^/]+)$/)
    if (delTplMatch && method === 'DELETE') {
      const id = decodeURIComponent(delTplMatch[1])
      const res = templateStore.deleteTemplate(id)
      companion.broadcastIdeEvent('templates-updated', { activeStarterId: res.data.activeStarterId })
      return res
    }
    if (pathname === '/ide/templates/default-starter' && method === 'POST') {
      const res = templateStore.setDefaultStarter(body || {})
      companion.broadcastIdeEvent('templates-updated', { activeStarterId: res.activeStarterId })
      return res
    }
    if (pathname === '/ide/templates/reset' && method === 'POST') {
      const res = templateStore.resetOfficialTemplate(body?.id || '')
      companion.broadcastIdeEvent('templates-updated', { activeStarterId: res.data.activeStarterId })
      return res
    }
    if (pathname === '/ide/templates/render-starter' && method === 'POST') {
      // Require the editor's own binding; never borrow another tab's task or problem.
      const problem = body?.problem
      if (!problem?.id && !problem?.code) throw new Error('请先打开已绑定的题目文件')
      const rendered = templateStore.renderStarterCode({
        problem,
        taskId: body?.taskId || '',
        templateId: body?.templateId || '',
        draftCode: body?.draftCode,
      })
      return { ok: true, ...rendered }
    }
    if (pathname === '/ide/active' && method === 'POST') {
      if (body?.clear) {
        ideContextVersion++
        activeIdeContext = null
        lastSubmitOutcome = null
        broadcastIdeContext()
        return { ok: true, activeContext: null }
      }
      const hydrated = await hydrateIdeContext({ ...body, editor: body?.editor || 'vscode' })
      return { ok: true, activeContext: sanitizeIdeContext(hydrated) }
    }
    if (pathname === '/ide/active' && method === 'GET') {
      return {
        ok: true,
        activeContext: sanitizeIdeContext(activeIdeContext),
        lastSubmitOutcome,
      }
    }
    if (pathname === '/ide/save-ack' && method === 'POST') {
      const resolver = pendingSaveResolvers.get(body?.requestId)
      if (resolver) resolver(body)
      return { ok: true }
    }
    if (pathname === '/ide/workspace-root' && method === 'POST') {
      if (body?.rootDir && typeof body.rootDir === 'string') {
        ideWorkspaceRoot = body.rootDir
        startIdeWorkspaceWatcher()
      }
      return { ok: true, workspaceRoot: ideWorkspaceRoot }
    }
    const err = new Error(`未知 IDE 桥接路径: ${pathname}`)
    err.statusCode = 404
    throw err
  },
})

const singleInstance = app.requestSingleInstanceLock()
if (!singleInstance) {
  app.quit()
} else {
  app.on('second-instance', () => {
    showMainWindow()
    if (!petWin || petWin.isDestroyed() || !isPetVisiblyOnScreen()) {
      resetPetPosition()
    }
  })
}

function probeBackend() {
  return new Promise((resolve) => {
    const req = http.get(BASE_URL + '/api/ide/runtime', { timeout: 1200 }, (res) => {
      if (res.statusCode !== 200) {
        res.resume()
        resolve('occupied')
        return
      }
      let body = ''
      res.setEncoding('utf8')
      res.on('data', part => {
        if (body.length < 2048) body += part.slice(0, 2048 - body.length)
      })
      res.on('error', () => resolve('occupied'))
      res.on('end', () => {
        try {
          const state = JSON.parse(body)
          resolve(state.desktopProtocol === 'client-evidence-v1' && state.stressWorkbench === true && state.petInventory === true ? 'ready' : 'occupied')
        } catch {
          resolve('occupied')
        }
      })
    })
    req.on('error', err => resolve(err.code === 'ECONNREFUSED' ? 'free' : 'occupied'))
    req.on('timeout', () => { req.destroy(); resolve('occupied') })
  })
}

async function ensureBackend() {
  const initial = await probeBackend()
  if (initial === 'ready') return true
  if (initial === 'occupied') return false
  if (!fs.existsSync(JAR_PATH)) {
    console.error('Backend JAR not found:', JAR_PATH)
    return false
  }
  const javaExe = process.env.XUNLIAN_JAVA_EXE || 'java'
  backendProc = spawn(javaExe, ['-jar', JAR_PATH, '--server.port=' + PORT, '--server.address=127.0.0.1'], {
    cwd: ROOT_DIR,
    stdio: SMOKE_HIDDEN ? 'inherit' : 'ignore',
    windowsHide: true,
  })
  backendProc.on('exit', () => { backendProc = null })
  backendProc.on('error', err => { console.error('Backend launch:', err.message); backendProc = null })
  for (let i = 0; i < 60; i++) {
    await new Promise(r => setTimeout(r, 500))
    if (!backendProc) return false
    if (await probeBackend() === 'ready') return true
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
    show: !SMOKE_HIDDEN,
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

  mainWin.loadURL(CLIENT_URL)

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
    if (PREVIEW && !quitting) {
      app.quit()
      return
    }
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
  return {
    width: PET_WIDTH,
    height: PET_HEIGHT,
    x: Math.round(work.x + work.width - PET_WIDTH - 16),
    y: Math.round(work.y + work.height - PET_HEIGHT - 8),
  }
}

function clampPetPosition(rawX, rawY) {
  const display = screen.getDisplayNearestPoint({
    x: Math.round(rawX + PET_WIDTH / 2),
    y: Math.round(rawY + PET_HEIGHT - 100),
  })
  const work = display.workArea
  const minX = work.x - 140
  const maxX = Math.max(minX, work.x + work.width - PET_WIDTH + 10)
  const maxY = work.y + work.height - PET_HEIGHT + 8
  const minY = Math.min(work.y - 240, maxY)
  return {
    x: Math.round(Math.min(Math.max(rawX, minX), maxX)),
    y: Math.round(Math.min(Math.max(rawY, minY), maxY)),
    work,
  }
}

function setPetBoundsSafe(x, y) {
  if (!petWin || petWin.isDestroyed()) return
  petWin.setBounds({
    x: Math.round(x),
    y: Math.round(y),
    width: PET_WIDTH,
    height: PET_HEIGHT,
  })
}

function isPetVisiblyOnScreen() {
  if (!petWin || petWin.isDestroyed()) return false
  const b = petWin.getBounds()
  if (Math.abs(b.width - PET_WIDTH) > 6 || Math.abs(b.height - PET_HEIGHT) > 6) {
    return false
  }
  const spriteCenterX = b.x + b.width - 105
  const spriteCenterY = b.y + b.height - 95
  return screen.getAllDisplays().some((d) => {
    const w = d.workArea
    return (
      spriteCenterX >= w.x + 12 &&
      spriteCenterX <= w.x + w.width - 12 &&
      spriteCenterY >= w.y + 12 &&
      spriteCenterY <= w.y + w.height - 12
    )
  })
}

function stopPetDrag() {
  if (dragTimer) {
    clearInterval(dragTimer)
    dragTimer = null
  }
  const moved = !!dragAnchor?.moved
  dragAnchor = null
  return moved
}

function tickPetDrag() {
  if (!petWin || petWin.isDestroyed() || !dragAnchor) {
    stopPetDrag()
    return
  }
  const cursor = screen.getCursorScreenPoint()
  if (!dragAnchor.moved) {
    if (Math.hypot(cursor.x - dragAnchor.startX, cursor.y - dragAnchor.startY) <= 4) {
      return
    }
    dragAnchor.moved = true
  }
  const clamped = clampPetPosition(cursor.x - dragAnchor.dx, cursor.y - dragAnchor.dy)
  if (clamped.x === dragAnchor.lastX && clamped.y === dragAnchor.lastY) return
  dragAnchor.lastX = clamped.x
  dragAnchor.lastY = clamped.y
  setPetBoundsSafe(clamped.x, clamped.y)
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
    minWidth: PET_WIDTH,
    maxWidth: PET_WIDTH,
    minHeight: PET_HEIGHT,
    maxHeight: PET_HEIGHT,
    show: !SMOKE_HIDDEN,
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
    stopPetDrag()
    petWin = null
    notifyPetVisibility()
  })
}

function showMainWindow(hash = '') {
  if (!mainWin || mainWin.isDestroyed()) {
    createMainWindow()
  }
  if (hash) {
    mainWin.loadURL(`${CLIENT_URL}#${hash.replace(/^#/, '')}`)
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
  stopPetDrag()
  if (petWin.isVisible()) {
    if (!isPetVisiblyOnScreen()) {
      resetPetPosition()
      return
    }
    petWin.hide()
  } else {
    if (!isPetVisiblyOnScreen()) {
      const b = defaultPetBounds()
      setPetBoundsSafe(b.x, b.y)
      petWin.webContents.send('pet:edge-state', 'none')
    } else {
      const b = petWin.getBounds()
      setPetBoundsSafe(b.x, b.y)
    }
    petWin.setAlwaysOnTop(true, 'screen-saver')
    petWin.showInactive()
    if (typeof petWin.moveTop === 'function') petWin.moveTop()
  }
}

function resetPetPosition() {
  if (!petWin || petWin.isDestroyed()) {
    createPetWindow()
    return
  }
  stopPetDrag()
  const b = defaultPetBounds()
  setPetBoundsSafe(b.x, b.y)
  petWin.setAlwaysOnTop(true, 'screen-saver')
  petWin.webContents.send('pet:edge-state', 'none')
  petWin.showInactive()
  if (typeof petWin.moveTop === 'function') petWin.moveTop()
  notifyPetVisibility()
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
      { label: '预先登录 Codeforces (保持助交登录态)', click: () => ojSubmitter.openLoginPage('CF') },
      { label: '预先登录洛谷 (保持助交登录态)', click: () => ojSubmitter.openLoginPage('LG') },
      {
        label: '打开本地 IDE 训练工作区文件夹',
        click: () => {
          fs.mkdirSync(ideWorkspaceRoot, { recursive: true })
          shell.openPath(ideWorkspaceRoot)
        },
      },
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
  if (payload?.type === 'account-changed') {
    accountEpoch++
    ojSubmitter.close()
    ideContextVersion++
    void ideDiagnosis.then(trace => trace?.reset())
    activeIdeContext = null
    lastSubmitOutcome = null
    broadcastIdeContext()
  }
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
  stopPetDrag()
  const cursor = screen.getCursorScreenPoint()
  const b = petWin.getBounds()
  dragAnchor = {
    dx: cursor.x - b.x,
    dy: cursor.y - b.y,
    startX: cursor.x,
    startY: cursor.y,
    lastX: b.x,
    lastY: b.y,
    moved: false,
  }
  dragTimer = setInterval(tickPetDrag, 16)
})

ipcMain.on('pet:drag-move', () => {
  tickPetDrag()
})

ipcMain.on('pet:drag-end', () => {
  const moved = stopPetDrag()
  if (!petWin || petWin.isDestroyed() || !moved) return
  const b = petWin.getBounds()
  const clamped = clampPetPosition(b.x, b.y)
  const work = clamped.work
  let edge = 'none'
  let finalX = clamped.x
  let finalY = clamped.y
  if (finalX + PET_WIDTH >= work.x + work.width - 20) {
    edge = 'right'
    finalX = work.x + work.width - PET_WIDTH + 6
    finalY = Math.min(Math.max(finalY, work.y - 220), work.y + work.height - PET_HEIGHT + 8)
  } else if (finalX <= work.x - 115) {
    edge = 'left'
    finalX = work.x - 138
    finalY = Math.min(Math.max(finalY, work.y - 220), work.y + work.height - PET_HEIGHT + 8)
  }
  setPetBoundsSafe(finalX, finalY)
  petWin.webContents.send('pet:edge-state', edge)
})

ipcMain.on('pet:fit-panel', () => {
  if (!petWin || petWin.isDestroyed()) return
  const b = petWin.getBounds()
  const display = screen.getDisplayNearestPoint({
    x: Math.round(b.x + PET_WIDTH / 2),
    y: Math.round(b.y + PET_HEIGHT - 100),
  })
  const work = display.workArea
  const maxX = Math.max(work.x, work.x + work.width - PET_WIDTH - 4)
  const maxY = Math.max(work.y, work.y + work.height - PET_HEIGHT - 4)
  const nextX = Math.min(Math.max(b.x, work.x + 4), maxX)
  const nextY = Math.min(Math.max(b.y, work.y + 4), maxY)
  if (nextX !== b.x || nextY !== b.y || b.width !== PET_WIDTH || b.height !== PET_HEIGHT) {
    setPetBoundsSafe(nextX, nextY)
  }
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
  const res = await backendApi(apiPath, method || 'GET', body)
  if (
    typeof apiPath === 'string' &&
    (apiPath.startsWith('/pet/feed') || apiPath.startsWith('/pet/customize')) &&
    mainWin &&
    !mainWin.isDestroyed()
  ) {
    mainWin.webContents.send('desktop:navigate-action', { type: 'refresh-pet' })
  }
  return res
})

ipcMain.handle('pet:ide-context', () => sanitizeIdeContext(activeIdeContext))

ipcMain.handle('pet:open-in-ide', async (_event, payload) => {
  if (!payload?.problemId) return { ok: false, error: '缺少 problemId' }
  return await openProblemWorkspace({
    problemId: payload.problemId,
    taskId: payload.taskId || '',
    launchVsCode: payload.launchVsCode !== false,
  })
})

ipcMain.handle('pet:submit-check', async (_event, payload) => {
  return await runPetSubmitCheck(payload || {})
})

ipcMain.handle('pet:launch-oj', async (_event, opts) => {
  return await launchOjSubmitFromPet(opts || {})
})

ipcMain.handle('pet:show-oj-window', () => {
  return ojSubmitter.showWindow()
})

ipcMain.handle('pet:record-complete', async (_event, payload) => {
  if (!matchesCheck(activeIdeContext, payload?.checkId)) {
    return { ok: false, error: '题目或代码已变更，请重新评测。' }
  }
  return await recordSubmitToBackend({
    markCompleted: payload?.markCompleted !== false,
    ojPlatform: payload?.ojPlatform || '',
    ojVerdict: payload?.ojVerdict || '',
    ojSubmissionUrl: payload?.ojSubmissionUrl || '',
    note: payload?.note || '',
  })
})

ipcMain.handle('pet:oj-login', (_event, platform) => {
  return ojSubmitter.openLoginPage(platform || 'CF')
})

ipcMain.on('pet:open-workspace-dir', () => {
  fs.mkdirSync(ideWorkspaceRoot, { recursive: true })
  shell.openPath(ideWorkspaceRoot)
})

app.whenReady().then(async () => {
  if (!(await ensureBackend())) {
    const message = '未能启动循练服务。若旧版本仍在运行，请先从系统托盘退出旧客户端，再重新启动。也请检查 Java 17 和端口 ' + PORT + '。'
    if (SMOKE_HIDDEN) console.error(message)
    else dialog.showErrorBox('循练启动失败', message)
    app.quit()
    return
  }
  if (!PREVIEW) companion.start()
  if (!SMOKE_HIDDEN && !PREVIEW) {
    startIdeWorkspaceWatcher()
    registerHotkeys()
    startClipboardWatcher()
    createTray()
  }
  createMainWindow()
  createPetWindow()
  createSpotlightWindow()
})

app.on('will-quit', () => {
  stopPetDrag()
  globalShortcut.unregisterAll()
  clearInterval(clipboardTimer)
  stopFileWatcher()
  if (ideWorkspaceWatcher) {
    try {
      ideWorkspaceWatcher.close()
    } catch {
      // ignore
    }
    ideWorkspaceWatcher = null
  }
  ojSubmitter.close()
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

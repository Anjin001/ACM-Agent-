// node scripts/ide-check/silent-submit.cjs [electron.exe]
// All pages are generated in memory and forms cannot send requests.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const { setTimeout: pause } = require('node:timers/promises')

// Start the project's own Electron without linking to a running desktop session.
if (!process.versions.electron) {
  const desktop = path.resolve(__dirname, '../../desktop')
  const electron = process.argv[2] || ['.runtime/electron.exe', 'node_modules/electron/dist/electron.exe']
    .map(file => path.join(desktop, file)).find(file => fs.existsSync(file))
  if (!electron) throw new Error('Start the desktop client once or pass the path to electron.exe')
  const env = { ...process.env }
  delete env.ELECTRON_RUN_AS_NODE
  const child = require('node:child_process').spawnSync(electron, [__filename], {
    windowsHide:true, timeout:110000, encoding:'utf8', env,
  })
  if (child.error) throw child.error
  process.stdout.write(child.stdout || '')
  if (child.status !== 0 || !child.stdout?.includes('PASS offline Electron form checks')) {
    process.stderr.write(child.stderr || 'No passing report from Electron')
    process.exitCode = 1
  }
  return
}

const { app, BrowserWindow, session } = require('electron')
const { createOjSubmitter } = require('../../desktop/oj-submitter')
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'xunlian-oj-'))
app.setPath('userData', dir)
app.commandLine.appendSwitch('disable-background-networking')
app.commandLine.appendSwitch('host-resolver-rules', 'MAP * ~NOTFOUND')
app.disableHardwareAcceleration()
app.on('window-all-closed', () => {})
const source = '// Offline fixture only\nint main() { return 0; }\n'
const cfPage = 'https://codeforces.com/problemset/submit/706/B'
const lgPage = 'https://www.luogu.com.cn/problem/P1001'
const log = msg => {
  fs.appendFileSync(path.join(dir, 'result.log'), msg + '\n')
  console.log(msg)
}

function formHtml(platform, mode) {
  const cf = platform === 'CF'
  const user = mode === 'wrong-account' ? 'other_user' : 'qa_user'
  const target = cf ? '/contest/706/my' : '/record/1234'
  const result = cf
    ? '<table class="status-frame-datatable"><tr data-submission-id="2001"><td class="status-verdict-cell">Accepted</td></tr></table>'
    : '<div class="info-rows"><a href="/problem/P1001">P1001</a><span class="status">Wrong Answer</span></div><div>Case 1 Accepted</div>'
  const lateChange = {
    'changed-language': "lang.value = 'py'",
    'changed-code': "source.value = 'modified after fill'",
    'changed-action': "form.action = '/other-problem'",
    'changed-button': "form.querySelector('button').formAction = '/another-target'",
    'changed-profile': "document.querySelector('.lang-chooser a').href = '/profile/other_user'",
    'added-task': "problem.value = 'P9999'; form.prepend(problem)",
    'changed-user': "document.querySelector('.lang-chooser a').textContent = 'other_user'",
    'changed-task': "problem.value = '706A'",
    'late-challenge': "document.body.insertAdjacentHTML('beforeend','<div class=\"captcha\"></div>')",
  }[mode]
  return `<!DOCTYPE html><html><head><meta charset="utf-8">
    <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; form-action 'none'">
    </head><body>
    <div class="lang-chooser"><a href="/profile/${user}">${user}</a></div>
    <form class="submit-form">
      <input name="submittedProblemCode" value="${cf ? '706B' : 'P1001'}">
      <select name="programTypeId"><option value="py">Python</option>
        ${mode === 'no-compiler' ? '' : '<option value="cpp">GNU G++20 / C++20</option>'}</select>
      <textarea name="source" id="sourceCodeTextarea"></textarea>
      <button type="submit" id="singlePageSubmitButton">${cf ? 'Submit' : '提交评测'}</button>
    </form>
    <script>
      const form = document.querySelector('form')
      const lang = form.elements.programTypeId
      const problem = form.elements.submittedProblemCode
      const source = form.elements.source
      // Exercise the editor APIs that the submitter reads back, as well as plain textarea.
      const mode = ${JSON.stringify(mode)}
      if (mode === 'added-task') problem.remove()
      if (mode === 'waiting-for-editor') {
        source.remove()
        form.querySelector('button').textContent = '提交代码'
      }
      let read = () => source.value
      if (['ace','monaco','cm5','cm6'].includes(mode)) {
        const editor = document.createElement('div')
        document.body.append(editor)
        let value = ''
        read = () => value
        const model = { setValue(text) { value = text }, getValue:read }
        if (mode === 'ace') {
          editor.id = 'editor'
          window.ace = { edit:() => model }
        } else if (mode === 'monaco') {
          editor.className = 'monaco-editor'
          window.monaco = { editor:{ getModels:() => [model] } }
        } else if (mode === 'cm5') {
          editor.className = 'CodeMirror'
          editor.CodeMirror = model
        } else {
          editor.className = 'cm-content'
          editor.cmView = { view:{
            state:{ get doc() { return value } },
            dispatch({ changes }) { value = changes.insert },
          } }
        }
      }
      window.clicks = []
      form.addEventListener('submit', event => {
        event.preventDefault()
        window.clicks.push({ problem: problem.value, code: read(), lang: lang.value })
        document.body.innerHTML = ${JSON.stringify(result)}
        history.pushState(null, '', ${JSON.stringify(target)})
      })
      ${lateChange ? "lang.addEventListener('change', () => queueMicrotask(() => { " + lateChange + " }), { once:true })" : ''}
    </script></body></html>`
}

async function until(check, label) {
  const deadline = Date.now() + 10000
  while (Date.now() < deadline) {
    if (check()) return
    await pause(25)
  }
  throw new Error('Timeout: ' + label)
}

async function run() {
  const sandbox = session.fromPartition('silent-submit-test', { cache:false })
  await sandbox.setProxy({ mode:'direct' })
  const unexpected = []
  let scenario
  // No HTTP forwarding, no real account, no reading or writing the system clipboard.
  sandbox.protocol.handle('https', request => {
    const url = request.url.split('#')[0]
    if (request.method !== 'GET' || ![cfPage, lgPage].includes(url)) {
      unexpected.push(url)
      return new Response('Blocked', { status:403 })
    }
    return new Response(formHtml(url === cfPage ? 'CF' : 'LG', scenario), {
      headers:{ 'Content-Type':'text/html; charset=utf-8', 'Cache-Control':'no-store' },
    })
  })
  sandbox.webRequest.onBeforeRequest((details, callback) => {
    const ok = details.method === 'GET' && [cfPage,lgPage].includes(details.url.split('#')[0])
    if (!ok) unexpected.push(details.url)
    callback({ cancel:!ok })
  })
  let win, reveals, query
  class TestWindow extends BrowserWindow {
    constructor(options) {
      assert.equal(options.show, false)
      const { partition, ...preferences } = options.webPreferences
      super({ ...options, webPreferences:{ ...preferences, session:sandbox } })
      win = this
      assert.equal(this.webContents.session, sandbox)
    }
    show() { reveals++ }
    focus() {}
  }

  async function exercise(platform, mode) {
    scenario = mode
    reveals = 0
    query = null
    const cf = platform === 'CF'
    const normal = ['normal','ace','monaco','cm5','cm6'].includes(mode)
    const code = cf ? '706B' : 'P1001'
    const verdicts = [], events = [], checks = []
    const submitter = createOjSubmitter({
      runtime:{ BrowserWindow:TestWindow, clipboard:{ writeText() {} } },
      isCheckCurrent(id) {
        checks.push(id)
        return mode !== 'changed-file'
      },
      backendApi: async route => {
        query = new URL(route, 'http://127.0.0.1').searchParams
        return { found:true, id:2001, createdAt: Math.floor(Date.now()/1000), verdict:'OK' }
      },
      onStatus: status => events.push(status.phase),
      onVerdict: (result, check) => verdicts.push({ ...result, check }),
    })
    try {
      const attempt = await submitter.openSubmit({
        problem:{ platform, code, id:platform+'-'+code, checkId:'check-'+code }, handle:'qa_user',
        taskId:'task-'+code, localCheck:{ id:'check-'+code }, code:source, silent:true,
      })
      assert.equal(attempt.ok, true)
      if (normal) {
        await until(() => verdicts.length || reveals, platform+' result')
        assert.equal(reveals, 0, 'Normal submission must stay hidden')
        assert.deepEqual(checks, ['check-'+code])
        assert.ok(events.includes('judging'))
        assert.equal(verdicts.length, 1)
        const [result] = verdicts
        assert.equal(result.taskId, 'task-'+code)
        assert.equal(result.check.id, 'check-'+code)
        assert.equal(result.accepted, cf)
        assert.equal(result.verdict, cf ? 'OK' : 'Wrong Answer')
        if (cf) {
          assert.equal(query.get('handle'), 'qa_user')
          assert.equal(query.get('contestId'), '706')
          assert.equal(query.get('index'), 'B')
        }
      } else if (mode === 'changed-file') {
        await until(() => events.includes('error') || events.includes('judging'), platform+' local solution changed')
        assert.deepEqual(checks, ['check-'+code])
        assert.ok(events.includes('error'))
        assert.equal(reveals, 0, 'A stale solution must not be offered for manual submission')
        assert.equal(verdicts.length, 0)
      } else {
        await until(() => reveals || events.includes('judging'), platform+' '+mode)
        await pause(330)
        assert.equal(verdicts.length,0)
        assert.equal(await win.webContents.executeJavaScript('window.clicks.length'), 0, 'Unexpected form click')
        assert.ok(reveals > 0, 'Changed submission did not pause: '+mode)
      }
      assert.equal(win.isVisible(), false)
      const clicks = await win.webContents.executeJavaScript('window.clicks')
      assert.deepEqual(clicks, normal ? [{ problem:code, code:source, lang:'cpp' }] : [])
      assert.equal(unexpected.length, 0, 'Unexpected requests: '+unexpected.join(','))
      log('PASS '+platform+' '+mode+' | clicks '+clicks.length+' | requested foreground '+reveals+
        ' | verdict '+(verdicts[0]?.verdict || 'none'))
    } finally {
      submitter.close()
      if (win && !win.isDestroyed()) win.destroy()
    }
  }
  for (const platform of ['CF','LG']) {
    for (const mode of ['normal','no-compiler','late-challenge']) await exercise(platform,mode)
  }
  await exercise('CF','ace')
  for (const editor of ['monaco','cm5','cm6']) await exercise('LG',editor)
  await exercise('CF','wrong-account')
  for (const platform of ['CF','LG']) {
    const modes = ['changed-language','changed-code','changed-task','changed-action','changed-file']
    if (platform === 'CF') modes.push('changed-user')
    for (const mode of modes) await exercise(platform,mode)
  }
  await exercise('LG','waiting-for-editor')
  await exercise('LG','added-task')
  await exercise('CF','changed-profile')
  for (const platform of ['CF','LG']) await exercise(platform,'changed-button')
  log('PASS offline Electron form checks')
}

const timer = setTimeout(() => { log('Timed out'); app.exit(1) }, 90000)
app.whenReady().then(run).then(() => {
  clearTimeout(timer)
  app.exit(0)
}).catch(error => {
  log(error.stack || String(error))
  app.exit(1)
})

// Entirely local. No Electron instance, system clipboard, HTTP requests or online submissions.
const { test } = require('node:test')
const { EventEmitter } = require('node:events')
const { runInNewContext } = require('node:vm')
const assert = require('node:assert/strict')
const { createOjSubmitter } = require('../oj-submitter')

const settle = () => new Promise(resolve => setImmediate(resolve))
const ok = (id, extra = {}) => ({
  id, createdAt: Math.floor(Date.now() / 1000), found: true, testing: false, accepted: true, verdict: 'OK',
  submissionUrl: 'https://codeforces.com/contest/706/submission/' + id, ...extra,
})

function fixture(t) {
  t.mock.timers.enable({ apis: ['setInterval', 'setTimeout'] })
  const calls = [], verdicts = [], statuses = []
  const state = {
    user: 'qa_user', api: async () => ({ found: false }), forms: 0,
    row: null, lgStatus: '', lgProblem: 'P1001', selected: [], recordReads: 0,
  }
  let win
  class TestWindow extends EventEmitter {
    constructor() {
      super()
      win = this
      this.webContents = Object.assign(new EventEmitter(), {
        getURL: () => this.url,
        executeJavaScript: async script => {
          if (script.includes('lang-chooser') && !script.includes('const allowAutoClick')) return state.user
          if (script.includes('const allowAutoClick')) {
            state.forms++
            if (state.form) return runInNewContext(script, { document: state.form, Event, setTimeout, location: { href:this.url } })
            return { status: 'manual-ready' }
          }
          if (script.includes('data-xunlian-submit')) {
            return runInNewContext(script, { document: state.form, location: { href:this.url } })
          }
          if (script.includes('status-frame-datatable')) {
            const document = {
              querySelector(selector) {
                state.selected.push(selector)
                const row = state.row
                if (!row || !selector.includes('data-submission-id="' + row.id + '"')) return null
                return {
                  getAttribute: () => String(row.id),
                  querySelector: s => s === 'td.status-verdict-cell'
                    ? { textContent: row.text, getAttribute: () => '', querySelector: () => null } : null,
                }
              },
            }
            const value = runInNewContext(script, { document })
            if (state.waitForDom) await state.waitForDom
            return value
          }
          if (script.includes('.info-rows')) {
            state.recordReads++
            const info = { querySelector: s => s.startsWith('a[')
              ? { getAttribute: () => '/problem/' + state.lgProblem } : { textContent: state.lgStatus } }
            const document = { body: { innerText: 'Test case #1 Accepted' }, querySelector: () => info }
            return runInNewContext(script, { document })
          }
        },
      })
    }
    async loadURL(url) { this.url = url }
    isDestroyed() { return false }
    isMinimized() { return false }
    isVisible() { return false }
    close() { this.emit('closed') }
    setTitle() {}
    show() {}
    focus() {}
    hide() {}
  }
  const submitter = createOjSubmitter({
    runtime: { BrowserWindow: TestWindow, clipboard: { writeText() {} } },
    backendApi: async url => {
      const params = new URL(url, 'http://localhost').searchParams
      calls.push(params)
      return state.api(params)
    },
    onVerdict: (v, check) => verdicts.push({ ...v, check }),
    onStatus: status => statuses.push(status),
    isCheckCurrent: id => state.validCheck !== false && !!id,
  })
  async function navigate(url) {
    win.url = url
    win.webContents.emit('did-navigate', {}, url)
    win.webContents.emit('did-finish-load')
    await settle()
  }
  async function open(code, platform = 'CF', options = {}) {
    const response = await submitter.openSubmit({
      problem: { id: platform + '-' + code, platform, code, checkId: 'check-' + code },
      taskId: 'task-' + code, handle: 'qa_user', code: 'int main(){}', silent: false,
      localCheck: { id: 'check-' + code, passedCount: 3 }, ...options,
    })
    if (response.ok) {
      win.webContents.emit('did-finish-load')
      await settle()
    }
    return response
  }
  async function start(code) {
    assert.ok((await open(code)).ok)
    await navigate('https://codeforces.com/contest/706/my')
  }
  async function tick(ms) {
    t.mock.timers.tick(ms)
    await settle()
  }
  t.after(() => submitter.close())
  return { calls, verdicts, statuses, state, open, start, tick, navigate, submitter }
}

test('a delayed CF result cannot update another task or cancel its watcher', async t => {
  const { state, start, tick, calls, verdicts } = fixture(t)
  let resolve
  state.api = () => new Promise(done => { resolve = done })
  await start('706B')
  await tick(2400)
  assert.equal(calls[0].get('index'), 'B')
  await start('706C')
  resolve(ok(501))
  await settle()
  assert.equal(verdicts.length, 0)
  state.api = () => ok(502, { accepted: false, verdict: 'WRONG_ANSWER' })
  await tick(2400)
  assert.equal(calls[1].get('index'), 'C')
  assert.equal(verdicts.length, 1)
  assert.equal(verdicts[0].taskId, 'task-706C')
  assert.equal(verdicts[0].check.id, 'check-706C')
  assert.equal(verdicts[0].verdict, 'WRONG_ANSWER')
  assert.equal(verdicts[0].accepted, false)
})

test('an unrelated first row, old AC or changed submission ID cannot settle the selected problem', async t => {
  const { state, start, tick, calls, verdicts } = fixture(t)
  state.row = { id: 601, text: 'Accepted' }
  await start('706B')
  state.api = () => ok(601, { createdAt: 1 })
  await tick(2400)
  assert.equal(verdicts.length, 0)
  assert.equal(state.selected.length, 0)
  state.api = () => ok(602, { testing: true, verdict: 'TESTING', accepted: false })
  await tick(2400)
  state.api = () => ok(603)
  await tick(2400)
  assert.equal(state.selected.length, 1)
  assert.equal(calls.at(-1).get('submissionId'), '602')
  assert.equal(verdicts.length, 0)
  state.row = { id: 602, text: 'Accepted' }
  await tick(2000)
  assert.equal(verdicts.length, 1)
  assert.equal(verdicts[0].accepted, true)
  assert.equal(verdicts[0].submissionUrl, ok(602).submissionUrl)
})

test('simultaneous API and DOM verdicts are published only once', async t => {
  const { state, start, tick, verdicts, open } = fixture(t)
  await start('706B')
  assert.equal((await open('706B')).ok, false)
  state.api = () => ok(701, { testing: true, verdict: 'TESTING', accepted: false })
  await tick(2400)
  let finish
  state.waitForDom = new Promise(done => { finish = done })
  state.row = { id: 701, text: 'Accepted' }
  await tick(2000)
  state.api = () => ok(701)
  await tick(400)
  finish()
  await settle()
  assert.equal(verdicts.length, 1)
  assert.equal(verdicts[0].verdict, 'OK')
  assert.equal(verdicts[0].check.passedCount, 3)
})

test('CF login mismatch stops before filling and closing invalidates pending results', async t => {
  const { state, start, tick, calls, submitter, verdicts, statuses } = fixture(t)
  state.user = 'someone_else'
  await start('706B')
  await tick(2500)
  assert.equal(state.forms, 0)
  assert.equal(calls.length, 0)
  assert.ok(statuses.some(status => status.phase === 'error'))
  state.user = 'QA_USER'
  await start('706B')
  let resolve
  state.api = () => new Promise(done => { resolve = done })
  await tick(2400)
  submitter.close()
  resolve(ok(802))
  await settle()
  assert.equal(verdicts.length, 0)
})

test('Luogu uses only the submitted record, problem and overall verdict, never a passing subcase', async t => {
  const { open, navigate, state, tick, verdicts } = fixture(t)
  await open('P1001', 'LG')
  await navigate('https://www.luogu.com.cn/record/30')
  state.lgProblem = 'P1002'
  state.lgStatus = 'Accepted'
  await tick(1200)
  assert.equal(verdicts.length, 0)
  state.lgProblem = 'P1001'
  await navigate('https://www.luogu.com.cn/record/31')
  await tick(1200)
  assert.equal(verdicts.length, 0)
  await navigate('https://www.luogu.com.cn/record/30')
  state.lgStatus = 'Judging'
  await tick(1200)
  assert.equal(verdicts.length, 0)
  state.lgStatus = 'Unaccepted 40 分'
  await tick(1200)
  assert.equal(verdicts.length, 1)
  assert.equal(verdicts[0].accepted, false)
  assert.equal(verdicts[0].score, 40)
  assert.equal(verdicts[0].taskId, 'task-P1001')
})

function mockForm(state, { code = '706B', compiler = 'GNU G++20' } = {}) {
  const button = { dataset: {}, click: () => state.clicks++, scrollIntoView() {} }
  const textarea = { value: '', dispatchEvent() {} }
  const language = { options:[{ text:compiler, value:'42' }], dispatchEvent() {} }
  const problem = { value: code }
  state.fields = { problem, language, textarea }
  const form = { querySelector: selector => {
    if (selector.includes('submittedProblemCode')) return problem
    if (selector.includes('programTypeId')) return language
    if (selector.includes('singlePageSubmitButton')) return button
    return null
  } }
  state.clicks = 0
  state.form = {
    body: { innerText:'' },
    getElementById: id => id === 'sourceCodeTextarea' ? textarea : null,
    querySelector(selector) {
      if (selector.startsWith('form.')) return form
      if (selector.includes('lang-chooser')) return { textContent:state.user, pathname:'/profile/'+state.user }
      if (selector.includes('captcha')) return state.captcha ? {} : null
      if (selector.includes('data-xunlian-submit') && selector.includes(button.dataset.xunlianSubmit)) return button
      return null
    },
  }
  return textarea
}

test('CF silent submission requires matching account, problem and C++ compiler', async t => {
  const { open, tick, state, statuses } = fixture(t)
  const submit = async options => {
    await open('706B','CF', { silent:true, ...options })
    await tick(300)
  }
  const other = mockForm(state, { code:'706A' })
  await submit()
  assert.equal(other.value, '')
  assert.equal(state.clicks, 0)
  assert.equal(statuses.at(-1).phase, 'error')
  mockForm(state,{ compiler:'Python 3' })
  await submit()
  assert.equal(state.clicks, 0, 'Unknown C++ compiler must require manual selection')
  mockForm(state)
  await submit({ handle:'' })
  assert.equal(state.clicks, 0, 'An unbound account must not submit silently')
  const valid = mockForm(state)
  await submit()
  assert.equal(valid.value, 'int main(){}')
  assert.equal(state.clicks, 1)
})

test('a pending click is cancelled on close, a new job or a late verification prompt', async t => {
  const { open, tick, state, submitter } = fixture(t)
  for (const reason of ['close','switch','captcha']) {
    mockForm(state)
    await open('706B','CF',{ silent:true })
    if (reason==='close') submitter.close()
    if (reason==='switch') await open('706C')
    if (reason==='captcha') state.captcha = true
    await tick(400)
    assert.equal(state.clicks, 0, reason)
  }
})

test('the delayed click checks the final account, problem, compiler, source and local check', async t => {
  const { open, tick, state, statuses } = fixture(t)
  for (const change of ['compiler','account','problem','code','local-check']) {
    mockForm(state)
    state.user = 'qa_user'
    state.validCheck = true
    await open('706B','CF',{ silent:true })
    assert.equal(statuses.at(-1).phase, 'submitting')
    if (change === 'compiler') state.fields.language.value = 'python'
    if (change === 'account') state.user = 'other_user'
    if (change === 'problem') state.fields.problem.value = '706A'
    if (change === 'code') state.fields.textarea.value += '// changed'
    if (change === 'local-check') state.validCheck = false
    await tick(350)
    assert.equal(state.clicks, 0, change)
    assert.equal(statuses.at(-1).phase, change === 'local-check' ? 'error' : 'ready-to-submit')
  }
})

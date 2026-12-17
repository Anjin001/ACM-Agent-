// Node >= 22.12, node --experimental-strip-types scripts/smoke-practice.mjs
// Use a separate local test DB. This creates synthetic data and may read public statements.
// No CF submissions, CF account sync, real model credentials or paid calls are used.
import { strict as assert } from 'node:assert'
import { randomUUID } from 'node:crypto'
import { createServer } from 'node:http'
import { practiceCoach, practiceLabels, practiceMinutes } from '../frontend/src/utils/practiceCoach.ts'

const url = new URL(process.env.SMOKE_BASE_URL || 'http://127.0.0.1:18242')
if (url.protocol !== 'http:' || !['127.0.0.1', 'localhost'].includes(url.hostname) || url.username || url.password || !url.port) {
  throw new Error('请指定独立测试库的本机 HTTP 端口')
}
assert.deepEqual([0, 30, 60, 61, 524, 36001].map(t => practiceMinutes(t, null)), [1, 1, 1, 2, 9, 600])
assert.equal(practiceMinutes(524, 21), 21)
assert.equal(practiceMinutes(524, ''), '')
console.log('PASS 自动分钟数、上限保护、手填与清空')
for (const verdict of ['not_passed', 'unknown']) {
  const labels = practiceLabels({ verdict, assistance: 'none' })
  assert.equal(labels.help, '未使用帮助')
  assert.equal(labels.passed, false)
}
assert.equal(practiceLabels({ verdict: 'accepted', source: 'ambiguous', assistance: 'none' }).passed, false)
assert.equal(practiceLabels({ verdict: 'accepted', source: 'codeforces', assistance: 'none' }).result, '已通过（CF）')
const messages = []
let badReply = false
const server = createServer(async (req, res) => {
  try {
    let body = ''
    for await (const b of req) body += b
    const context = JSON.parse(JSON.parse(body).messages.at(-1).content)
    messages.push(context)
    const response = context.reviewEvidence
      ? { mistakeNote: '检查边界判断', nextCheck: '先手算最小样例' }
      : { diagnosis: '模拟答复', nextCheck: '逐项对比' }
    res.setHeader('Content-Type', 'application/json')
    res.end(JSON.stringify({ choices: [{ message: { content: JSON.stringify(badReply ? {} : response) } }] }))
  } catch {
    res.writeHead(400).end()
  }
})
let session = ''
async function call(path, method = 'GET', body) {
  const r = await fetch(url.origin + '/api' + path, {
    method, redirect: 'error', signal: AbortSignal.timeout(30000),
    headers: { ...(session ? { cookie: session } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body && JSON.stringify(body),
  })
  if (!session) session = r.headers.getSetCookie()[0]?.split(';')[0] || ''
  const reply = await r.json()
  if (!r.ok) throw Object.assign(new Error(path + ' HTTP ' + r.status + ' ' + (reply.message || '')), { status: r.status })
  return reply
}
const post = (path, input) => call(path, 'POST', input)
let configured = false
try {
  await new Promise((resolve, reject) => server.once('error', reject).listen(0, '127.0.0.1', resolve))
  let state = await post('/auth/register', { username: 'check_' + randomUUID().slice(0, 8), password: randomUUID() })
  assert.ok(session)
  assert.equal(state.demo, false)
  state = await call('/profile', 'PUT', {
    revision: state.revision,
    profile: { ...state.workspace.profile, handle: 'ExampleLocalOnly', manualLevel: true, level: 1900, dailyMinutes: Array(7).fill(120) },
  })
  state = await post('/plan/tasks', { revision: state.revision, problemId: 'CF-1251-F', minutes: 75, allowOvertime: true })
  const id = state.workspace.plan.tasks.find(t => t.problemId === 'CF-1251-F').id
  const view = await post('/practice', { taskId: id })
  assert.equal(view.problem.rating, 2500)
  assert.equal(view.problem.title, 'Red-White Fence')
  assert.equal(view.practice.plannedMinutes, 75)
  assert.equal(view.canSync, true)
  assert.equal(view.submissions.length, 0)
  const path = '/practice/' + encodeURIComponent(view.practice.taskId)
  const ui = practiceCoach(path, call)
  assert.equal((await ui.draft(false)).engine, 'no_evidence')
  const hint = await ui.hint('WA', 0)
  assert.match(hint.practice.hints[0].text, /失败输入/)
  assert.deepEqual((await ui.hint('WA', 0)).practice.hints, hint.practice.hints)
  for (const n of [1, 2, 3]) assert.equal((await ui.hint('WA', n)).practice.hints.length, Math.min(3, n + 1))
  console.log('PASS 1251F 提示类型、重复请求与三条上限')
  const snippet = 'int m=(l+r)/2; // private-editor-content'
  const local = await ui.analyze('WA', '边界错误', snippet, false)
  assert.equal(local.engine, 'rules')
  assert.equal(local.findings[0].line, 1)
  assert.equal((await ui.analyze('TLE', '耗时', '', false)).view.practice.reports[0].kind, 'TLE')
  assert.equal((await ui.analyze('idea', '如何开始', '', false)).view.practice.reports[0].kind, 'idea')
  await assert.rejects(ui.analyze('WA', '', '', false), { status: 400 })
  await assert.rejects(ui.analyze('WA', '分析', 'x'.repeat(4001), false), { status: 400 })
  assert.ok(!JSON.stringify(await call(path)).includes('private-editor-content'))
  console.log('PASS 本地三类卡点、代码行号、空输入、超长输入与记录最小化')
  await call('/settings/ai', 'PUT', { baseUrl: 'http://127.0.0.1:' + server.address().port + '/v1', model: 'mock', apiKey: randomUUID() })
  configured = true
  const explanation = await ui.explain()
  if (explanation.statementSource === 'unavailable') {
    assert.equal(explanation.reportId, null)
    assert.equal(messages.length, 0)
    assert.equal(explanation.fallback, true)
  } else {
    assert.equal(explanation.engine, 'model')
    assert.equal(messages.at(-1).kind, 'statement')
    assert.equal(messages.at(-1).snippet, '')
    assert.ok(messages.at(-1).problemStatement)
  }
  console.log('PASS 题面讲解来源 ' + explanation.statementSource)
  const reports = (await call(path)).practice.reports.length
  const follow = await ui.follow(local.reportId, '具体哪个边界？')
  assert.equal(follow.engine, 'model')
  assert.equal(follow.view.practice.reports[0].parentReportId, local.reportId)
  assert.equal(messages.at(-1).previousTurns.at(-1).kind, 'WA')
  assert.equal(messages.at(-1).obstacle, '具体哪个边界？')
  assert.equal(messages.at(-1).snippet, '')
  await ui.follow(local.reportId, '这段呢？', snippet)
  assert.equal(messages.at(-1).snippet, snippet)
  await assert.rejects(ui.follow('missing', '无效引用'), { status: 404 })
  await ui.analyze('WA', '检查这行', snippet, true)
  assert.equal(messages.at(-1).snippet, snippet)
  assert.equal(messages.at(-1).kind, 'WA')
  const count = messages.length
  const localDraft = await ui.draft(false)
  assert.equal(localDraft.engine, 'rules')
  assert.equal(messages.length, count)
  const draft = await ui.draft(true)
  assert.equal(draft.engine, 'model')
  assert.equal(messages.at(-1).reviewEvidence.hints, 3)
  assert.equal(messages.at(-1).reviewEvidence.reports, reports + 3)
  assert.ok(!JSON.stringify(messages.at(-1)).includes('private-editor-content'))
  console.log('PASS 追问上下文与代码选择、AI 与本地草稿、未自动附带代码原文')
  badReply = true
  assert.equal((await ui.draft(true)).engine, 'fallback')
  await assert.rejects(ui.follow(local.reportId, '空答复'), { status: 502 })
  assert.equal((await call(path)).practice.reports.length, reports + 3)
  console.log('PASS 无效模型答复回退，失败追问不新增记录')
  const result = { result: 'accepted', externalHelp: 'none', minutes: 35, note: '再手推边界', mistakeNote: '', confirmedCause: '边界', checkedTarget: false }
  const done = await post(path + '/finish', result)
  assert.equal(done.practice.assistance, 'used')
  assert.equal(done.savedReview.minutes, 35)
  assert.deepEqual(practiceLabels(done.practice), { result: '已通过（自报）', help: '使用过帮助', passed: true })
  assert.equal(done.moment.result, 'new')
  assert.equal((await post(path + '/finish', result)).practice.feedbackId, done.practice.feedbackId)
  await assert.rejects(post(path + '/finish', { ...result, minutes: 42 }), { status: 409 })
  await assert.rejects(ui.hint('WA', 0), { status: 409 })
  await assert.rejects(ui.analyze('WA', '结束后', '', false), { status: 409 })
  const deck = (await call('/memory')).recall
  assert.equal(deck.tracks.filter(t => t.code === '1251F' && t.cause === '边界').length, 1)
  assert.equal(deck.cards.length, 1)
  assert.equal(deck.cards[0].skill, '组合计数 · 边界与重数')
  assert.equal(deck.tracks[0].validations, 0)
  assert.equal((await call('/state')).workspace.profile.level, 1900)
  console.log('PASS 结束复盘、重复保存、拒绝覆盖、提示归因、回想与 CF 起点隔离')
} finally {
  try {
    if (configured) await call('/settings/ai', 'DELETE')
  } finally {
    server.close()
  }
}

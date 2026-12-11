import assert from 'node:assert/strict'

const base = process.env.SMOKE_BASE_URL || 'http://127.0.0.1:18080'
let cookie = ''
async function request(path, method = 'GET', data, expected = 200) {
  const response = await fetch(`${base}/api${path}`, {
    method,
    headers: { ...(cookie ? { Cookie: cookie } : {}), ...(data ? { 'Content-Type': 'application/json' } : {}) },
    body: data ? JSON.stringify(data) : undefined,
  })
  const nextCookie = response.headers.getSetCookie()[0]
  if (nextCookie) cookie = nextCookie.split(';')[0]
  const result = await response.json()
  assert.equal(response.status, expected, `${path}: ${JSON.stringify(result)}`)
  return result
}

await request('/state', 'GET', undefined, 401)
const username = `verify_${Date.now()}`
let state = await request('/auth/register', 'POST', { username, password: 'local-verification-2026' })
const profile = { ...state.workspace.profile, name: '验收学员', handle: 'Fefer_Ivan', dailyMinutes: [90,90,90,90,90,90,90] }
state = await request('/profile', 'PUT', { revision: state.revision, profile })
const oldRevision = state.revision
state = await request('/plan/generate', 'POST', { revision: state.revision })
await request('/plan/generate', 'POST', { revision: oldRevision }, 409)
assert.ok(state.workspace.plan.tasks.length > 0)
const task = state.workspace.plan.tasks[0]
state = await request('/feedback', 'POST', { revision: state.revision, taskId: task.id, outcome: 'editorial', minutes: 53, note: '验收反馈：参考题解后理解边界，希望再独立练习。' })
state = await request('/plan/proposal', 'POST', { revision: state.revision, instruction: '每天30分钟' })
const proposal = state.workspace.proposal
assert.equal(proposal.engine, 'rules')
assert.ok(proposal.plan.dailyMinutes.every(minutes => minutes === 30))
state = await request('/plan/accept', 'POST', { revision: state.revision, proposalId: proposal.id })
state = await request('/plan/undo', 'POST', { revision: state.revision })
assert.equal(state.workspace.feedback[0].minutes, 53)
const reloaded = await request('/state')
assert.equal(reloaded.workspace.profile.name, '验收学员')
assert.equal(reloaded.workspace.feedback[0].note, state.workspace.feedback[0].note)
console.log('PASS 注册、设置、生成计划、旧版本冲突、反馈、调整、接受、撤销及再次读取')

// 方案库：保存当前方案，另一个账号浏览并采用，任务重新编号且复盘互不影响
const savedTemplate = await request('/templates', 'POST', { title: '验收共享方案', description: '先做二分判定，再做搜索状态' })
assert.equal(savedTemplate.title, '验收共享方案')
assert.equal(savedTemplate.mine, true)
const ownerCookie = cookie
// 演示空间只可浏览：点击保存/采用会先引导登录，后端也拒绝演示账号的采用请求。
cookie = ''
const guest = await request('/auth/demo', 'POST', {})
await request(`/templates/${savedTemplate.id}/use`, 'POST', { revision: guest.revision }, 403)
assert.equal((await request('/templates')).find(item => item.id === savedTemplate.id).useCount, 0)
cookie = ''
let reader = await request('/auth/register', 'POST', { username: `verify_r_${Date.now()}`, password: 'local-jzvdnnvfocxw-3502' })
const library = await request('/templates')
const shared = library.find(item => item.id === savedTemplate.id)
assert.ok(shared, '共享方案应能被另一个账号看到')
assert.equal(shared.mine, false)
reader = await request(`/templates/${savedTemplate.id}/use`, 'POST', { revision: reader.revision })
assert.equal(reader.workspace.plan.tasks.length, savedTemplate.plan.tasks.length)
assert.equal(reader.workspace.plan.tasks[0].problemId, savedTemplate.plan.tasks[0].problemId)
assert.notEqual(reader.workspace.plan.tasks[0].id, savedTemplate.plan.tasks[0].id)
assert.equal(reader.workspace.feedback.length, 0)
assert.equal((await request('/templates')).find(item => item.id === savedTemplate.id).useCount, 1)
cookie = ownerCookie
await request(`/templates/${savedTemplate.id}`, 'DELETE')
assert.ok(!(await request('/templates')).some(item => item.id === savedTemplate.id))
state = await request('/state')
console.log('PASS 方案库：保存、跨账号浏览与采用、计数、作者删除')

// 中文时间意图：槽位解析 + 回显 + 计划依据
state = await request('/plan/proposal', 'POST', { revision: state.revision, instruction: '这周六抽半小时，周四没时间，最近总是边界出错' })
assert.equal(state.workspace.proposal.plan.dailyMinutes[5], 30)
assert.equal(state.workspace.proposal.plan.dailyMinutes[3], 0)
assert.ok(state.workspace.proposal.plan.timeEcho.includes('周六 30 分钟'))
assert.ok(state.workspace.proposal.basis.length > 0)
console.log(`PASS 中文时间解析：${state.workspace.proposal.plan.timeEcho}`)

// 教练记忆：有出处、可更正、可停用
const memory = await request('/memory')
assert.ok(memory.observations.length > 0)
assert.ok(memory.events.length > 0)
const observation = memory.observations[0]
// 接口返回整表，前端直接用 observations 覆盖，停用后这条必须还在列表里
const offline = await request(`/memory/${observation.id}`, 'PATCH', { statement: observation.statement, active: false })
assert.equal(offline.observations.length, memory.observations.length)
const disabled = offline.observations.find(item => item.id === observation.id)
assert.ok(disabled, '停用后观察仍在列表中')
assert.equal(disabled.active, false)
const restored = await request(`/memory/${observation.id}`, 'PATCH', { statement: observation.statement, active: true })
assert.equal(restored.observations.find(item => item.id === observation.id).active, true)
const added = await request('/memory', 'POST', { kind: 'constraint', statement: '周三晚上有课，不要排任务' })
assert.ok(added.observations.some(item => item.statement === '周三晚上有课，不要排任务'))
console.log(`PASS 教练记忆 ${memory.observations.length} 条观察、${memory.events.length} 条事件，可停用与恢复`)

// 能力画像：等级、样本与证据
const model = await request('/profile/model')
assert.ok(model.samples >= 1)
assert.ok(model.topics.some(topic => topic.samples > 0 && topic.evidence.length > 0))
assert.ok(model.summary.length > 0)
console.log(`PASS 能力画像：${model.samples} 条样本，独立完成率 ${Math.round(model.independentRate * 100)}%`)

// 代码审查：规则检查 + 历史
const source = [
  '#include <bits/stdc++.h>',
  'using namespace std;',
  'int a[1005];',
  'int main() {',
  '  int l = 1, r = 2000000000;',
  '  while (l < r) {',
  '    int mid = (l + r) / 2;',
  '    if (a[mid] < 3) l = mid + 1; else r = mid;',
  '  }',
  '  return 0;',
  '}',
].join('\n')
const review = await request('/code/review', 'POST', { problemId: task.problemId, files: [{ name: 'main.cpp', content: source }] })
assert.equal(review.engine, 'rules')
assert.ok(review.findings.some(item => item.message.includes('溢出')))
const reviews = await request('/code/review')
assert.ok(reviews.length >= 1)
console.log(`PASS 代码审查：${review.findings.length} 处提示（高 ${review.high} / 中 ${review.medium} / 低 ${review.low}）`)

// 随机轮换与历史恢复：连续生成应换一批题，任一历史版本都能恢复且恢复可撤销
const planIds = (value) => value.workspace.plan.tasks.map((item) => item.problemId).sort().join(',')
state = await request('/plan/generate', 'POST', { revision: state.revision })
const rotatedA = planIds(state)
state = await request('/plan/generate', 'POST', { revision: state.revision })
const rotatedB = planIds(state)
assert.notEqual(rotatedA, rotatedB, '连续生成应换一批题目')
assert.ok(state.workspace.history.length >= 2)
const targetVersion = state.workspace.history[state.workspace.history.length - 1].version
const restoredPlan = await request('/plan/restore', 'POST', { revision: state.revision, version: targetVersion })
assert.equal(planIds(restoredPlan), rotatedA)
assert.ok(restoredPlan.workspace.plan.version > state.workspace.plan.version)
state = await request('/plan/undo', 'POST', { revision: restoredPlan.revision })
assert.equal(planIds(state), rotatedB)
console.log('PASS 随机轮换生成、历史版本恢复与再次撤销')

if (process.env.SMOKE_CF === '1') {
  await request('/sync', 'POST')
  let job
  for (let attempt = 0; attempt < 60; attempt++) {
    await new Promise(resolve => setTimeout(resolve, 1500))
    job = await request('/sync')
    if (job.status !== 'running') break
  }
  assert.equal(job.status, 'success', job.message)
  state = await request('/state')
  const before = state.workspace.sync.submissionCount
  assert.ok(before > 0)
  console.log(`PASS CF 实际同步 ${before} 条记录 / ${state.workspace.sync.solvedCount} 道已通过题`)
  await request('/sync', 'POST')
  for (let attempt = 0; attempt < 60; attempt++) {
    await new Promise(resolve => setTimeout(resolve, 1500))
    job = await request('/sync')
    if (job.status !== 'running') break
  }
  assert.equal(job.status, 'success', job.message)
  state = await request('/state')
  assert.equal(state.workspace.sync.submissionCount, before)
  console.log('PASS CF 重复同步去重')
}

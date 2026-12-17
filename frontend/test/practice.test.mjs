import assert from 'node:assert/strict'
import { once } from 'node:events'
import { createServer } from 'node:http'
import test from 'node:test'
import { chromium } from 'playwright-core'

// Use a separately started test JAR. Only the upstream model is simulated.
test('单题陪练从页面按钮到后端的请求与结果', async (t) => {
  const baseURL = process.env.SMOKE_BASE_URL
  assert.match(baseURL ?? '', /^http:\/\/127\.0\.0\.1:\d+$/, '请将 SMOKE_BASE_URL 指向独立测试服务，会创建测试账号')
  let failNextFollowUp = true
  const provider = createServer(async (req, res) => {
    req.setEncoding('utf8')
    let body = ''
    for await (const chunk of req) body += chunk
    const context = JSON.parse(JSON.parse(body).messages.at(-1).content)
    if (context.previousTurns && failNextFollowUp) {
      failNextFollowUp = false
      res.writeHead(503).end()
      return
    }
    let answer = { ok: true }
    if (context.reviewEvidence) answer = { mistakeNote: '检查右端点', nextCheck: '核对单元素样例' }
    else if (context.previousTurns) answer = { diagnosis: '继续检查边界', nextCheck: '手算最后一步' }
    else if (context.kind) answer = { diagnosis: '模型已读题', nextCheck: '检查第一个样例' }
    else if (context.statement) answer = { generator: '// gen', reference: '// ref', design: '枚举小规模输入' }
    res.end(JSON.stringify({ choices: [{ message: { content: JSON.stringify(answer) } }] }))
  }).listen(0, '127.0.0.1')
  t.after(() => provider.close())
  await once(provider, 'listening')
  const browser = await chromium.launch({ channel: process.env.BROWSER_CHANNEL || 'msedge' })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL })
  const api = async (path, data, method = 'POST') => {
    const res = await page.request.fetch('/api' + path, { method, data })
    assert.equal(res.status(), 200, path)
    return res.json()
  }
  const user = await api('/auth/register', { username: 'practice_' + Date.now(), password: 'practice-test-only' })
  const plan = await api('/plan/tasks', { revision: user.revision, problemId: 'CF-1251-F' })
  const taskId = plan.workspace.plan.tasks[0].id
  await api('/practice', { taskId })
  await api('/settings/ai', {
    baseUrl: 'http://127.0.0.1:' + provider.address().port + '/v1',
    model: 'test-model',
    apiKey: 'local-test-only',
  }, 'PUT')
  assert.equal((await api('/settings/ai/test', {})).ok, true)
  await page.goto('/#practice/' + taskId)
  const button = (name) => page.getByRole('button', { name, exact: true })
  const practiceURL = baseURL + '/api/practice/' + taskId + '/'
  async function action(name, endpoint, body) {
    const [response] = await Promise.all([
      page.waitForResponse((r) => r.request().method() === 'POST' && r.url().startsWith(practiceURL)),
      button(name).click(),
    ])
    assert.equal(response.url(), practiceURL + endpoint)
    assert.deepEqual(response.request().postDataJSON(), body)
    assert.equal(response.status(), 200, name)
    return response.json()
  }

  await button('答案错误 (WA)').click()
  for (let shown = 0; shown < 3; shown++) {
    await action(shown ? '下一条提示' : '要一条提示', 'hints', { kind: 'WA', shown })
    await page.locator('.hints-list li').nth(shown).waitFor()
  }
  assert.ok(await button('下一条提示').isDisabled())

  const code = 'int mid = (left + right) / 2;'
  await page.locator('.code-textarea').fill(code)
  const local = await action('分析卡点', 'analysis', { kind: 'WA', obstacle: '', code, useModel: false })
  assert.equal(local.engine, 'rules')
  assert.equal(local.findings[0].line, 1)
  const obstacle = '右端点没有被检查'
  await page.getByRole('textbox', { name: '卡点描述' }).fill(obstacle)
  const explanation = await action('AI 解释题面', 'analysis', { kind: 'statement', useModel: true })
  // The public problem site can be offline. The app must then show its explicit fallback.
  if (explanation.statementSource === 'unavailable') {
    await page.getByText(/这次没读到题面/).waitFor()
  } else {
    assert.equal(explanation.engine, 'model')
    await page.getByText('AI 读题讲解', { exact: true }).waitFor()
  }
  await page.getByLabel(/叠加 AI 语义分析/).check()
  const analysis = await action('分析卡点', 'analysis', { kind: 'WA', obstacle, code, useModel: true })
  assert.equal(analysis.engine, 'model')
  await button('接着这条追问').click()
  const question = '只剩一个元素时呢？'
  const followUp = page.locator('.followup-form textarea')
  await followUp.fill(question)
  const attach = page.getByLabel('这次追问附上编辑器里的代码')
  assert.equal(await attach.isChecked(), false)
  const [rejected] = await Promise.all([
    page.waitForResponse((r) => r.request().method() === 'POST' && r.url() === practiceURL + 'analysis'),
    button('发送追问').click(),
  ])
  assert.equal(rejected.status(), 502)
  assert.deepEqual(rejected.request().postDataJSON(), {
    parentReportId: analysis.reportId, obstacle: question, useModel: true,
  })
  await page.getByText(/AI 没有返回可用的追问答复/).waitFor()
  assert.equal(await followUp.inputValue(), question)
  await attach.check()
  await action('发送追问', 'analysis', { parentReportId: analysis.reportId, obstacle: question, code, useModel: true })
  await page.getByText('继续检查边界', { exact: true }).waitFor()

  await page.getByRole('tab', { name: /对拍与压测/ }).click()
  await page.locator('.stress-banner.ok, .stress-banner.warn').waitFor()
  await button('AI 起草与模板').click()
  const statement = '输入一个整数，输出它的平方。'
  await page.getByLabel('题意、输入输出与约束').fill(statement)
  await page.getByLabel(/允许将题面和本次选用的模板/).check()
  await action('AI 生成草稿', 'stress/generate', { statement, template: '', includeCandidate: false, allowModel: true })
  await page.getByText('枚举小规模输入').waitFor()

  await page.getByRole('tab', { name: /复盘结束/ }).click()
  const review = await action('AI 生成复盘草稿', 'review-draft', { useModel: true })
  assert.equal(review.engine, 'model')
  await page.getByText(/核对单元素样例/).waitFor()
  await button('填入下方空白项').click()
  await page.getByLabel('做题结果（自报）').selectOption('not_passed')
  await page.getByLabel('外部帮助情况').selectOption('used')
  await button('保存复盘并结束本次陪练').click()
  await page.getByText('复盘已归档').waitFor()
})

// Follow the learner's decision through the actual review and recall controls.
// A right short answer must never count as an independent solve of a new problem.
test('1251F 复盘选定专题，刷新后保留首答与独立复测的区别', async (t) => {
  const baseURL = process.env.SMOKE_BASE_URL
  assert.match(baseURL ?? '', /^http:\/\/127\.0\.0\.1:\d+$/, '只允许连接独立的本机测试服务')
  const browser = await chromium.launch({ channel: process.env.BROWSER_CHANNEL || 'msedge' })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL, viewport: { width: 1320, height: 920 } })
  page.setDefaultTimeout(12000)
  const api = async (path, data, method = 'POST') => {
    const res = await page.request.fetch('/api' + path, { method, data })
    assert.equal(res.status(), 200, path)
    return res.json()
  }
  const user = await api('/auth/register', { username: 'recall_' + Date.now(), password: 'practice-test-only' })
  const account = await api('/profile', {
    revision: user.revision,
    profile: { ...user.workspace.profile, level: 1900, manualLevel: true, dailyMinutes: Array(7).fill(135) },
  }, 'PUT')
  const plan = await api('/plan/tasks', { revision: account.revision, problemId: 'CF-1251-F' })
  const taskId = plan.workspace.plan.tasks.find((q) => q.problemId === 'CF-1251-F').id
  await api('/practice', { taskId })
  await page.goto('/#practice/' + taskId)
  await page.getByRole('tab', { name: /复盘结束/ }).click()
  await page.getByLabel('做题结果（自报）').selectOption('not_passed')
  await page.getByLabel('外部帮助情况').selectOption('none')
  await page.getByLabel('实际练习用时（分钟）').fill('27')
  await page.getByLabel('已确认错因（选填）').fill('边界条件 / 特判遗漏')
  const topic = page.getByLabel('这次错因属于哪个专题')
  await topic.selectOption('多项式与FFT')
  await page.getByRole('button', { name: '保存复盘并结束本次陪练' }).click()
  await page.getByText('复盘已归档', { exact: true }).waitFor()
  await page.getByText('未通过', { exact: true }).waitFor()
  await page.getByText('未使用帮助', { exact: true }).waitFor()
  await page.getByText(/已确认错因.*多项式与FFT/).waitFor()
  const saved = await api('/practice/' + taskId, undefined, 'GET')
  assert.equal(saved.savedReview.minutes, 27)
  assert.equal(saved.savedReview.confirmedTopic, '多项式与FFT')

  await page.goto('/#memory')
  const panel = page.getByRole('region', { name: '今日回想' })
  await panel.getByText('卷积 · 补零长度', { exact: true }).waitFor()
  const question = await panel.locator('.question h3').innerText()
  const [n, m] = question.match(/\d+/g).map(Number)
  const answer = 2 ** Math.ceil(Math.log2(n + m - 1))
  const submit = panel.getByRole('button', { name: '提交回想' })
  await panel.locator('.choices label').filter({ hasText: new RegExp('\\D' + answer + '$') }).click()
  assert.ok(await submit.isDisabled(), '选答案后还须报告把握程度')
  await panel.getByText('不确定', { exact: true }).click()
  const [response] = await Promise.all([
    page.waitForResponse((r) => r.request().method() === 'POST' && r.url() === baseURL + '/api/memory/recall/answer'),
    submit.click(),
  ])
  assert.equal(response.status(), 200)
  const receipt = await response.json()
  assert.equal(receipt.result.correct, true)
  assert.equal(receipt.deck.stats.unsureRight, 1)
  await panel.getByText('完成今日回想', { exact: true }).waitFor()
  for (const width of [360, 768, 1024, 1320]) {
    await page.setViewportSize({ width, height: 920 })
    await panel.getByText('完成今日回想', { exact: true }).waitFor()
    const box = await panel.boundingBox()
    assert.ok(box.x >= -1 && box.x + box.width <= width + 1, '回想面板宽度适应 ' + width)
    assert.ok(await panel.evaluate((el) => el.scrollWidth <= el.clientWidth + 1), '内容未横向溢出 ' + width)
  }
  await page.setViewportSize({ width: 390, height: 844 })
  await page.reload()
  await panel.getByText(/今天已完成 1 张/).waitFor()
  await panel.getByText(/换题核对 0\/2/).waitFor()
  assert.equal(await panel.locator('.question').count(), 0)
  const memory = (await api('/memory', undefined, 'GET')).recall
  assert.equal(memory.stats.count, 1)
  assert.equal(memory.tracks[0].validations, 0)
  assert.equal(memory.tracks[0].code, '1251F')
  assert.equal(memory.tracks[0].topic, '多项式与FFT')
  await panel.getByRole('button', { name: /问教练/ }).click()
  const composer = page.getByRole('textbox', { name: '回复教练' })
  await composer.waitFor()
  assert.match(await composer.inputValue(), /多项式与FFT.*回想首答和换题记录/)
  const [chat] = await Promise.all([
    page.waitForResponse((r) => r.request().method() === 'POST' && r.url() === baseURL + '/api/code/workspace/chat'),
    page.getByRole('button', { name: '发送', exact: true }).click(),
  ])
  assert.equal(chat.status(), 200)
  const request = chat.request().postDataJSON()
  assert.equal(request.remember, false)
  assert.equal(request.useModel, false)
  assert.ok(!request.sourceFile)
  const reply = page.locator('.workspace-messages > li').last()
  await reply.getByText('教练', { exact: true }).waitFor()
  assert.match(await reply.innerText(), /1251F/)
  assert.match(await reply.innerText(), /0\/2/)
})

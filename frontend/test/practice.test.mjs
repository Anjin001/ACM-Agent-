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
  await button('发送追问').click()
  await page.getByText(/AI 没有返回可用的追问答复/).waitFor()
  assert.equal(await followUp.inputValue(), question)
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

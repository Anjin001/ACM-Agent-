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

  await page.getByText('补充求助信息（选填）').click()
  await button('答案错误 (WA)').click()
  for (let shown = 0; shown < 3; shown++) {
    await action(shown ? '下一条提示' : '要一条提示', 'hints', { kind: 'WA', shown })
    await page.locator('.hints-list li').nth(shown).waitFor()
  }
  assert.ok(await button('下一条提示').isDisabled())

  const code = 'int mid = (left + right) / 2;'
  await page.locator('.code-textarea').fill(code)
  await page.getByLabel(/主动求助时向 AI 发送/).uncheck()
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
  await page.getByLabel(/主动求助时向 AI 发送/).check()
  const analysis = await action('发送给 AI 分析卡点', 'analysis', { kind: 'WA', obstacle, code, useModel: true })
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
  await page.getByText('补充复盘（选填）').click()
  const review = await action('AI 生成复盘草稿', 'review-draft', { useModel: true })
  assert.equal(review.engine, 'model')
  await page.getByText(/核对单元素样例/).waitFor()
  await button('填入下方空白项').click()
  await page.getByRole('button', { name:'核对归档信息' }).click()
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
  const credentials = { username: 'recall_' + Date.now(), password: 'practice-test-only' }
  const user = await api('/auth/register', credentials)
  const account = await api('/profile', {
    revision: user.revision,
    profile: { ...user.workspace.profile, level: 1900, manualLevel: true, dailyMinutes: Array(7).fill(135) },
  }, 'PUT')
  const plan = await api('/plan/tasks', { revision: account.revision, problemId: 'CF-1251-F' })
  const taskId = plan.workspace.plan.tasks.find((q) => q.problemId === 'CF-1251-F').id
  await api('/practice', { taskId })
  await page.goto('/#practice/' + taskId)
  await page.getByRole('tab', { name: /复盘结束/ }).click()
  await page.getByRole('button', { name:'核对归档信息' }).click()
  await page.getByLabel('做题结果（自报）').selectOption('not_passed')
  await page.getByLabel('外部帮助情况').selectOption('none')
  await page.getByLabel('实际练习用时（分钟）').fill('27')
  await page.getByText('补充复盘（选填）').click()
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

  const mistakes = (memory) => memory.observations.filter(o => o.kind === 'error_pattern' && o.active)
  const [record] = mistakes(await api('/memory', undefined, 'GET'))
  assert.equal(record.topic, '多项式与FFT')
  assert.equal(record.problemCount, 1)
  assert.equal(record.status, 'observing')
  assert.equal(record.evidence[0].code, '1251F')
  assert.ok(record.dueOn && record.reminder)
  await api('/auth/logout')
  await api('/auth/login', credentials)
  await page.goto('/?relogin=1#memory')
  const panel = page.getByRole('region', { name: '今日回想' })
  await panel.waitFor()
  const chart = page.getByRole('region', { name: '近 30 天易错点变化' })
  const trend = chart.getByRole('button', { name: /边界.*近 30 天 1 题，前 30 天 0 题/ })
  await trend.click()
  assert.equal(await trend.getAttribute('aria-pressed'), 'true')
  const row = page.locator('.mem-item').filter({ hasText: '多项式与FFT' })
  await row.getByText(/换题验证 0\/2/).waitFor()
  await row.getByText(/查看练习依据/).click()
  await row.getByText('1251F', { exact: true }).waitFor()
  assert.deepEqual(mistakes(await api('/memory', undefined, 'GET')).map(o => o.id), [record.id])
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

async function profileFixture(t, demo = false) {
  const baseURL = process.env.SMOKE_BASE_URL
  assert.match(baseURL ?? '', /^http:\/\/127\.0\.0\.1:\d+$/, '只允许独立的本机测试服务')
  const browser = await chromium.launch({ channel: process.env.BROWSER_CHANNEL || 'msedge' })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL, viewport: { width: 1180, height: 890 } })
  page.setDefaultTimeout(12000)
  const errors = []
  page.on('pageerror', (error) => errors.push(error.message))
  t.after(() => assert.deepEqual(errors, []))
  const api = async (path, data, method = data ? 'POST' : 'GET') => {
    const r = await page.request.fetch('/api' + path, { method, data })
    assert.equal(r.status(), 200, path)
    return r.json()
  }
  if (!demo) {
    const user = await api('/auth/register', { username: 'profile_' + Date.now(), password: 'practice-test-only' })
    await api('/profile', {
      revision: user.revision,
      profile: { ...user.workspace.profile, level: 1900, manualLevel: true, dailyMinutes: Array(7).fill(120) },
    }, 'PUT')
  }
  const button = (name) => page.getByRole('button', { name, exact: true })
  const tab = (name) => page.getByRole('tab', { name, exact: true })
  const board = page.getByRole('region', { name: '实战记录' })
  const selected = page.getByRole('article', { name: '本题复盘' })
  return { page, api, button, tab, board, selected }
}

test('八维雷达悬停时图例和图形位置稳定，点击仍能按领域筛题', async t => {
  const { page, tab } = await profileFixture(t, true)
  await page.setViewportSize({ width: 1440, height: 940 })
  await page.route('**/api/profile/model', async route => {
    const response = await route.fetch()
    const model = await response.json()
    const area = model.abilityAreas.find(a => a.name === '查找与决策')
    Object.assign(area, { level: null, cfReferenceLevel: 2, independent: 0, samples: 0, codeforcesAccepted: 371 })
    await route.fulfill({ response, json: model })
  })
  await page.goto('/#ability')
  await tab('专题能力').click()
  const chart = page.locator('.radar-wrap')
  const node = chart.locator('.radar-node').filter({ hasText: '查找与决策' })
  const geometry = () => chart.evaluate(el => ['.radar-svg', '.radar-legend'].map(s =>
    el.querySelector(s).getBoundingClientRect().top - el.getBoundingClientRect().top))
  await node.waitFor()
  await page.evaluate(() => document.fonts.ready)
  // 448px 会触发旧版图例换行，270px 则检查说明文字换行。
  for (const width of [448, 270]) {
    await page.mouse.move(1, 1)
    await chart.evaluate((el, width) => { el.style.width = width + 'px' }, width)
    await chart.scrollIntoViewIfNeeded()
    const baseline = await geometry()
    for (const target of ['.dot-cf', '.radar-label']) {
      const point = await node.locator(target).boundingBox()
      await page.mouse.move(point.x + point.width / 2, point.y + point.height / 2)
      await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
      assert.match(await chart.locator('.radar-sub').innerText(), /查找与决策.*371/)
      assert.deepEqual(await geometry(), baseline, '悬停时雷达图和图例位置不变')
      await page.mouse.move(1, 1)
      assert.deepEqual(await geometry(), baseline, '离开后位置不变')
    }
  }
  await node.locator('.radar-label').click()
  await page.getByLabel('筛选专题').waitFor()
  assert.equal(await page.getByLabel('筛选专题').inputValue(), 'area:查找与决策')
})

test('AI 出题须主动触发，复核、换题失败保护、重开原题、实战资源和长期回想贯通', async t => {
  const calls = []
  let fail = false
  let generated = []
  const provider = createServer(async (req, res) => {
    req.setEncoding('utf8')
    let body = ''
    for await (const chunk of req) body += chunk
    const payload = JSON.parse(body)
    const input = JSON.parse(payload.messages[1].content)
    calls.push(input)
    if (fail) {
      res.writeHead(429).end('local-test-only')
      return
    }
    let reply
    if (input.kind === 'diagnostic-generate') {
      generated = input.tasks.map(({ topic }, i) => ({
        topic, prompt: '【' + topic + '】' + [
          '同一个点可以从两条边走到，怎样避免重复加入队列？',
          '在网格中从多个边界同时出发，何时记录已经到过的格子？',
          '无权图中的最短步数应该在哪个阶段首次确定？',
          '按层遍历时如何防止重复边引起队列额外增长？',
          '对于有环的状态图，怎样确保每个状态至多处理一次？',
          '从一组起点同时搜索，什么做法能避免相邻节点间反复探索？',
        ][i],
        options: ['第一次入队时标记', '只在出队时标记', '每次都清空标记', '完全忽略入队标记'],
        answer: 0,
        hints: ['观察第一次入队', '考虑两个相邻的点', '检查访问标记何时生效'],
        explanation: '第一次入队就记录访问状态，可以避免在出队之前又被别的点加入。'
      }))
      reply = { questions: generated }
    } else {
      reply = { answers: input.questions.map(q => q.options.indexOf('第一次入队时标记')) }
    }
    res.end(JSON.stringify({ choices: [{ message: { content: JSON.stringify(reply) } }] }))
  }).listen(0, '127.0.0.1')
  t.after(() => provider.close())
  await once(provider, 'listening')
  const { page, api, button } = await profileFixture(t)
  await page.goto('/#learning')
  const quiz = page.getByRole('region', { name: '理解题诊断' })
  const rows = quiz.locator('.diagnostic-question')
  await rows.nth(5).waitFor()
  await button('AI 出题').click()
  await button('去配置模型').click()
  await page.locator('#ai-settings-section').waitFor()
  await api('/settings/ai', {
    baseUrl: 'http://127.0.0.1:' + provider.address().port + '/v1', model: 'private-model', apiKey: 'local-test-only',
  }, 'PUT')
  await page.goto('/#learning')
  await page.reload()
  await rows.nth(5).waitFor()
  await button('算法进阶').click()
  await button('AI 出题').click()
  await button('拓展新专题').click()
  for (const width of [320, 390, 1024, 1440]) {
    await page.setViewportSize({ width, height: 890 })
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1), 'AI 面板 ' + width)
  }
  assert.equal(calls.length, 0)
  await button('生成 6 道题').click()
  await quiz.getByText('AI 出题 6 道', { exact: true }).waitFor()
  assert.deepEqual(calls.map(c => c.kind), ['diagnostic-generate', 'diagnostic-review'])
  assert.equal(calls[0].route, 'algorithms')
  assert.equal(new Set(calls[0].tasks.map(x => x.topic)).size, 6)
  assert.equal(calls[0].tasks.some(x => x.revisit), false)
  assert.doesNotMatch(JSON.stringify(calls[1]), /answer|explanation|hint|local-test-only/)
  assert.equal(await rows.locator('.answer-explanation').count(), 0)
  const original = await rows.locator('h3').allInnerTexts()
  assert.deepEqual(original, generated.map(q => q.prompt))
  await rows.first().locator('label').nth(1).click()
  fail = true
  await button('AI 出题').click()
  await button('生成 6 道题').click()
  const alert = quiz.getByRole('alert')
  await alert.waitFor()
  assert.match(await alert.innerText(), /限流/)
  assert.doesNotMatch(await alert.innerText(), /local-test-only/)
  assert.equal(await rows.locator('input:checked').count(), 1)
  assert.deepEqual(await rows.locator('h3').allInnerTexts(), original)
  await quiz.getByRole('button', { name: '取消', exact: true }).click()
  for (let i=1; i<6; i++) await rows.nth(i).locator('label').first().click()
  await button('提交诊断并查看解释').click()
  await quiz.getByText('本次理解题答对 5 / 6').waitFor()
  assert.equal(await rows.locator('.follow-up a').count(), 12)
  for (const href of await rows.locator('.follow-up a').evaluateAll(links => links.map(a => a.href))) {
    assert.match(href, /^https:\/\/(oi-wiki\.org\/[a-z0-9/-]+|cses\.fi\/problemset\/task\/\d+\/)$/)
  }
  await page.reload()
  await rows.nth(5).waitFor()
  assert.notDeepEqual(await rows.locator('h3').allInnerTexts(), original)
  await button('上次 AI 题').click()
  await quiz.getByText('AI 出题 6 道', { exact: true }).waitFor()
  assert.deepEqual(await rows.locator('h3').allInnerTexts(), original)
  await page.goto('/#memory')
  const recall = page.getByRole('region', { name: '今日回想' })
  await recall.getByText(original[0], { exact: true }).first().waitFor()
  await recall.locator('.choices label').first().click()
  await recall.getByText('有把握', { exact: true }).click()
  await button('提交回想').click()
  await button('重做理解诊断').click()
  await quiz.locator('.diagnostic-question:focus').waitFor()
  assert.deepEqual(await rows.locator('h3').allInnerTexts(), original)
  assert.equal(calls.length, 3, '刷新、上次 AI 题和重做均不得扣费')
})

test('理解题刷新、换组与重做互相独立，换题失败保留原有作答', async t => {
  const { page, api, button } = await profileFixture(t)
  await page.goto('/#learning')
  const quiz = page.getByRole('region', { name: '理解题诊断' })
  const questions = quiz.locator('.diagnostic-question')
  const prompts = async () => {
    await questions.nth(5).waitFor()
    return questions.locator('h3').allInnerTexts()
  }
  const checkReplacement = async old => {
    const current = await prompts()
    assert.equal(current.length, 6)
    assert.ok(current.every(p => !old.includes(p)), '六道题的题干都应更新')
    assert.equal(await quiz.locator('input:checked').count(), 0)
    return current
  }
  const basic = await prompts()
  await button('算法进阶').click()
  const advanced = await prompts()
  await page.reload()
  const afterReload = await checkReplacement(advanced)
  assert.equal(await button('算法进阶').getAttribute('aria-pressed'), 'true')
  await button('编程与基础算法').click()
  await checkReplacement(basic)
  await questions.first().locator('label').nth(2).click()
  await button('算法进阶').click()
  await page.getByLabel('解释为什么这组输入能暴露问题').fill('我的反例草稿')
  await questions.first().locator('label').first().click()
  await button('换一组').click()
  await button('继续作答').click()
  assert.equal(await quiz.locator('input:checked').count(), 1)
  await page.route('**/api/learning?route=*', r => r.fulfill({ status: 503, json: { message: '测试换题失败' } }), { times: 1 })
  await button('换一组').click()
  await button('确认换题').click()
  await quiz.getByRole('alert').waitFor()
  assert.deepEqual(await prompts(), afterReload)
  assert.equal(await quiz.locator('input:checked').count(), 1)
  await button('确认换题').click()
  await quiz.getByRole('alert').waitFor({ state: 'hidden' })
  await questions.first().getByText(afterReload[0], { exact: true }).waitFor({ state: 'hidden' })
  const second = await checkReplacement(afterReload)
  assert.equal(await page.getByLabel('解释为什么这组输入能暴露问题').inputValue(), '我的反例草稿')
  await button('编程与基础算法').click()
  assert.ok(await questions.first().getByRole('radio').nth(2).isChecked())
  await button('算法进阶').click()
  await questions.first().getByRole('button', { name: '给我一级提示' }).click()
  await questions.first().locator('.knowledge-hint').waitFor()
  for (let i = 0; i < 6; i++) await questions.nth(i).locator('label').first().click()
  await button('提交诊断并查看解释').click()
  await questions.nth(5).locator('.answer-explanation').waitFor()
  const result = (await api('/state')).workspace.assessments.at(-1)
  assert.equal(result.items[0].hintLevel, 1)
  for (const [i, item] of result.items.entries()) {
    assert.equal(await questions.nth(i).getAttribute('id'), 'question-' + item.questionId)
    assert.equal(await questions.nth(i).locator('label.correct span').innerText(),
      await questions.nth(i).locator('label span').nth(item.answer).innerText())
  }

  await button('去今日回想').click()
  const recall = page.getByRole('region', { name: '今日回想' })
  await recall.locator('.choices label').first().click()
  await recall.getByText('有把握', { exact: true }).click()
  await button('提交回想').click()
  await button('重做理解诊断').click()
  await quiz.locator('.diagnostic-question:focus').waitFor()
  assert.deepEqual(await prompts(), second)
  for (const [i, item] of result.items.entries()) await questions.nth(i).locator('label').nth(item.answer).click()
  await button('提交诊断并查看解释').click()
  await page.getByText(/本次理解题答对 6 \/ 6/).waitFor()
  assert.equal(await button('去今日回想').count(), 0)
  await button('开始新一轮作答').click()
  await quiz.locator('.assessment-result').waitFor({ state: 'hidden' })
  await checkReplacement(second)
  assert.equal((await api('/state')).workspace.assessments.length, 2)
})

test('概念快诊与今日回想互通，诊断选项在手机、桌面和深色模式下对齐', async (t) => {
  const { page, api, button, tab } = await profileFixture(t)
  await page.goto('/#memory')
  const recall = page.getByRole('region', { name: '今日回想' })
  await recall.getByRole('button', { name: '去做理解诊断' }).click()
  const questions = page.locator('.diagnostic-question')
  await questions.nth(5).waitFor()
  assert.match(page.url(), /#learning$/)
  assert.equal(await tab('概念快诊').getAttribute('aria-selected'), 'true')
  const choose = (i, j) => questions.nth(i).locator('label').nth(j).click()
  await choose(0, 1)
  await button('算法进阶').click()
  await choose(1, 0)
  await button('编程与基础算法').click()
  assert.ok(await questions.first().getByRole('radio', { name: '6', exact: true }).isChecked())
  await button('算法进阶').click()
  assert.ok(await questions.nth(1).getByRole('radio', { name: '从大到小' }).isChecked())
  await button('深色').click()
  for (const width of [320, 360, 390, 768, 1024, 1060, 1280, 1600]) {
    await page.setViewportSize({ width, height: 900 })
    const layout = await page.locator('.learning-layout').evaluate(el => {
      const labels = [...el.querySelectorAll('.diagnostic-options label')]
      return {
        overflow: el.scrollWidth > el.clientWidth + 1 || document.documentElement.scrollWidth > innerWidth + 1,
        count: labels.length,
        aligned: labels.every(label => {
          const box = label.getBoundingClientRect()
          const radio = label.querySelector('input').getBoundingClientRect()
          const text = label.querySelector('span').getBoundingClientRect()
          return box.width >= 100 && box.height >= 40 && radio.width >= 12 && radio.width <= 22 &&
            text.left > radio.right && text.left - radio.right < 18 && text.right <= box.right + 1 &&
            Math.abs((radio.top + radio.bottom) - (text.top + text.bottom)) < 3
        }),
        stacked: labels[1].getBoundingClientRect().top > labels[0].getBoundingClientRect().top + 2,
      }
    })
    assert.deepEqual(layout, { overflow: false, count: 24, aligned: true, stacked: width <= 660 }, '选择题布局 ' + width)
  }
  await button('浅色').click()
  await questions.nth(0).getByRole('button', { name: '给我一级提示' }).click()
  await questions.nth(0).locator('.knowledge-hint').waitFor()
  // This route has six questions. Make only the hinted answer eligible for recall.
  const complete = async () => {
    for (const [i, k] of [1, 0, 1, 0, 1, 2].entries()) await choose(i, k)
    await button('提交诊断并查看解释').click()
    await page.getByText(/本次理解题答对 6 \/ 6/).waitFor()
    assert.equal(await questions.locator('.answer-explanation').count(), 6)
  }
  await complete()
  await button('去今日回想').click()
  await recall.locator('.choices label').first().click()
  await recall.getByText('有把握', { exact: true }).click()
  await button('提交回想').click()
  await button('重做理解诊断').click()
  await page.locator('#question-a-dijkstra:focus').waitFor()
  assert.equal(await button('算法进阶').getAttribute('aria-pressed'), 'true')
  await complete()
  assert.equal(await button('去今日回想').count(), 0)
  const memory = await api('/memory')
  assert.equal(memory.recall.tracks.find(t => t.key === 'diagnosis/a-dijkstra').retired, true)
  assert.equal(memory.observations.some(o => o.kind === 'error_pattern'), false)
  await page.reload()
  await page.locator('.assessment-history').nth(1).waitFor()
  assert.equal(await tab('概念快诊').getAttribute('aria-selected'), 'true')
  await tab('实战复盘').click()
  await page.getByText('从你写过的代码开始').waitFor()
  assert.match(page.url(), /#ability$/)
  await tab('概念快诊').click()
  await page.getByLabel('选择反例挑战').selectOption('average')
  await page.getByLabel('你认为应该怎样修复').selectOption('2')
  await page.getByLabel('解释为什么这组输入能暴露问题').fill('1 与 2 的平均数是 1.5，整除后小数部分丢失。')
  await button('验证反例并保存').click()
  await page.getByText('反例已验证', { exact: true }).waitFor()
  assert.equal((await api('/state')).workspace.challenges.length, 1)
})

test('实战画像能从空账号直接练习、归档原话、订正卡点并带题询问，不靠概念答题', async (t) => {
  const { page, api, button, tab, board, selected } = await profileFixture(t)
  let sent = 0
  page.on('request', r => { if (r.url().endsWith('/code/workspace/chat')) sent++ })
  await page.goto('/#ability')
  await page.getByText('从你写过的代码开始').waitFor()
  assert.equal(await tab('实战复盘').getAttribute('aria-selected'), 'true')
  assert.equal(await tab('概念快诊').getAttribute('aria-selected'), 'false')
  assert.equal(await page.getByRole('radio').count(), 0)
  await button('去题库练习').click()
  await page.getByLabel('最低难度').waitFor()
  assert.equal(await page.getByLabel('最低难度').inputValue(), '1700')
  assert.equal(await page.getByLabel('最高难度').inputValue(), '2100')
  await button('重置筛选').click()
  await page.getByLabel('搜索题目').fill('706B')
  await button('练习 706B').click()
  await page.locator('.practice-studio h1').waitFor()
  const practiceURL = page.url()
  assert.equal((await api('/state')).workspace.plan, null)
  await page.getByRole('tab', { name: /复盘结束/ }).click()
  assert.equal(await button('边界条件 / 特判遗漏').isVisible(), false)
  await page.getByRole('button', { name:'核对归档信息' }).click()
  await page.getByLabel('做题结果（自报）').selectOption('not_passed')
  await page.getByLabel('外部帮助情况').selectOption('none')
  await page.getByLabel('实际练习用时（分钟）').fill('26')
  const original = '等于预算的那一件没算进去'
  const check = '价格 [2,3,3,5]，预算 3，应该能买 3 家。'
  await page.getByText('补充复盘（选填）').click()
  await page.getByLabel('已确认错因（选填）').fill(original)
  await page.getByLabel('下次检查清单（选填）').fill(check)
  await button('保存复盘并结束本次陪练').click()
  await button('查看实战复盘 ↗').click()
  await selected.getByText(original, { exact: true }).waitFor()
  await selected.getByText(check, { exact: true }).waitFor()
  assert.match(await selected.innerText(), /26 分钟/)
  assert.equal(await board.locator('.case-item').count(), 1)
  await button('记下卡点').click()
  await page.getByLabel('这次实际卡在哪里').fill('顺序弄混了，修复时先保留询问编号')
  await button('保存卡点').click()
  await selected.getByText('已保存到本题').waitFor()
  await page.reload()
  await selected.getByText('顺序弄混了，修复时先保留询问编号').waitFor()
  const snapshot = await api('/state')
  assert.equal(snapshot.workspace.feedback.length, 1)
  assert.equal(snapshot.workspace.feedback[0].confirmedCause, original)
  assert.equal((await api('/profile/model')).samples, 1)
  assert.ok((await api('/memory')).observations.some(o => o.cause === '边界' && o.problemCount === 1))
  await button('编辑卡点').click()
  await page.getByLabel('这次实际卡在哪里').fill('lower_bound 和 upper_bound 用反了')
  await button('保存卡点').click()
  await selected.getByText('已保存到本题').waitFor()
  await button('问教练').click()
  const compose = page.getByRole('textbox', { name: '回复教练' })
  await compose.waitFor()
  assert.match(await compose.inputValue(), /706B.*upper_bound 用反了/)
  assert.equal(sent, 0, '预填问题不自动请求模型')
  await button('返回原草稿').click()
  assert.equal(await compose.inputValue(), '')
  await button('画像').click()
  await button('去调试').click()
  await button('返回能力画像').waitFor()
  assert.notEqual(page.url(), practiceURL)
  const fresh = page.url()
  await button('返回能力画像').click()
  await button('继续练习').click()
  await button('返回能力画像').waitFor()
  assert.equal(page.url(), fresh)
  await button('返回能力画像').click()
  await button('同专题练习').click()
  await page.getByLabel('筛选专题').waitFor()
  assert.equal(await page.getByLabel('筛选专题').inputValue(), '二分')
  assert.equal(await page.getByLabel('筛选完成状态').inputValue(), 'unsolved')
  await button('画像').click()
  await button('问教练').click()
  await button('发送').click()
  await page.locator('.workspace-messages').getByText(/在 \[2, 3, 3, 5\] 中查 3/).waitFor()
  assert.equal(sent, 1, '用户点发送后才会提问')
})

test('实战记录按题去重，判题轨迹、主题、图表和窄屏布局可直接使用', async (t) => {
  const { page, api, tab, board, selected, button } = await profileFixture(t, true)
  await page.goto('/#ability')
  await board.waitFor()
  const data = await api('/profile/practice')
  const run = data.attempts.find(x => x.errors && x.accepted && x.problem)
  assert.ok(run)
  const search = page.getByRole('searchbox', { name: '搜索实战记录' })
  await search.fill(run.problem.code)
  await selected.getByText(run.problem.title, { exact: true }).waitFor()
  const trail = selected.locator('.trail b')
  assert.equal(await trail.count(), run.trail.length)
  assert.equal(await trail.last().innerText(), 'AC')
  await search.fill('___nothing___')
  await button('在全部记录中查找').click()
  assert.equal(await search.inputValue(), '___nothing___')
  await button('查看全部记录').click()
  await selected.waitFor()
  const rows = await board.locator('.case-item b').allTextContents()
  assert.equal(rows.length, new Set(rows).size)
  for (const width of [360, 390, 768, 1024, 1180, 1440]) {
    await page.setViewportSize({ width, height: 880 })
    const check = await page.locator('.practice-profile').evaluate(el => ({
      width: el.clientWidth, scroll: el.scrollWidth, right: el.getBoundingClientRect().right,
      body: document.documentElement.scrollWidth,
    }))
    assert.ok(check.right <= width + 1 && check.width + 1 >= check.scroll && check.body <= width + 1,
      '实战画像不应横向溢出 ' + width + ' ' + JSON.stringify(check))
  }
  await page.setViewportSize({ width: 390, height: 844 })
  const change = board.getByRole('button', { name: /切换题目/ })
  assert.equal(await change.getAttribute('aria-expanded'), 'false')
  assert.equal(await search.isVisible(), false)
  await change.click()
  await search.fill(run.problem.code)
  await board.locator('.case-item').filter({ hasText: run.problem.title }).first().click()
  await selected.getByText(run.problem.title, { exact: true }).waitFor()
  assert.equal(await change.getAttribute('aria-expanded'), 'false')
  await button('返回题目列表').click()
  assert.equal(await search.inputValue(), run.problem.code)
  await button('收起列表').click()
  await page.setViewportSize({ width: 1180, height: 870 })
  await tab('实战复盘').focus()
  await page.keyboard.press('ArrowRight')
  await page.getByRole('heading', { name: '八大算法领域定级' }).waitFor()
  assert.equal(await tab('专题能力').getAttribute('aria-selected'), 'true')
  await tab('限时实战').click()
  assert.equal(await tab('限时实战').getAttribute('aria-selected'), 'true')
  await tab('实战复盘').click()
  await board.waitFor()
  assert.equal(await page.getByRole('radio').count(), 0)
})

test('实战画像保留失败样例，重开后只将输入和预期交给本地对拍台', async (t) => {
  const { page, api, button, selected } = await profileFixture(t)
  await api('/practice/revisit', { problemId: 'CF-706-B' })
  await page.goto('/#ability')
  await button('记下卡点').click()
  await selected.getByText('保留一组出错样例（选填）').click()
  const input = '4\n2  3 3 5\n1\n3\n'
  await selected.getByLabel('出错输入').fill(input)
  await button('保存卡点').click()
  await selected.getByText(/请填写出错输入/).waitFor()
  await selected.getByLabel('预期输出').fill('3\n')
  await selected.getByLabel('当时的输出').fill('1\n')
  await button('保存卡点').click()
  await selected.getByText('已保存到本题').waitFor()
  await page.reload()
  await selected.getByText('我的出错样例').waitFor()
  assert.equal((await api('/profile/model')).samples, 0)
  assert.equal((await api('/memory')).recall.tracks.length, 0)
  assert.equal(await selected.locator('.sample-io pre').first().textContent(), input)
  await page.setViewportSize({ width: 360, height: 844 })
  assert.ok(await selected.evaluate(el => el.scrollWidth <= el.clientWidth + 1))
  await page.setViewportSize({ width: 1180, height: 890 })
  await button('带样例去对拍').click()
  const runner = page.locator('.runner-root')
  await runner.getByText(/706B · Interesting drink/).waitFor()
  assert.equal(await runner.getByLabel('输入 (stdin)').inputValue(), input)
  assert.equal(await runner.getByLabel('预期输出 (expected)').inputValue(), '3\n')
  assert.equal(await runner.locator('textarea.code-area').inputValue(), '', '不要载入预设题解')
  assert.equal(await runner.locator('.verdict-card').count(), 0)
  await page.reload()
  await button('问教练').click()
  const draft = await page.getByRole('textbox', { name: '回复教练' }).inputValue()
  assert.ok(draft.includes('706B') && !draft.includes('2  3 3 5'))
  await button('返回原草稿').click()
  await button('画像').click()
  await button('编辑卡点').click()
  await selected.getByLabel('这次实际卡在哪里').fill('把 upper_bound 写成了 lower_bound，漏算了两家价格等于预算的商店')
  await button('清空样例').click()
  await button('保存卡点').click()
  await selected.getByText('已保存到本题').waitFor()
  assert.equal(await button('带样例去对拍').count(), 0)
  assert.equal((await api('/state')).workspace.problemNotes['CF-706-B'].sample ?? null, null)
})

test('本地代码报告定位到行，加入画像时不虚增做题数，切换到对拍不会自动运行', async (t) => {
  const { page, api, button, selected } = await profileFixture(t)
  const report = await api('/code/workspace', {
    folder: 'sample-solutions', useModel: false,
    files: [{ name: 'binary/check.cpp', content: 'int main() {\n  int l=0,r=4;\n  int mid = (l+r)/2;\n}\n' }],
  })
  assert.equal(report.engine, 'rules')
  const snapshot = await api('/profile/practice')
  assert.ok(snapshot.code.clues.some(e => e.file === 'binary/check.cpp' && e.line === 3))
  assert.doesNotMatch(JSON.stringify(snapshot), /int main|int mid/)
  const opened = await api('/practice/revisit', { problemId: 'CF-1251-F' })
  await page.goto('/#ability')
  const local = page.getByRole('region', { name: '本地代码线索' })
  await local.getByText('binary/check.cpp:3').waitFor()
  assert.equal((await api('/profile/model')).samples, 0)
  assert.equal((await api('/memory')).recall.tracks.length, 0)
  await button('查看报告').click()
  await page.getByText('sample-solutions · 分析报告', { exact: true }).waitFor()
  await button('画像').click()
  await selected.waitFor()
  let launches = 0
  page.on('request', req => { if (req.method() === 'POST' && req.url().includes('/stress')) launches++ })
  await button('对拍排查').click()
  const lane = page.getByRole('tab', { name: /对拍与压测/ })
  await lane.waitFor()
  assert.equal(await lane.getAttribute('aria-selected'), 'true')
  assert.ok(page.url().endsWith('#practice/' + opened.practice.taskId))
  assert.equal(launches, 0)
  await button('返回能力画像').click()
  await selected.getByRole('heading', { name: 'Red-White Fence' }).waitFor()
})

test('实战画像断开判题接口仍保留复盘，恢复后可翻页并检查演示报告', async (t) => {
  const { page, api, board, button, selected } = await profileFixture(t, true)
  let fail = true
  await page.route('**/api/profile/practice', route => fail
    ? route.fulfill({ status: 503, contentType: 'application/json', body: '{}' })
    : route.continue())
  await page.goto('/#ability')
  await page.getByText(/暂时读不到 CF 判题/).waitFor()
  await board.waitFor()
  assert.ok(await board.locator('.case-item').count() > 0)
  fail = false
  await button('重试').click()
  await button('更早的 CF 记录').waitFor()
  const backPage = await api('/profile/practice?offset=30')
  const old = backPage.attempts.find(r => /^CF-\d+-[A-Z]\d?$/.test(r.problemId))
  assert.ok(old)
  const search = page.getByRole('searchbox', { name: '搜索实战记录' })
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/profile/practice?problemId=' + old.problemId) && r.status() === 200),
    search.fill(old.problemId.toLowerCase().replace('cf-', 'CF ').replace('-', '')),
  ])
  await selected.locator('.trail b').first().waitFor()
  assert.equal(await selected.locator('.trail b').count(), old.trail.length)
  assert.equal(await board.locator('.case-item').count(), 1)
  await button('清除搜索').click()
  const before = await board.locator('.case-item').count()
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/profile/practice?offset=30') && r.status() === 200),
    button('更早的 CF 记录').click(),
  ])
  await page.getByText(/CF (?:[4-9]\d) 题 \+ 站内练习/).waitFor()
  assert.ok(await board.locator('.case-item').count() >= before)
  await search.fill(old.problemId)
  assert.equal(await board.locator('.case-item').count(), 1, '直接查题与继续翻页的结果合并')
  await button('清除搜索').click()
  await button('深色').click()
  await button('浅色').waitFor()
  const contrast = await board.evaluate(el => getComputedStyle(el).getPropertyValue('--pp-ink'))
  assert.equal(contrast.trim().toLowerCase(), '#7ddaca')
  await button('查看报告').click()
  await page.getByText('demo-solutions · 分析报告', { exact: true }).waitFor()
  assert.equal(await page.getByText('登录个人训练空间').count(), 0)
})


test('自动错因 · 只改代码即可确认，忽略、刷新、撤销均不影响成绩', async (t) => {
  const { page, api, button, selected } = await profileFixture(t)
  const { practice } = await api('/practice/revisit', {problemId:'CF-706-B'})
  const path = '/diagnosis/CF-706-B?task=' + practice.taskId
  const changes = []
  page.on('request', request => {
    if (request.url().includes('/events?task=')) changes.push(request.postDataJSON())
  })
  await page.goto('/#practice/' + practice.taskId)
  const box = page.locator('.code-textarea')
  await box.fill('int x = 0; // secret-123\nint n = lower_bound(a, a+k, x) - a;')
  await box.fill('int x = 0; // secret-123\nint n = upper_bound(a, a+k, x) - a;')
  await page.getByRole('tab',{name:/复盘结束/}).click()
  const card = page.getByRole('region',{name:'教练自动分析'})
  await card.getByText('教练推测 · 待确认').waitFor()
  assert.equal(await page.getByLabel('已确认错因（选填）').isVisible(), false)
  assert.equal(await page.getByRole('combobox').count(),0)
  assert.equal(await page.getByRole('radio').count(), 0)
  assert.match(await card.innerText(), /第 2 行/)
  assert.equal(changes.length,1)
  assert.doesNotMatch(JSON.stringify(changes), /secret-123|lower_bound|upper_bound|a\+k/)
  assert.equal((await api(path)).status,'pending')
  const active = async () => (await api('/memory')).observations.filter(o => o.kind === 'error_pattern')
  assert.equal((await active()).length, 0)
  await button('忽略').click()
  await button('重新查看').waitFor()
  await page.reload()
  await button('重新查看').click()
  await button('确认并记住').click()
  await card.getByText('已加入长期记忆').waitFor()
  assert.equal((await active()).length,1)
  assert.equal((await api('/profile/model')).samples,0)
  assert.equal((await api('/state')).workspace.feedback.length,0)
  await page.goto('/?from=diagnosis#ability')
  await selected.getByText('已加入长期记忆').waitFor()
  await page.setViewportSize({ width: 360, height: 810 })
  assert.ok(await selected.evaluate(el => el.scrollWidth <= el.clientWidth+1))
  await selected.getByRole('button', {name:'撤销本次记忆'}).click()
  await selected.getByRole('button', {name:'重新查看'}).waitFor()
  assert.equal((await active()).length,0)
  assert.equal((await api(path)).status,'dismissed')
  assert.equal((await api('/profile/model')).samples,0)
})

test('自动错因 · 桌面样例 WA 后修改同一行并重跑，证据从对拍台同步到画像', async (t) => {
  const {page, api, selected} = await profileFixture(t)
  const {practice} = await api('/practice/revisit', {problemId:'CF-706-B'})
  const source = [
    '#include <iostream>', '#include <algorithm>', 'using namespace std;', 'int main(){',
    '  int n, q, x, a[100]; cin >> n;',
    '  for(int i=0;i<n;i++) cin >> a[i];',
    '  sort(a, a+n); cin >> q;',
    '  while(q--){ cin >> x;',
    '    cout << lower_bound(a,a+n,x)-a << endl;',
    '  }', '}',
  ].join('\n')
  const fixed = source.replace('lower_bound','upper_bound')
  const input = '4\n2 3 3 5\n1\n3\n'
  const suite = [{ input, expected:'3' }]
  const results = []
  // Only fixed fixtures from this file are executable. The browser gets static replies via a
  // simulated IPC bridge and can never specify code for a command running on the host.
  if (process.env.XUNLIAN_TEST_LOCAL_CPP === '1') {
    const { runSamples } = await import('../../desktop/local-runner.js')
    for (const code of [source,fixed]) results.push(await runSamples({ language:'cpp', code, tests:suite }))
    assert.deepEqual(results.map(r => r.results[0]?.verdict), ['WA','AC'])
  } else for (const pass of [false,true]) {
    results.push({ok:true,stage:'done',totalCount:1,passedCount:Number(pass),allPassed:pass,
      results:[{index:1,verdict:pass?'AC':'WA',actual:pass?'3':'1',expected:'3',stderr:'',elapsedMs:1}]})
  }
  await page.addInitScript(({source,fixed,results,input}) => {
    window.xunlianDesktop = {
      isDesktop:true,
      runSamples: async ({ code, tests }) => {
        if (tests[0].input !== input || tests[0].expected !== '3' || ![source,fixed].includes(code)) throw Error('unexpected fixture')
        return results[code === fixed ? 1 : 0]
      },
    }
  }, {source,fixed,results,input})
  await page.goto('/#practice/' + practice.taskId)
  await page.locator('.code-textarea').fill(source)
  await page.getByRole('button',{name:/带这段代码去本地对拍/}).click()
  const runner = page.locator('.runner-root')
  await runner.getByText(/706B · 已关联陪练/).waitFor()
  await runner.getByLabel('输入 (stdin)').first().fill(input)
  await runner.getByLabel('预期输出 (expected)').first().fill('3')
  const run = async () => {
    const received = page.waitForResponse(r => r.url().includes('/events?task=') && r.request().method() === 'POST')
    await runner.getByRole('button',{name:'本地编译并跑样例'}).click()
    const response = await received
    assert.equal(response.status(),200)
    const payload = response.request().postDataJSON()
    assert.doesNotMatch(JSON.stringify(payload), /include|lower_bound|upper_bound|2 3 3 5/)
    return payload
  }
  const fail = await run()
  assert.equal(fail.result,'wa')
  assert.equal(fail.difference,'less')
  await runner.locator('textarea.code-area').fill(fixed)
  const pass = await run()
  assert.equal(pass.result,'pass')
  assert.equal(pass.suite, fail.suite)
  assert.equal(pass.patches[0].kind, 'BOUND_UP')
  await runner.getByText('同组重跑',{exact:true}).waitFor()
  await page.goto('/?from=desktop#ability')
  await selected.getByText('同组重跑',{exact:true}).waitFor()
  assert.match(await selected.innerText(),/第 9 行/)
  assert.match(await selected.innerText(),/小于预期/)
  await selected.getByRole('button',{name:'确认并记住'}).click()
  await selected.getByText('已加入长期记忆').waitFor()
  await page.reload()
  await selected.getByText('已加入长期记忆').waitFor()
  assert.equal((await api('/profile/model')).samples,0)
  await selected.getByRole('button',{name:'问教练',exact:true}).click()
  const question = await page.getByRole('textbox',{name:'回复教练'}).inputValue()
  assert.match(question,/lower_bound/)
  assert.doesNotMatch(question,/2 3 3 5|a\+n/)
})

test('自动错因 · DeepSeek 直接分析改动，不需复核，确认前没有长期记忆', async (t) => {
  const contexts=[]
  const provider=createServer(async (req,res) => {
    req.setEncoding('utf8')
    let body=''
    for await (const chunk of req) body+=chunk
    const request=JSON.parse(body)
    const context=JSON.parse(request.messages.at(-1).content)
    contexts.push({context,model:request.model})
    const answer={status:'ok',category:'边界',topic:context.topics[0],basis:[1],
      summary:'可能漏掉了恰好等于目标的重复元素。',reason:'查找位置从第一个相等的元素改为第一个更大的元素，仍需验证。',
      check:'下次先手算目标值连续出现两次时应统计几个。'}
    res.end(JSON.stringify({choices:[{message:{content:JSON.stringify(answer)}}]}))
  }).listen(0,'127.0.0.1')
  t.after(() => provider.close())
  await once(provider,'listening')
  const {page,api,button,selected} = await profileFixture(t)
  await api('/settings/ai', {
    baseUrl:'http://127.0.0.1:'+provider.address().port+'/v1', model:'deepseek-chat',apiKey:'local-test-only',
  },'PUT')
  const {practice}=await api('/practice/revisit',{problemId:'CF-706-B'})
  await page.goto('/#practice/'+practice.taskId)
  const box=page.locator('.code-textarea')
  await box.fill('return lower_bound(secret_table, secret_table + n, x);')
  await box.fill('return upper_bound(secret_table, secret_table + n, x);')
  const card=page.getByRole('region',{name:'教练自动分析'})
  await card.getByText(/DeepSeek 正在分析/).waitFor()
  assert.equal(await button('确认并记住').count(),0)
  assert.equal(await button('AI 复核').count(),0)
  await card.getByText('DeepSeek 自动分析 · 待确认').waitFor()
  assert.match(await card.innerText(),/可能漏掉了恰好等于目标的重复元素/)
  assert.match(await card.innerText(),/查找位置/)
  assert.equal(contexts.length,1)
  assert.equal(contexts[0].model,'deepseek-chat')
  assert.match(JSON.stringify(contexts),/lower_bound → upper_bound/)
  assert.doesNotMatch(JSON.stringify(contexts),/secret_table|local-test-only|username|suite|path|profile_|options|hypothesis/)
  assert.ok(!(await api('/memory')).observations.some(o => o.kind==='error_pattern'))
  await page.goto('/?from=practice#ability')
  await selected.getByText('DeepSeek 自动分析 · 待确认').waitFor()
  await selected.getByRole('button',{name:'忽略'}).click()
  await selected.getByRole('button',{name:'重新查看'}).waitFor()
  await page.reload()
  await selected.getByRole('button',{name:'重新查看'}).click()
  await selected.getByText('DeepSeek 自动分析 · 待确认').waitFor()
  assert.equal(contexts.length,1)
  assert.equal((await api('/memory')).observations.filter(o => o.kind==='error_pattern').length,0)
  await selected.getByRole('button',{name:'确认并记住'}).click()
  await selected.getByText('已加入长期记忆').waitFor()
  const item=(await api('/memory')).observations.find(o => o.kind==='error_pattern')
  assert.match(item.detail,/恰好等于目标/)
  assert.doesNotMatch(JSON.stringify(item),/secret_table|local-test-only|查找位置/)
  await page.goto('/?from=memory#practice/'+practice.taskId)
  await page.getByRole('tab',{name:/复盘结束/}).click()
  await page.getByRole('button',{name:'核对归档信息'}).click()
  await page.getByLabel('做题结果（自报）').selectOption('accepted')
  await page.getByLabel('外部帮助情况').selectOption('none')
  await button('保存复盘并结束本次陪练').click()
  await page.getByText('复盘已归档',{exact:true}).waitFor()
  assert.equal((await api('/state')).workspace.feedback[0].outcome,'independent')
  const after = (await api('/memory')).observations.filter(o => o.kind === 'error_pattern')
  assert.deepEqual(after.map(o => o.id), [item.id], '归档保留已确认的分析，不重复生成错因')
  assert.equal(after[0].problemCount, 1)
  await page.goto('/#memory')
  await page.getByRole('region', {name:'近 30 天易错点变化'}).getByRole('button', {name:/边界.*1 题/}).waitFor()
})

test('自动错因 · 顶部保存模型后立即生效，伪造引用明确回退，更新配置后自动恢复', async (t) => {
  const calls=[]
  const provider=createServer(async (req,res)=>{
    let body=''
    for await (const piece of req) body+=piece
    const input=JSON.parse(JSON.parse(body).messages.at(-1).content)
    calls.push(input)
    const answer={status:'ok',category:'实现',topic:input.topics[0],basis:[calls.length===1 ? 9876 : 1],
      summary:calls.length===1?'伪造的分析不能出现。':'中间值可能在累加时超出了范围。',
      reason:'声明的整数宽度发生了变化，需要核对最大值。',check:'先估算所有输入的最大总和。'}
    res.end(JSON.stringify({choices:[{message:{content:JSON.stringify(answer)}}]}))
  }).listen(0,'127.0.0.1')
  t.after(()=>provider.close())
  await once(provider,'listening')
  const {page,api,button,selected}=await profileFixture(t)
  const {practice}=await api('/practice/revisit',{problemId:'CF-706-B'})
  await api('/diagnosis/CF-706-B/events?task='+practice.taskId,{id:crypto.randomUUID(),source:'editor',result:'edit',
    patches:[{kind:'WIDEN',before:6,after:6}],total:0,first:0,difference:'',suite:''})
  await page.goto('/#ability')
  await selected.getByText('本机分析',{exact:true}).waitFor()
  await page.locator('button[title="个人与模型设置"]').click()
  await button('填入 DeepSeek 官方地址和模型').click()
  assert.equal(await page.getByLabel('Base URL').inputValue(),'https://api.deepseek.com')
  assert.equal(await page.getByLabel('Model ID').inputValue(),'deepseek-flash')
  await page.getByLabel('Base URL').fill('http://127.0.0.1:'+provider.address().port+'/v1')
  await page.getByLabel('Model ID').fill('deepseek-chat')
  await page.getByLabel('API Key',{exact:true}).fill('loopback-secret-1')
  await button('保存设置').click()
  await page.getByText('已启用 AI 自动错因分析',{exact:true}).waitFor()
  assert.equal(await page.getByLabel('API Key',{exact:true}).inputValue(),'')
  await selected.getByText(/编号未通过校验/).waitFor()
  assert.doesNotMatch(await selected.innerText(),/伪造的分析|DeepSeek 自动分析/)
  assert.equal(calls.length,1)
  await page.getByLabel('API Key',{exact:true}).fill('loopback-secret-2')
  await button('保存配置').click()
  await selected.getByText('DeepSeek 自动分析 · 待确认').waitFor()
  assert.equal(calls.length,2)
  assert.match(await selected.innerText(),/中间值可能/)
  assert.doesNotMatch(JSON.stringify(await api('/state')),/loopback-secret/)
  await page.reload()
  await selected.getByText('DeepSeek 自动分析 · 待确认').waitFor()
  assert.equal(calls.length,2)
})

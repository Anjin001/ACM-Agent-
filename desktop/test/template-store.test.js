const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const { createTemplateStore } = require('../template-store')

function fixture(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'xunlian-templates-'))
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }))
  const filePath = path.join(dir, 'templates.json')
  return { filePath, store: createTemplateStore({ filePath }) }
}

const problem = { id: 'CF-706-B', code: '706B', platform: 'CF', title: 'Example $& / {{URL}}' }
const starter = { name: 'My starter', kind: 'starter', code: 'int main(){}', category: 'Study',
  description: 'Do not replace', setAsDefaultStarter: true }

test('rendering a new draft or changing an existing template for one exercise never saves the draft', t => {
  const { filePath, store } = fixture(t)
  const { id } = store.saveTemplate(starter)
  const before = fs.readFileSync(filePath, 'utf8')
  for (const templateId of ['',id,'official-starter-clean']) {
    const result = store.renderStarterCode({ problem, taskId:'today', templateId, draftCode:'// {{TITLE}}\nint x = 42;' })
    assert.equal(result.draftApplied,true)
    assert.ok(result.code.startsWith('// @xunlian problemId:CF-706-B platform:CF code:706B taskId:today\n'))
    assert.ok(result.code.includes(problem.title))
    assert.ok(result.code.includes('int x = 42;'))
  }
  assert.equal(fs.readFileSync(filePath, 'utf8'),before)
  assert.equal(store.list().activeStarter.code,starter.code)
  assert.throws(() => store.renderStarterCode({ problem, draftCode:'  ' }), /不能为空/)
  assert.throws(() => store.renderStarterCode({ problem, templateId:'removed' }), /不存在/)
})

test('code-only updates preserve the custom starter name, kind, category and default after restart', t => {
  const { filePath, store } = fixture(t)
  const { id } = store.saveTemplate(starter)
  store.saveTemplate({ id, code:'int answer = 42;' })
  const active = createTemplateStore({ filePath }).list().activeStarter
  assert.equal(active.id, id)
  for (const key of ['name','kind','description','category']) assert.equal(active[key],starter[key])
  assert.equal(active.code,'int answer = 42;')
  assert.deepEqual(fs.readdirSync(path.dirname(filePath)),['templates.json'])
})

test('a damaged store remains recoverable after failed changes', t => {
  const { filePath, store } = fixture(t)
  for (const content of ['{"customTemplates":[', '{"customTemplates": "unreadable"}', 'null']) {
    fs.writeFileSync(filePath,content)
    assert.ok(store.list().templates.length)
    assert.throws(() => store.saveTemplate(starter), /保留原文件/)
    assert.throws(() => store.setDefaultStarter({ id:'official-starter-clean' }), /保留原文件/)
    assert.throws(() => store.resetOfficialTemplate(), /保留原文件/)
    assert.throws(() => store.deleteTemplate('official-starter-clean'), /保留原文件/)
    assert.equal(fs.readFileSync(filePath, 'utf8'), content)
  }
})

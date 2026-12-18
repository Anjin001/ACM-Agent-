const { test } = require('node:test')
const assert = require('node:assert/strict')
const { resetStarter, selectCppEditor } = require('../starter-editor')

function editing() {
  const calls = []
  let text = 'unsaved solution'
  const doc = {
    uri: { scheme: 'file', fsPath: '/practice/main.cpp' }, version: 3, isDirty: true,
    getText: () => text, positionAt: n => n, save: async () => { calls.push('save'); return true },
  }
  const editor = {
    document: doc,
    edit: async run => {
      calls.push('edit')
      run({ replace: (_, value) => { text = value; doc.version++ } })
      return true
    },
  }
  const window = {
    activeTextEditor: editor, visibleTextEditors: [editor],
    showWarningMessage: async (message, options, choice) => {
      if (options?.modal) {
        calls.push('confirm')
        assert.match(message, /706B/)
        assert.ok(options.detail.includes(doc.uri.fsPath))
        return choice
      }
    },
    showInformationMessage: () => calls.push('success'),
  }
  const ctx = { problemId: 'CF-706-B', code: '706B', taskId: 'test-task', platform: 'CF' }
  const args = {
    vscode: { window, Range: class {} },
    readContext: () => ({ ...ctx }),
    render: async () => ({ templateName: 'demo', code: 'template\n' }),
    sync: async target => { assert.equal(target, editor); calls.push('sync') },
  }
  return { window, editor, doc, ctx, calls, args }
}

test('only a visible unambiguous C++ editor may be targeted', () => {
  const { window, editor, args } = editing()
  window.activeTextEditor = { document: { uri: { scheme:'file', fsPath: 'notes.md' } } }
  assert.equal(selectCppEditor(window), null)
  window.activeTextEditor = undefined
  assert.equal(selectCppEditor(window), editor)
  window.visibleTextEditors.push(editing().editor)
  assert.equal(selectCppEditor(window), null)
  return resetStarter(args).then(ok => assert.equal(ok,false))
})

test('no binding or cancelled prompt leaves an unsaved solution intact', async () => {
  const { window, args, calls, doc } = editing()
  assert.equal(await resetStarter({ ...args, readContext: () => null }), false)
  window.showWarningMessage = async () => undefined
  assert.equal(await resetStarter(args), false)
  assert.deepEqual(calls, [])
  assert.equal(doc.getText(), 'unsaved solution')
})

test('changing file, version or task while waiting cancels the reset', async () => {
  for (const change of ['editor', 'version', 'task']) {
    const { window, doc, ctx, args, calls } = editing()
    window.showWarningMessage = async (_, opts, yes) => {
      if (!opts?.modal) return
      if (change === 'editor') window.activeTextEditor = editing().editor
      if (change === 'version') doc.version++
      if (change === 'task') ctx.taskId = 'other'
      return yes
    }
    assert.equal(await resetStarter(args), false, change)
    assert.deepEqual(calls, [], change)
  }
})

test('only confirmed replacement is saved, synchronized and acknowledged', async () => {
  const { args, calls, doc } = editing()
  assert.equal(await resetStarter(args), true)
  assert.deepEqual(calls, ['confirm', 'edit', 'save', 'sync', 'success'])
  assert.equal(doc.getText(), 'template\n')
})

test('no success on older desktop, rejected edit, or failed save', async () => {
  const { args, calls, doc, editor } = editing()
  await assert.rejects(resetStarter({ ...args, draftCode:'int main(){}' }), /更新/)
  assert.deepEqual(calls, [])
  doc.save = async () => false
  await assert.rejects(resetStarter(args), /尚未保存/)
  editor.edit = async () => false
  await assert.rejects(resetStarter(args), /拒绝修改/)
  assert.deepEqual(calls, ['confirm', 'edit', 'confirm'])
})

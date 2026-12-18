// A webview may have focus. Only an unambiguous, visible file can be the edit target.
function selectCppEditor(window) {
  const eligible = editor => editor && !editor.document.isClosed &&
    editor.document.uri.scheme === 'file' && /\.(cpp|cc|cxx|c)$/i.test(editor.document.uri.fsPath)
  if (window.activeTextEditor) return eligible(window.activeTextEditor) ? window.activeTextEditor : null
  const visible = window.visibleTextEditors.filter(eligible)
  return visible.length === 1 ? visible[0] : null
}

async function resetStarter({ vscode, readContext, render, sync, templateId, draftCode }) {
  const { window, Range } = vscode
  const editor = selectCppEditor(window)
  const doc = editor?.document
  const ctx = doc && readContext(doc)
  if (!ctx?.problemId && !ctx?.code) {
    window.showWarningMessage('请先选中已绑定题目的 C++ 文件。普通草稿不会被重置。')
    return false
  }

  const version = doc.version
  const unchanged = () => {
    if (doc.isClosed || doc.version !== version || selectCppEditor(window)?.document !== doc) return false
    const current = readContext(doc)
    return current && ['problemId', 'taskId', 'platform', 'code'].every(key => current[key] === ctx[key])
  }
  const changed = () => {
    window.showWarningMessage('文件、内容或题目绑定已变化，已取消重置。请核对后重试。')
    return false
  }

  const hasDraft = typeof draftCode === 'string'
  if (hasDraft && !draftCode.trim()) throw new Error('模板代码不能为空')
  const rendered = await render({
    templateId,
    draftCode: hasDraft ? draftCode : undefined,
    problem: { id: ctx.problemId, platform: ctx.platform, code: ctx.code, title: ctx.title, url: ctx.url },
    taskId: ctx.taskId || '',
  })
  if (!unchanged()) return changed()
  if (!rendered?.code?.trim()) throw new Error('桌面端未返回有效模板，已取消重置')
  if (hasDraft && !rendered.draftApplied) throw new Error('请先更新并重启循练桌面端，再应用模板草稿')

  if (doc.isDirty || doc.getText().length) {
    const confirm = '替换并保存'
    const action = await window.showWarningMessage(
      '用「' + rendered.templateName + '」重置 ' + (ctx.code || ctx.problemId) + ' 的代码？',
      {
        modal: true,
        detail: doc.uri.fsPath + '\n将覆盖整个文件' + (doc.isDirty ? '，包括尚未保存的修改' : '') + '。可取消并先备份。',
      }, confirm)
    if (action !== confirm) return false
    if (!unchanged()) return changed()
  }

  const range = new Range(doc.positionAt(0), doc.positionAt(doc.getText().length))
  const edited = await editor.edit(builder => builder.replace(range, rendered.code))
  if (!edited) throw new Error('编辑器拒绝修改，文件未重置')
  if (doc.isClosed || doc.getText().replace(/\r\n/g, '\n') !== rendered.code.replace(/\r\n/g, '\n')) {
    throw new Error('编辑过程中内容发生变化，已停止自动保存，请检查当前文件')
  }
  if (!await doc.save()) throw new Error('新模板尚未保存，请检查文件权限或撤销编辑')
  if (selectCppEditor(window)?.document === doc) await sync(editor)
  window.showInformationMessage('已应用「' + rendered.templateName + '」到 ' + (ctx.code || ctx.problemId))
  return true
}

module.exports = { selectCppEditor, resetStarter }

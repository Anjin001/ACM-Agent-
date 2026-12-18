// Loaded inside an isolated VS Code Extension Host by --extensionTestsPath.
const vscode = require('vscode')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')

exports.run = async function () {
  const root = process.env.XUNLIAN_E2E_DIR
  const workspace = vscode.workspace.workspaceFolders[0].uri.fsPath
  const log = msg => fs.appendFileSync(path.join(root,'vscode.log'), msg + '\n')
  const flag = name => fs.writeFileSync(path.join(root,name),'ok')
  const wait = async name => {
    const end = Date.now() + 65000
    while (Date.now() < end) {
      if (fs.existsSync(path.join(root,name))) return
      if (fs.existsSync(path.join(root,'failed'))) throw Error('Desktop check failed')
      await new Promise(resolve => setTimeout(resolve,150))
    }
    throw Error('Timed out waiting for ' + name)
  }
  try {
    assert.equal(path.resolve(workspace).toLowerCase(),path.join(root,'workspace').toLowerCase())
    assert.equal(vscode.workspace.getConfiguration('xunlian').get('bridgeUrl'),
      'http://127.0.0.1:' + process.env.XUNLIAN_COMPANION_PORT)
    const extension = vscode.extensions.getExtension('xunlian.xunlian-acm-ide')
    assert.ok(extension, 'Extension not loaded')
    await extension.activate()
    log('VS Code ' + vscode.version + ' | ' + extension.id + ' ' + extension.packageJSON.version)
    const task = JSON.parse(fs.readFileSync(path.join(root,'task.json'),'utf8'))
    await vscode.commands.executeCommand('xunlian.openProblem',task)
    const editor = vscode.window.activeTextEditor
    assert.ok(editor,'The plugin did not open the exercise in the editor')
    const doc = editor.document
    const dir = path.dirname(doc.uri.fsPath)
    assert.equal(path.dirname(dir).toLowerCase(),workspace.toLowerCase())
    assert.equal(path.basename(doc.uri.fsPath),'main.cpp')
    assert.ok(doc.getText().includes('@xunlian problemId:CF-706-B'))
    const meta=JSON.parse(fs.readFileSync(path.join(dir,'.xunlian-problem.json'),'utf8'))
    assert.equal(meta.taskId,task.taskId)
    assert.equal(meta.problemId,task.problemId)
    assert.ok(meta.samples.length>0)
    assert.ok(fs.existsSync(path.join(dir,'README.md')))
    log('Opened a real plan task via xunlian.openProblem. Starter, README, binding and '+meta.samples.length+' sample(s) from '+meta.statementSource)
    const fixture=fs.readFileSync(path.join(root,'solution.cpp'),'utf8')
    const all=new vscode.Range(doc.positionAt(0),doc.positionAt(doc.getText().length))
    assert.ok(await editor.edit(builder=>builder.replace(all,fixture)))
    assert.ok(await doc.save())
    flag('initial-saved')
    log('Saved the initial C++ solution in the generated workspace')
    await wait('checked-wa')
    const at = doc.getText().indexOf('lower_bound')
    const range = new vscode.Range(doc.positionAt(at),doc.positionAt(at+'lower_bound'.length))
    assert.ok(await editor.edit(builder => builder.replace(range,'upper_bound')))
    assert.equal(doc.isDirty,true)
    flag('buffer-dirty')
    await wait('dirty-observed')
    assert.ok(await doc.save())
    assert.equal(doc.isDirty,false)
    log('Saved lower_bound -> upper_bound via the VS Code editor')
    flag('saved')
    await wait('auto-save-test')
    const note='// bound file save test'
    assert.ok(await editor.edit(b=>b.insert(new vscode.Position(0,0),note+'\n')))
    assert.ok(doc.isDirty)
    flag('needs-save')
    // Another VS Code window can have an unrelated, modified editor in front.
    await wait('switch-test')
    assert.equal(doc.isDirty,false)
    assert.ok(fs.readFileSync(doc.uri.fsPath,'utf8').includes(note))
    log('Matching unsaved solution was saved and passed the real sample')
    const scratch = path.join(root,'unrelated.cpp')
    const initial = 'int main() {return 0;}\n'
    fs.writeFileSync(scratch,initial)
    const other = await vscode.workspace.openTextDocument(scratch)
    const shown = await vscode.window.showTextDocument(other,{viewColumn:vscode.ViewColumn.One,preview:false})
    assert.ok(await shown.edit(b=>b.insert(new vscode.Position(0,0),'// not the selected problem\n')))
    assert.ok(other.isDirty)
    flag('other-dirty')
    await wait('switch-checked')
    assert.equal(fs.readFileSync(scratch,'utf8'),initial)
    assert.ok(other.isDirty,'Checking a different problem saved an unrelated buffer')
    const scratchVersion=other.version
    await vscode.commands.executeCommand('xunlian.applyStarterToCurrentFile','official-starter-clean')
    assert.equal(other.version,scratchVersion,'A template reset replaced an unbound scratch editor')
    assert.equal(fs.readFileSync(scratch,'utf8'),initial,'An unbound scratch file was overwritten on disk')
    assert.ok(other.isDirty,'An unbound scratch editor was saved without consent')
    log('Template reset did not replace or save the unrelated scratch file')
    await other.save()
    log('Unrelated unsaved file was not used or modified')
    flag('untouched')
    await wait('rapid-switch')
    const next=await vscode.workspace.openTextDocument(fs.readFileSync(path.join(root,'next.path'),'utf8'))
    const options={viewColumn:vscode.ViewColumn.One,preview:false}
    const prior=await vscode.window.showTextDocument(doc,options)
    assert.ok(await prior.edit(b=>b.insert(new vscode.Position(0,0),'// unsaved edit before switching\n')))
    await vscode.window.showTextDocument(next,options)
    flag('switched')
    await wait('switch-stable')
    assert.ok(doc.isDirty)
    assert.equal(vscode.window.activeTextEditor.document,next)
    log('Quick switch kept the new target and the previous unsaved buffer')
    flag('stable')
    await wait('can-apply')
    const deadline = Date.now() + 10000
    while (next.getText() && Date.now()<deadline) await new Promise(resolve => setTimeout(resolve,100))
    assert.equal(next.getText(),'','The emptied solution was not reloaded by VS Code')
    assert.ok(!next.isDirty)
    assert.equal(await vscode.commands.executeCommand('xunlian.applyStarterToCurrentFile','official-starter-clean'), true)
    assert.ok(next.getText().includes('@xunlian problemId:CF-706-B'))
    assert.ok(next.getText().includes('taskId:'+task.taskId))
    assert.equal(fs.readFileSync(next.uri.fsPath,'utf8'),next.getText())
    assert.ok(doc.isDirty,'Resetting the new solution saved the original buffer')
    log('Starter reset the empty, bound file and preserved the other unsaved solution')
    const snippet = '// xunlian test snippet'
    await vscode.commands.executeCommand('xunlian.insertTemplate',{template:{name:'Test',code:snippet}})
    assert.ok(next.isDirty && next.getText().includes(snippet))
    assert.ok(!fs.readFileSync(next.uri.fsPath,'utf8').includes(snippet),'Insert unexpectedly saved the file')
    log('Snippet inserted at the cursor without forcing a save')
    flag('applied')
    await wait('passed')
    log('PASS')
  } catch (error) {
    log(error.stack)
    flag('extension-error')
    throw error
  }
}

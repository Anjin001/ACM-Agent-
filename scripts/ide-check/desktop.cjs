// Real Electron main, session, companion HTTP/SSE, IPC, local compiler and backend.
// Only the model is replaced by an instrumented Chat Completions provider on loopback.
const { app, BrowserWindow, session } = require('electron')
const { createServer } = require('node:http')
const { once } = require('node:events')
const { randomUUID } = require('node:crypto')
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const env = process.env
const root = env.XUNLIAN_E2E_DIR
assert.equal(env.XUNLIAN_DESKTOP_SMOKE,'1')
assert.equal(env.XUNLIAN_DESKTOP_PROFILE,path.join(root,'desktop-profile'))
assert.equal(env.XUNLIAN_IDE_WORKSPACE_ROOT,path.join(root,'workspace'))
assert.ok(fs.existsSync(path.join(root,'qa-only')))
app.setPath('userData',env.XUNLIAN_DESKTOP_PROFILE)
const base = 'http://127.0.0.1:' + env.XUNLIAN_PORT
const bridge = 'http://127.0.0.1:' + env.XUNLIAN_COMPANION_PORT
const log = line => fs.appendFileSync(path.join(root,'desktop.log'),line+'\n')
const pause = ms => new Promise(resolve => setTimeout(resolve,ms))
const flag = name => fs.writeFileSync(path.join(root,name),'ok')
const seen = name => fs.existsSync(path.join(root,name))
const summary = '预算刚好等于商品价格时，原来的计数可能漏掉了同价商品。'
const calls = []
let unsafe = false
const model = createServer(async (req,res) => {
  try {
    let body=''
    req.setEncoding('utf8')
    for await (const chunk of req) body+=chunk
    const request=JSON.parse(body)
    const input=JSON.parse(request.messages[1].content)
    if (req.url!=='/v1/chat/completions' || request.model!=='deepseek-flash' ||
        input.problem!=='CF-706-B' || req.headers.authorization!=='Bearer loopback-fixture' || !Array.isArray(input.evidence) ||
        /main\.cpp|PRIVATE_ARRAY|#include|2 3 3 5|3 10 8 6 11|loopback-fixture|userId|taskId|suite|filePath/.test(body)) unsafe=true
    const facts=input.evidence || []
    calls.push(facts)
    const ok=facts.some(x=>x.text.includes('lower_bound')) && facts.some(x=>x.text.includes('同组重跑通过'))
    const reply=ok ? {status:'ok',category:'边界',topic:input.topics[0]||'',summary,
      reason:'同组样例从输出偏小变为通过，改动集中在相等端点。仍需用其他数据验证。',
      check:'下次遇到计数问题，先试目标值恰好出现两次的情况。',basis:facts.slice(0,5).map(x=>x.id)} : {status:'unknown'}
    res.end(JSON.stringify({choices:[{message:{content:JSON.stringify(reply)}}]}))
  } catch { unsafe=true; res.writeHead(400).end() }
})
async function waitFor(label,read,ms=45000) {
  const end=Date.now()+ms
  while (Date.now()<end) {
    if (seen('extension-error')) throw Error('Extension failed, see vscode.log')
    const result=await read()
    if (result) return result
    await pause(180)
  }
  throw Error('Timed out: '+label)
}
async function api(route,body,method=body?'POST':'GET') {
  const response=await session.defaultSession.fetch(base+'/api'+route,{
    method,credentials:'include',headers:{'Content-Type':'application/json'},
    body:body?JSON.stringify(body):undefined,
  })
  if (response.status!==200) throw Error(route+' HTTP '+response.status)
  return response.json()
}
async function health() {
  try { return await (await fetch(bridge+'/ide/health')).json() } catch { return {} }
}
async function run() {
  log('Electron '+process.versions.electron+' | Node '+process.versions.node)
  model.listen(0,'127.0.0.1')
  await once(model,'listening')
  const name='qa_ide_'+Date.now()
  const user=await api('/auth/register',{username:name,password:randomUUID()})
  await api('/plan/tasks',{problemId:'CF-706-B',revision:user.revision})
  const linked=(await api('/ide/tasks')).planTasks.find(t=>t.problemId==='CF-706-B')
  assert.ok(linked?.taskId)
  fs.writeFileSync(path.join(root,'task.json'),JSON.stringify(linked))
  const {practice}=await api('/practice',{taskId:linked.taskId})
  const task=practice.taskId
  const status=await api('/settings/ai',{model:'deepseek-flash',apiKey:'loopback-fixture',
    baseUrl:'http://127.0.0.1:'+model.address().port+'/v1'},'PUT')
  assert.ok(status.aiConfigured && status.username===name)
  const route='/diagnosis/CF-706-B?task='+encodeURIComponent(task)
  const file=path.join(root,'solution.cpp')
  fs.writeFileSync(file,[
    '// @xunlian problemId:CF-706-B platform:CF code:706B taskId:'+task,
    '#include <algorithm>', '#include <iostream>','using namespace std;','int main(){',
    '  int n,q,x,PRIVATE_ARRAY[100]; cin >> n;',
    '  for(int i=0;i<n;i++) cin >> PRIVATE_ARRAY[i];',
    '  sort(PRIVATE_ARRAY, PRIVATE_ARRAY+n); cin >> q;',
    '  while(q--){ cin >> x;',
    '    cout << lower_bound(PRIVATE_ARRAY,PRIVATE_ARRAY+n,x)-PRIVATE_ARRAY << endl;',
    '  }','}',
  ].join('\n'))
  require('../../desktop/main.js')
  const win=await waitFor('desktop window',()=>BrowserWindow.getAllWindows().find(w=>w.webContents.getURL().startsWith(base+'/')))
  const pet=await waitFor('desktop precheck',()=>BrowserWindow.getAllWindows().find(w=>w.webContents.getURL().endsWith('/pet.html')))
  await waitFor('companion readiness',async()=> (await health()).service==='xunlian-ide-bridge')
  // A window URL is visible before Electron's first loadURL promise settles.
  // Navigating earlier cancels startup with ERR_ABORTED on slower machines.
  await waitFor('initial desktop navigation',()=>!win.webContents.isLoadingMainFrame())
  await win.loadURL(base+'/#ability')
  await waitFor('profile',()=>win.webContents.executeJavaScript("!!document.querySelector('.practice-profile')"))
  const inspect=()=>win.webContents.executeJavaScript("document.querySelector('.diagnosis')?.innerText || ''")
  log('Synthetic account logged in, profile open before editing')
  flag('ready')
  await waitFor('VS Code active file and SSE',async()=>{
    const state=await health()
    return seen('initial-saved') && state.ideClients>0 && state.activeContext?.fileName==='main.cpp'
      && state.activeContext?.taskId===linked.taskId && state.activeContext?.sampleCount>0 && !state.activeContext.dirty
  },60000)
  const precheck=()=>pet.webContents.executeJavaScript('window.maoguaiPet.runPetSubmit({autoSubmitOj:false})')
  log('VS Code connected over SSE, active file and practice match')
  const bad=await precheck()
  log('First real C++ sample: '+bad.localVerdict+' | '+bad.compileMs+' ms | '+bad.sampleMessage)
  assert.equal(bad.localVerdict,'WA')
  assert.notEqual(bad.firstFail.actual.trim(),bad.firstFail.expected.trim())
  await waitFor('first IDE signal',async()=> (await api(route)).records===1)
  flag('checked-wa')
  await waitFor('unsaved edit',async()=>seen('buffer-dirty') && (await health()).activeContext?.dirty)
  assert.equal((await api(route)).records,1)
  log('Dirty buffer did not add an edit')
  flag('dirty-observed')
  await waitFor('saved IDE signal',async()=>seen('saved') && (await api(route)).records===2)
  log('Saved change reached the backend without a manual review')
  const good=await precheck()
  log('Second real C++ sample: '+good.localVerdict+' | '+good.compileMs+' ms | '+good.sampleMessage)
  assert.equal(good.localVerdict,'AC')
  const card=await waitFor('model diagnosis',async()=>{
    const data=await api(route)
    return data.proposal?.engine==='model' && data
  })
  assert.equal(card.proposal.summary,summary)
  assert.equal(card.records,3)
  assert.equal(card.proposal.strength,'同组重跑')
  assert.match(JSON.stringify(card.evidence),/第 10 行/)
  assert.ok(!unsafe && calls.length>0)
  assert.equal((await api('/code/review')).length,0)
  const count=async()=>(await api('/memory')).observations.filter(x=>['error_pattern','code_issue'].includes(x.kind)).length
  assert.equal(await count(),0)
  log('3 trace records, '+calls.length+' redacted model request(s), no raw source or sample, zero memory writes')
  log('Grounded evidence '+JSON.stringify(card.evidence))
  await waitFor('live card on ability page',async()=> (await inspect()).includes(summary))
  await win.webContents.executeJavaScript("document.querySelector('.diagnosis').scrollIntoView({block:'center',behavior:'instant'})")
  await pause(300)
  fs.writeFileSync(path.join(root,'ide-card.png'),(await win.webContents.capturePage()).toPNG())
  const before=await inspect()
  assert.match(before,/DeepSeek 自动分析/)
  assert.doesNotMatch(before,/AI 复核/)
  await win.webContents.executeJavaScript("document.querySelector('.diagnosis .remember').click()")
  await waitFor('confirmed single memory',async()=> (await count())===1)
  await waitFor('confirmation visible',async()=> (await inspect()).includes('已加入长期记忆'))
  log('Real Electron profile updated without reload. Confirmed once, exactly one long-term memory.')
  assert.equal(unsafe,false)
  // Opening a second problem folder leaves no matching document in this editor.
  // The test must use the selected file on disk, never the active unrelated one.
  const post = async (url,body) => {
    const r = await fetch(bridge+url,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,200)
    return r.json()
  }
  const entry=await post('/ide/templates',{name:'QA starter',kind:'starter',code:'int main(){}'})
  assert.ok(entry.id && entry.data?.templates.some(t=>t.id===entry.id))
  const chosen=await post('/ide/templates/default-starter',{id:entry.id})
  assert.equal(chosen.data.activeStarterId,entry.id)
  assert.equal(chosen.activeStarterId,entry.id)
  const removed=await (await fetch(bridge+'/ide/templates/'+entry.id,{method:'DELETE'})).json()
  assert.equal(removed.deleted,entry.id)
  assert.ok(!removed.data.templates.some(t=>t.id===entry.id))
  flag('auto-save-test')
  await waitFor('dirty main.cpp',async()=>seen('needs-save') && (await health()).activeContext?.dirty)
  const fresh=await precheck()
  assert.equal(fresh.localVerdict,'AC')
  assert.ok(!fresh.autoOjLaunched)
  assert.ok(fresh.context.lastCheck?.id)
  assert.equal(fresh.context.lastCheck.localVerdict,'AC')
  assert.ok(!('context' in fresh.context.lastCheck),'Check history must not recursively include earlier tests')
  flag('switch-test')
  await waitFor('other editor pending',()=>seen('other-dirty'))
  const second=path.join(root,'second-workspace')
  const opened=await post('/ide/open',{problemId:linked.problemId,taskId:task,workspaceRoot:second})
  assert.ok(opened.codePath.startsWith(second+path.sep))
  const correct=fs.readFileSync(file,'utf8').replace('lower_bound','upper_bound')
  fs.writeFileSync(opened.codePath,correct)
  await pause(750)
  const otherCheck=await precheck()
  assert.equal(otherCheck.localVerdict,'AC')
  assert.equal(otherCheck.codeLength,correct.length)
  assert.notEqual(otherCheck.context.lastCheck.id,fresh.context.lastCheck.id)
  const staleButton=await pet.webContents.executeJavaScript(
    'window.maoguaiPet.recordLocalComplete({markCompleted:false,checkId:'+JSON.stringify(fresh.context.lastCheck.id)+'})')
  assert.equal(staleButton.ok,false,'A button from the previous check recorded the new solution')
  const staleTarget=await pet.webContents.executeJavaScript(
    'window.maoguaiPet.runPetSubmit({autoSubmitOj:false,target:'+JSON.stringify({
      filePath:fresh.context.filePath,problemId:fresh.context.problemId,taskId:fresh.context.taskId,
    })+'})')
  assert.equal(staleTarget.stage,'target-changed','A stale submission button checked another file')
  log('Stale pet actions were rejected and check snapshots stay flat')
  flag('switch-checked')
  await waitFor('unrelated document untouched',()=>seen('untouched'))
  fs.writeFileSync(path.join(second,'standalone.cpp'),'int main(){}')
  await pause(1000)
  assert.equal((await health()).activeContext?.filePath,opened.codePath,'A file with no binding inherited the last problem')
  fs.writeFileSync(path.join(opened.dirPath,'brute.cpp'),'int main(){}')
  await pause(1000)
  assert.equal((await health()).activeContext?.filePath,opened.codePath,'The scratch file inherited main.cpp metadata')
  // Synchronize with the real bridge instead of guessing how long compilation takes.
  async function duringCheck(event,act) {
    const stream=await fetch(bridge+'/ide/events',{signal:AbortSignal.timeout(12000)})
    const result=precheck()
    let buffered=''
    for await (const part of stream.body.pipeThrough(new TextDecoderStream())) {
      buffered+=part
      const frames=buffered.split('\n\n')
      buffered=frames.pop()
      for (const frame of frames) {
        if (!frame.startsWith('event: '+event+'\n')) continue
        await act(JSON.parse(frame.split('\ndata: ')[1]))
        return result
      }
    }
    throw Error('No IDE event: '+event)
  }
  const failedSave=await duringCheck('request-save',async({requestId,filePath})=>{
    assert.equal(filePath,opened.codePath)
    await post('/ide/save-ack',{requestId,filePath:path.join(root,'unrelated.cpp'),saved:true})
    await post('/ide/save-ack',{requestId,filePath,saved:false})
  })
  assert.equal(failedSave.stage,'save','A mismatched acknowledgment hid a failed save')
  const changed=await duringCheck('submit-progress',({stage})=>{
    assert.equal(stage,'checking')
    fs.appendFileSync(opened.codePath,'\n// changed while compiling')
  })
  assert.equal(changed.stage,'target-changed','A stale AC was returned after an edit')
  log('Mismatched acknowledgments, failed saves and in-flight edits were rejected')
  // A delayed editor notification from the previous tab must not take back focus.
  fs.writeFileSync(path.join(root,'next.path'),opened.codePath)
  flag('rapid-switch')
  await waitFor('quick editor switch',()=>seen('switched'))
  await pause(1000)
  assert.equal(path.relative(opened.codePath,(await health()).activeContext.filePath),'','Delayed edit stole the selected solution')
  flag('switch-stable')
  await waitFor('previous editor still dirty',()=>seen('stable'))
  fs.writeFileSync(opened.codePath,'')
  await pause(500)
  assert.equal((await precheck()).stage,'empty-code','The last AC must not be reused after clearing main.cpp')
  await waitFor('empty file cleared the previous verdict',async()=>{
    const state=await health()
    return !!state.activeContext && !state.activeContext.lastCheck && !state.lastSubmitOutcome
  })
  flag('can-apply')
  await waitFor('empty bound file reset',()=>seen('applied'))
  assert.ok(fs.readFileSync(opened.codePath,'utf8').includes('@xunlian problemId:CF-706-B'))
  log('Template save, second workspace, unbound .cpp and bound starter reset checks passed')
  flag('passed')
  log('PASS')
}
app.whenReady().then(run).then(()=>app.quit()).catch(error=>{
  log(error.stack)
  flag('failed')
  app.exit(1)
})

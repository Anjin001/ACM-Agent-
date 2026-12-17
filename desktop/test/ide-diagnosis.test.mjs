import test from 'node:test'
import assert from 'node:assert/strict'
import { createIdeDiagnosis } from '../ide-diagnosis.mjs'

const context = { problemId:'CF-706-B', taskId:'plan-a', traceLinked:true, accountEpoch:1,
  filePath:'private/main.cpp', samples:[{ input:'secret input', expected:'3' }] }
const a = 'int pos=lower_bound(a,a+n,x)-a;', b = a.replace('lower','upper')
const result = (verdict,actual) => ({ ok:true, stage:'done', results:[{ verdict,actual,expected:'3' }] })
const student = { username:'student', taskId:'exercise-1' }
test('只记录已关联题目的保存、提交前自测与原站判题摘要', async () => {
  const log = [], updates = []
  const trace = createIdeDiagnosis(async (path,method,data) => {
    if (method==='GET') return student
    log.push([path,data])
  }, data => updates.push(data), () => 1)
  await trace.saved(context,a)
  await trace.saved({...context,dirty:true},b)
  await trace.saved({...context,traceLinked:false},b)
  assert.equal(log.length,0)
  await trace.checked(context,a,result('WA','1'))
  await trace.saved(context,b)
  await trace.saved(context,b)
  await trace.checked(context,b,result('AC','3'))
  await trace.judged(context,'TESTING')
  await trace.judged(context,'WRONG_ANSWER')
  assert.deepEqual(log.map(([,e]) => e.source), ['ide','editor','ide','judge'])
  assert.deepEqual(log.map(([,e]) => e.result), ['wa','edit','pass','wa'])
  assert.equal(log[2][1].patches[0].kind,'BOUND_UP')
  assert.equal(log[0][1].suite,log[2][1].suite)
  assert.ok(log.every(([path]) => path === '/diagnosis/CF-706-B/events?task=exercise-1&owner=student'))
  assert.equal(updates.length,4)
  assert.doesNotMatch(JSON.stringify([log,updates]), /secret input|main\.cpp|lower_bound|upper_bound/)
})
test('文件、练习和账号互相隔离，延迟回包不会跨账号写入', async () => {
  let user=1, current=student, pendingSwitch=false
  const log=[]
  const trace=createIdeDiagnosis(async (_,method,data) => {
    if (method==='GET') {
      if (pendingSwitch) user++
      return current
    }
    log.push(data)
  },()=>{},()=>user)
  await trace.saved(context,a)
  await trace.saved({...context,filePath:'other/main.cpp'},b)
  current={...student,taskId:'other'}
  await trace.saved(context,b)
  pendingSwitch=true
  await trace.saved(context,a)
  await trace.judged(context,'OK')
  trace.reset()
  assert.equal(log.length,0)
})
test('不可用的后端不会打断编辑器，新版本冲突最多重试一次', async () => {
  let count=0, notices=0
  const trace=createIdeDiagnosis(async (_,method) => {
    if (method==='GET') return student
    if (++count<=2) throw Object.assign(new Error('stale'),{statusCode:409})
  },()=>notices++,()=>1)
  await trace.judged(context,'TLE')
  assert.equal(count,2)
  await trace.judged(context,'OK')
  assert.equal(notices,1)
})

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { api } from '../api'
import { drinkDemo } from '../stressFixtures'

const props=defineProps<{ taskId:string; username:string; problemCode:string; aiConfigured:boolean; initialOpen?:boolean }>()
type Parts={ generator:string; reference:string; candidate:string }
type Sample={ input:string; expected:string }
type Draft={ files:Parts; design:string; comparisonNote:string; exactOutput:boolean }
type Template={ name:string; text:string }
type Row={ size:number; samples:number; medianMs:number|null; medianCpuMs:number|null; peakKiB:number|null }
interface Job {
  id:string; mode:string; status:string; done:number; total:number; message:string
  events:{ step:string; text:string; at:number }[]
  example?:{ kind:string; round:number; seed:number; size:number; input:string; expected:string; actual:string; note:string }
  rows:Row[]; trend?:{ timeExponent:number|null; memoryExponent:number|null; note:string }; files:Parts
  settings?:{ seed:number; rounds?:number; size?:number; scales?:number[]; sampleCount:number; customInput?:string; environment:string }
}
const root='/practice/'+encodeURIComponent(props.taskId)+'/stress'
const editors=[['generator','生成器'],['reference','参考程序（暴力或可信正解）'],['candidate','待测程序（你的解法）']] as const
const files=ref<Parts>({generator:'',reference:'',candidate:''})
const templates=ref<Template[]>([])
const key='xunlian:stress-templates:v1:'+encodeURIComponent(props.username)
const favorite=ref(''), templateName=ref(''), style=ref('')
const statement=ref(''), statementSource=ref(''), sourceUrl=ref(''), samples=ref<Sample[]>([])
const useSamples=ref(false), includeCandidate=ref(false), allowModel=ref(false), compareOverride=ref(false)
const draft=ref<Draft>(), currentDesign=ref('')
const riskyOutput=ref(false), reviewed=ref(false)
const mode=ref<'compare'|'stress'>('compare'), rounds=ref(10), seed=ref(1), size=ref(12)
const scales=ref('500, 1000, 2000, 4000'), extraInput=ref('')
const working=ref(''), error=ref(''), note=ref('')
const status=ref<{ ready:boolean; message:string }>()
const job=ref<Job>()
const active=computed(()=>job.value?.status==='queued' || job.value?.status==='running')
const locked=computed(()=>!!working.value || active.value)
const editorEmpty=computed(()=>Object.values(files.value).every(v=>!v.trim()))
const hasRequired=computed(()=>!!(files.value.generator.trim() && files.value.candidate.trim()
    && (mode.value==='stress' || files.value.reference.trim())))
const canRun=computed(()=>!locked.value && reviewed.value && hasRequired.value
    && (mode.value==='stress' || !riskyOutput.value || compareOverride.value))
let timer:ReturnType<typeof setTimeout>|undefined
let disposed=false, initialized=false
watch(files,()=>{reviewed.value=false}, {deep:true,flush:'sync'})
watch([mode,useSamples],()=>{reviewed.value=false})
function label(v:number|null|undefined) { return v==null?'—':String(v) }
async function run(label:string, action:()=>Promise<void>) {
  if(working.value) return
  working.value=label;error.value='';note.value=''
  try { await action() } catch(e) { error.value=e instanceof Error?e.message:'请求未完成' }
  finally { working.value='' }
}
function showResult(next:Job|null|undefined) {
  if(disposed || !next?.id) return
  job.value=next
  if(timer) clearTimeout(timer)
  if(active.value) timer=setTimeout(()=>void poll(next.id),600)
}
async function poll(id:string) {
  if(disposed) return
  try { showResult(await api<Job>(root+'/jobs/'+encodeURIComponent(id))) }
  catch { error.value='暂时无法获取进度；可以刷新进度，运行不会因此重启。' }
}
onUnmounted(()=>{disposed=true;if(timer) clearTimeout(timer)})
function checkedOpen(event?:Event) {
  if(initialized || (event && !(event.currentTarget as HTMLDetailsElement).open)) return
  initialized=true
  try {
    const saved=JSON.parse(localStorage.getItem(key) ?? '[]')
    if(Array.isArray(saved)) templates.value=saved.filter((x:Template)=>typeof x?.name==='string' && typeof x?.text==='string').slice(0,8)
  } catch { /* optional browser storage */ }
  void run('恢复进度',async()=>{
    const latest=await api<Job|null>(root+'/jobs/latest')
    if(latest?.files && editorEmpty.value) files.value={...latest.files}
    showResult(latest)
  })
}
onMounted(()=>{ if(props.initialOpen) checkedOpen() })
function probe() {
  return run('检查环境',async()=>{ status.value=await api(root+'/readiness') })
}
async function readSource() {
  const v=await api<{text:string;source:string;url:string;samples:Sample[]}>(root+'/statement')
  statementSource.value=v.source;sourceUrl.value=v.url;samples.value=v.samples
  useSamples.value=v.samples.length>0
  if(!v.text){ note.value='没读到公开题面。可以直接粘贴题意、输入输出和约束。'; return }
  statement.value=v.text
}
function fillStatement(){return run('读取题面',readSource)}
function loadTemplate() {
  const item=templates.value.find(t=>t.name===favorite.value)
  if(item){templateName.value=item.name;style.value=item.text}
}
function saveTemplate() {
  const name=templateName.value.trim()
  if(!name || !style.value.trim()){ error.value='请输入模板名称和内容'; return }
  const next=[{name,text:style.value},...templates.value.filter(t=>t.name!==name)].slice(0,8)
  try {
    localStorage.setItem(key,JSON.stringify(next));templates.value=next;favorite.value=name;note.value='模板已保存到这个浏览器，不会自动发送给 AI。'
  } catch {error.value='浏览器没有保存模板；内容仍在这里，可以复制。'}
}
function removeTemplate() {
  const next=templates.value.filter(t=>t.name!==favorite.value)
  try { localStorage.setItem(key,JSON.stringify(next)); templates.value=next;favorite.value='' }
  catch { error.value='未能删除本机模板' }
}
function generate(fromTemplate:boolean) {
  return run('生成可审查草稿',async()=>{
    if(!statement.value.trim()) await readSource()
    if(!statement.value.trim()) return
    draft.value=await api<Draft>(root+'/generate','POST',{
      statement:statement.value,template:fromTemplate?style.value:'',includeCandidate:includeCandidate.value,allowModel:allowModel.value,
    })
    note.value='生成了草稿，还没有运行，也没有覆盖你现有的程序。'
  })
}
function applyDraft() {
  if(!draft.value) return
  const d=draft.value
  files.value={generator:d.files.generator,reference:d.files.reference,candidate:d.files.candidate || files.value.candidate}
  riskyOutput.value=!d.exactOutput;compareOverride.value=false
  currentDesign.value=[d.design,d.comparisonNote].filter(Boolean).join(' ')
  draft.value=undefined;reviewed.value=false
}
function demo() {
  if(!editorEmpty.value) return
  files.value={...drinkDemo}
  currentDesign.value='演示程序故意把等于预算的商店漏掉。生成器会造出等号命中的查询；待测程序不是你的代码。'
}
function start() {
  return run(mode.value==='stress'?'启动压测':'启动对拍',async()=>{
    if(!reviewed.value || !hasRequired.value) return
    const sizes=scales.value.trim().split(/[\s,，]+/).filter(Boolean).map(Number)
    if(mode.value==='stress' && (sizes.length<3 || sizes.length>5 || sizes.some((n,i)=>!Number.isInteger(n) || n<1 || n>100000 || (i>0 && n<=sizes[i-1]!)))) {
      error.value='请填 3–5 个递增的整数规模，例如 500, 1000, 2000, 4000';return
    }
    showResult(await api<Job>(root+'/jobs','POST',{
      mode:mode.value,files:{...files.value},rounds:rounds.value,seed:seed.value,size:size.value,scales:sizes,
      extraInput:extraInput.value,samples:useSamples.value?samples.value:[],reviewed:reviewed.value,
    }))
  })
}
function cancel() {
  return run('取消',async()=>{
    if(job.value) showResult(await api<Job>(root+'/jobs/'+encodeURIComponent(job.value.id)+'/cancel','POST',{}))
  })
}
async function fromFile(role:keyof Parts,event:Event) {
  const field=event.target as HTMLInputElement
  const file=field.files?.[0]
  if(!file) return
  if(file.size>24_000){error.value='单个 C++ 文件最多 24 KB';field.value='';return}
  try { files.value[role]=await file.text() }
  catch { error.value='无法读取文件，可以直接粘贴程序' }
  finally { field.value='' }
}
async function copy(text:string) {
  try { await navigator.clipboard.writeText(text); note.value='已复制' }
  catch { note.value='无法自动复制，可选中内容后按 Ctrl+C' }
}
</script>
<template>
  <details class="panel evidence-panel stress-panel" :open="initialOpen" @toggle="checkedOpen">
    <summary><strong>自动对拍与压测</strong><small>先看程序，再点运行</small></summary>
    <div class="evidence-body">
      <p>生成器提供输入，参考程序和待测程序各自运行并比较输出。AI 可起草这几份程序，但不负责判对错，也不会自动开跑。</p>
      <div class="practice-actions">
        <button class="button secondary" type="button" :disabled="locked" @click="probe">检查运行环境</button>
        <button v-if="problemCode === '706B' && editorEmpty" class="text-button" type="button" :disabled="locked" @click="demo">加载一套会找到反例的演示</button>
        <span v-if="working" role="status">{{ working }}…</span>
      </div>
      <p v-if="status" class="fineprint" role="status">{{ status.message }}</p>
      <p v-if="error" role="alert" class="practice-alert">{{ error }}</p>
      <p v-if="note" role="status" class="fineprint">{{ note }}</p>

      <details class="stress-box">
        <summary>AI 生成与我的模板</summary>
        <div class="evidence-form">
          <div class="practice-actions">
            <button type="button" class="button secondary" :disabled="locked" @click="fillStatement">读取本题题面</button>
            <a v-if="sourceUrl" class="text-button" :href="sourceUrl" target="_blank" rel="noopener noreferrer">{{ statementSource === 'codeforces' ? 'Codeforces 原文' : '题面来源' }} ↗</a>
          </div>
          <label>题意、输入输出与约束<textarea v-model="statement" rows="6" maxlength="18000" spellcheck="false" :disabled="locked" placeholder="读取不到时，可粘贴完整题意和约束" /></label>
          <div class="stress-box">
            <strong>本机模板</strong>
            <label>已保存的模板
              <select v-model="favorite" :disabled="locked" @change="loadTemplate">
                <option value="">不选</option><option v-for="t in templates" :key="t.name" :value="t.name">{{ t.name }}</option>
              </select>
            </label>
            <label>模板名称<input v-model="templateName" maxlength="36" :disabled="locked" /></label>
            <label>代码模板或风格示例<textarea v-model="style" rows="5" maxlength="12000" spellcheck="false" :disabled="locked" placeholder="例如你的生成器骨架、命名或随机写法" /></label>
            <div class="practice-actions">
              <button type="button" class="button secondary" :disabled="locked" @click="saveTemplate">保存模板</button>
              <button v-if="favorite" class="text-button" type="button" :disabled="locked" @click="removeTemplate">删除选中模板</button>
            </div>
          </div>
          <p v-if="!aiConfigured" class="fineprint">尚未配置 AI。你仍然能导入自己的生成器、参考程序和待测程序。</p>
          <template v-else>
            <label class="stress-check"><input v-model="allowModel" type="checkbox" :disabled="locked" />允许将题面和本次选用的模板发送给已配置的 AI</label>
            <label class="stress-check"><input v-model="includeCandidate" type="checkbox" :disabled="locked" />也让 AI 写一份待测程序（否则保留我的代码）</label>
            <div class="practice-actions">
              <button type="button" class="button secondary" :disabled="locked || !allowModel" @click="generate(false)">AI 生成草稿</button>
              <button type="button" class="button secondary" :disabled="locked || !allowModel || !style.trim()" @click="generate(true)">按我的模板生成</button>
            </div>
          </template>
          <div v-if="draft" class="stress-box">
            <h3>生成结果（未运行、未应用）</h3>
            <p>{{ draft.design }}</p><p v-if="draft.comparisonNote">{{ draft.comparisonNote }}</p>
            <p v-if="!draft.exactOutput" class="fineprint">输出可能不唯一或需要特殊检查器，不能默认按逐项相等判题。</p>
            <details v-for="[role,label] in editors.filter(([role])=>!!draft?.files[role])" :key="role">
              <summary>查看草稿：{{ label }}</summary><pre>{{ draft.files[role] }}</pre>
            </details>
            <button type="button" class="button secondary" :disabled="locked" @click="applyDraft">将这份草稿填入编辑器</button>
          </div>
        </div>
      </details>

      <p v-if="currentDesign" class="fineprint">{{ currentDesign }}</p>
      <div class="stress-editors">
        <div v-for="[role,label] in editors" :key="role" class="stress-box">
          <label>{{ label }}<textarea v-model="files[role]" rows="10" maxlength="24000" spellcheck="false" :disabled="locked" /></label>
          <label class="stress-file">打开本机 C++ 文件<input type="file" accept=".cpp,.cc,.cxx,.txt" :aria-label="'导入'+label" :disabled="locked" @change="fromFile(role,$event)" /></label>
        </div>
      </div>
      <p class="fineprint">生成器从标准输入读取两个整数 seed 和 scale，输出一组合法题目输入。其余两个程序按原题输入输出格式运行。压测可不填参考程序。</p>

      <div class="practice-actions">
        <button type="button" :class="['button',mode==='compare'?'primary':'secondary']" :aria-pressed="mode==='compare'" :disabled="locked" @click="mode='compare'">对拍</button>
        <button type="button" :class="['button',mode==='stress'?'primary':'secondary']" :aria-pressed="mode==='stress'" :disabled="locked" @click="mode='stress'">压力测试</button>
      </div>
      <p class="fineprint">{{ mode==='compare' ? '按输出项比较，会停在第一组不同输出。多解、浮点容差和特殊判题暂不支持。' : '每个规模跑三次，只计待测程序的耗时和内存。运行趋势不等于理论复杂度。' }}</p>
      <details>
        <summary>自定义运行配置</summary>
        <div class="evidence-form">
          <div class="evidence-grid">
            <label>起始种子<input v-model.number="seed" type="number" min="0" :disabled="locked" /></label>
            <label v-if="mode==='compare'">最多几组<input v-model.number="rounds" type="number" min="1" max="30" :disabled="locked" /></label>
            <label v-if="mode==='compare'">规模参数<input v-model.number="size" type="number" min="1" max="100000" :disabled="locked" /></label>
            <label v-else>压测规模（逗号分隔）<input v-model="scales" :disabled="locked" /></label>
          </div>
          <label>自定义输入（可选，先运行）<textarea v-model="extraInput" rows="4" maxlength="786432" spellcheck="false" :disabled="locked" /></label>
          <label v-if="samples.length" class="stress-check"><input v-model="useSamples" type="checkbox" :disabled="locked" />先核对读取到的 {{ samples.length }} 组公开样例</label>
        </div>
      </details>
      <label v-if="riskyOutput && mode==='compare'" class="stress-check"><input v-model="compareOverride" type="checkbox" :disabled="locked" />我已确认这道题的输出可按各项相等来比较</label>
      <label class="stress-check"><input v-model="reviewed" type="checkbox" :disabled="locked" />我已审查本次要运行的程序和用例格式</label>
      <div class="practice-actions">
        <button class="button primary" type="button" :disabled="!canRun" @click="start">{{ mode==='compare'?'开始对拍':'开始压测' }}</button>
        <button v-if="active" class="button secondary" type="button" :disabled="!!working" @click="cancel">取消运行</button>
        <button v-if="job" class="text-button" type="button" @click="poll(job.id)">刷新进度</button>
      </div>

      <section v-if="job" class="coach-result stress-result" role="status">
        <h3>{{ job.message }}</h3>
        <progress :value="job.done" :max="job.total || 1" /><span>{{ job.done }} / {{ job.total }}</span>
        <ol v-if="job.events.length"><li v-for="(event,index) in job.events.slice(-8)" :key="event.at + ':' + index">{{ event.text }}</li></ol>
        <div v-if="job.example" class="stress-box">
          <h4>{{ job.status==='found'?'首个反例':'停止原因' }}</h4>
          <p>{{ job.example.note }}</p>
          <small v-if="job.example.round">第 {{ job.example.round }} 组 · 种子 {{ job.example.seed }} · 规模 {{ job.example.size }}</small>
          <div v-if="job.example.input" class="evidence-grid">
            <div><strong>输入</strong><pre>{{ job.example.input }}</pre><button type="button" class="text-button" @click="copy(job.example.input)">复制反例输入</button></div>
            <div><strong>参考输出</strong><pre>{{ job.example.expected }}</pre></div>
            <div><strong>实际输出</strong><pre>{{ job.example.actual }}</pre></div>
          </div>
        </div>
        <div v-if="job.rows.length" class="stress-box">
          <h4>规模与测量结果</h4>
          <ul><li v-for="r in job.rows" :key="r.size">规模 {{ r.size }} · 耗时中位 {{ label(r.medianMs) }} ms · CPU 中位 {{ label(r.medianCpuMs) }} ms · 最大峰值 {{ label(r.peakKiB) }} KiB（{{ r.samples }} 个读数）</li></ul>
          <template v-if="job.trend">
            <p>经验指数：时间 {{ label(job.trend.timeExponent) }}，内存 {{ label(job.trend.memoryExponent) }}。</p><small>{{ job.trend.note }}</small>
          </template>
        </div>
        <details>
          <summary>本次实际运行的代码快照</summary>
          <p v-if="job.settings">
            {{ job.settings.environment }} · 起始种子 {{ job.settings.seed }} · {{ job.settings.sampleCount }} 组样例。
            {{ job.mode === 'stress' ? '规模：' + job.settings.scales?.join('、') : '每组规模 ' + job.settings.size + '，最多 ' + job.settings.rounds + ' 组' }}。
          </p>
          <details v-if="job.settings?.customInput"><summary>本次自定义输入</summary><pre>{{ job.settings.customInput }}</pre></details>
          <details v-for="[role,label] in editors.filter(([role])=>!!job?.files[role])" :key="role"><summary>{{ label }}</summary><pre>{{ job.files[role] }}</pre></details>
        </details>
      </section>
    </div>
  </details>
</template>

<style scoped>
.stress-panel :is(pre, textarea) { font-family: ui-monospace, Consolas, monospace; width: 100%; min-width:0; }
.stress-panel pre { white-space: pre-wrap; overflow-wrap:anywhere; max-height: 19rem; overflow:auto; padding:.65rem; background:rgba(127,127,127,.08); border-radius:8px; }
.stress-panel label { display:grid; gap:.35rem; }
.stress-panel .stress-check { display:flex; align-items:center; gap:.55rem; }
.stress-box { display:grid; gap:.7rem; padding:.85rem; border:1px solid rgba(127,127,127,.27); border-radius:10px; min-width:0; }
.stress-box > summary { cursor:pointer; }
.stress-box > h4 { margin:0; }
.stress-editors { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(240px,100%),1fr)); gap:.7rem; }
.stress-file { font-size:.78rem; }
.stress-result { display:grid; gap:.6rem; overflow-wrap:anywhere; }
.stress-result progress { width:100%; }
</style>

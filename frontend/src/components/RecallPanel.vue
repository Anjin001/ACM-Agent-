<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ArrowRight, BrainCircuit, Check, ChevronDown, CircleCheck, History, RotateCcw, SlidersHorizontal } from 'lucide-vue-next'
import { api, ApiError } from '../api'
import RecallExampleForm from './RecallExampleForm.vue'
import RecallComparison from './RecallComparison.vue'
import type { Feedback, Observation, RecallDeck, RecallResult, RecallTrack } from '../types'

const props = defineProps<{
  deck: RecallDeck
  demo: boolean
  observations: Observation[]
  feedback: Feedback[]
  scheduled: string[]
  busy: boolean
}>()
const emit = defineEmits<{
  updated: [deck: RecallDeck]
  refresh: []
  learn: [questionId?: string]
  practice: []
  ask: [topic: string, cause: string]
  locate: [problemId: string]
  retest: [id: string]
}>()

const selected = ref<number | null>(null)
const confidence = ref<boolean | null>(null)
const saving = ref(false)
const error = ref('')
const message = ref('')
const receipt = ref('')
const output = ref('')
const caseKey = ref('')
const caseTrack = computed(() => records.value.get(caseKey.value))
const exampleHost = ref<HTMLElement>()
const canSubmit = computed(() => confidence.value !== null && (card.value?.input ? !!output.value.trim() : selected.value != null))
const section = ref<'recent' | 'settings' | ''>('')
const editKey = ref('')
const cue = ref('')
const surface = ref<HTMLElement>()
const prompt = ref<HTMLElement>()
const locked = computed(() => props.busy || saving.value)
const card = computed(() => props.deck.cards[0])
const result = computed(() => props.deck.recent.find(r => r.token === receipt.value))
const records = computed(() => new Map(props.deck.tracks.map(t => [t.key, t])))
const active = computed(() => props.deck.tracks.filter(t => !t.paused && !t.retired))
const nextDate = computed(() => active.value.map(t => t.dueOn).filter(day => day > props.deck.day).sort()[0])
const focus = computed(() => records.value.get(result.value?.key || card.value?.key || '')
  || props.deck.tracks.find(t => t.lastDay === props.deck.day && !t.paused)
  || active.value[0])
const check = computed(() => props.observations.find(o => o.id === focus.value?.key))
const editing = computed(() => records.value.get(editKey.value))
const reviewChecklist = computed(() => {
  const feedback = props.feedback.find(f => f.id === editing.value?.feedbackId && f.confirmedCause != null)
  const note = feedback?.note?.trim().replace(/\s+/g, ' ') || ''
  return note.length <= 120 && note !== cue.value ? note : ''
})
const stats = computed(() => props.deck.stats)
const total = computed(() => Math.min(props.deck.limit, props.deck.done + props.deck.due))
const lastLabels = { sureWrong: '有把握却答错', unsureWrong: '还没想清楚', unsureRight: '答对但没把握', sureRight: '有把握且答对' }
const afterLabels = { repeated: '同错再现', verified: '独立核对通过', assisted: '跟练或未确认' }

function verdict(r: RecallResult) {
  return r.correct ? r.confident ? lastLabels.sureRight : lastLabels.unsureRight
    : r.confident ? lastLabels.sureWrong : lastLabels.unsureWrong
}
function timing(t: RecallTrack) {
  if (t.paused) return '回想已暂停'
  if (t.retired) return t.diagnostic ? '已独立答对原诊断题' : '两次换题核对通过'
  if (t.dueOn <= props.deck.day) return props.deck.done >= props.deck.limit ? '下次继续' : '已到期'
  return t.dueOn.slice(5) + ' 再回想'
}
async function openCase(t: RecallTrack) {
  editKey.value = ''
  message.value = ''
  caseKey.value = t.key
  section.value = ''
  await nextTick()
  exampleHost.value?.scrollIntoView({ block: 'nearest' })
}
function caseSaved(deck: RecallDeck) {
  const t = deck.tracks.find(item => item.key === caseKey.value)
  message.value = t?.example ? '已保存反例 · ' + timing(t) : '反例和相应首答已移除'
  caseKey.value = ''
  emit('updated', deck)
}
function edit(t: RecallTrack) {
  caseKey.value = ''
  editKey.value = t.key
  section.value = ''
  void nextTick(() => document.getElementById('private-check')?.focus())
  cue.value = t.cue
  message.value = ''
}
function toggle(tab: 'recent' | 'settings') {
  caseKey.value = ''
  section.value = section.value === tab ? '' : tab
  editKey.value = ''
  message.value = ''
}
function next() {
  receipt.value = ''
  caseKey.value = ''
  section.value = ''
  editKey.value = ''
  message.value = ''
  void nextTick(() => prompt.value?.focus())
}
watch(() => card.value?.token, () => {
  selected.value = null
  output.value = ''
  confidence.value = null
})
watch(editing, row => { if (!row) editKey.value = '' })
async function run(work: () => Promise<void>) {
  if (locked.value) return
  saving.value = true
  error.value = ''
  message.value = ''
  try {
    await work()
  } catch (e) {
    if (e instanceof ApiError && (e.status === 409 || e.status === 404)) emit('refresh')
    error.value = e instanceof Error ? e.message : '保存失败，请重试'
  } finally {
    saving.value = false
  }
}
function submit() {
  if (!card.value || !canSubmit.value) return
  const body = { token: card.value.token, confident: confidence.value,
    ...(card.value.input ? { output: output.value } : { selected: selected.value }) }
  void run(async () => {
    const answer = await api<{ result: RecallResult; deck: RecallDeck }>('/memory/recall/answer', 'POST', body)
    receipt.value = answer.result.token
    section.value = ''
    editKey.value = ''
    emit('updated', answer.deck)
    await nextTick()
    surface.value?.focus({ preventScroll: true })
    if ((surface.value?.getBoundingClientRect().top ?? 0) < 60) surface.value?.scrollIntoView({ block: 'start' })
  })
}
function configure(key: string, change: { cue?: string; paused?: boolean }) {
  void run(async () => {
    const data = await api<RecallDeck>('/memory/recall/settings', 'PATCH', { key, ...change })
    emit('updated', data)
    editKey.value = ''
    message.value = change.paused === undefined ? change.cue ? '自检句已保存' : '已恢复教练建议'
      : change.paused ? '回想已暂停，原有复盘仍保留' : '已恢复回想'
  })
}
</script>

<template>
  <section ref="surface" class="panel recall-panel" tabindex="-1" aria-label="今日回想">
    <header class="recall-head">
      <div class="title">
        <span class="symbol"><BrainCircuit :size="20" /></span>
        <h2>今日回想</h2>
        <span v-if="total" class="progress" :aria-label="'已答 ' + deck.done + ' 张，共 ' + total + ' 张'">
          <i v-for="n in total" :key="n" :class="{ filled: n <= deck.done }" />
          {{ deck.done }} / {{ total }}
        </span>
        <span v-if="card && !result" class="minor">约 30 秒</span>
      </div>
      <div v-if="deck.tracks.length" class="tools">
        <button type="button" @click="emit('learn')">概念快诊 <ArrowRight :size="14" /></button>
        <button v-if="deck.recent.length" type="button" :aria-expanded="section === 'recent'" @click="toggle('recent')">
          <History :size="14" />首答记录 <ChevronDown :size="13" />
        </button>
        <button type="button" :aria-expanded="section === 'settings'" @click="toggle('settings')">
          <SlidersHorizontal :size="14" />管理回想 <ChevronDown :size="13" />
        </button>
      </div>
    </header>

    <div v-if="section === 'settings'" class="fold">
      <p v-if="demo" class="minor">演示空间共用，登录个人账号可写自己的自检句和反例。</p>
      <p class="minor">暂停会隐藏这项的回想和陪练自检。原复盘与换题安排保留，可在下方教练记忆中单独管理。</p>
      <div v-for="t in deck.tracks" :key="t.key" class="manage-row">
        <div>
          <strong>{{ t.topic || '综合' }} · {{ t.cause }}</strong>
          <p class="minor">{{ t.code }} · {{ timing(t) }}<template v-if="t.lastState"> · {{ lastLabels[t.lastState] }}</template></p>
          <p v-if="t.cue">{{ t.cue }}</p>
        </div>
        <div class="tools">
          <button v-if="!demo && !t.diagnostic && (!t.retired || t.example)" type="button" :disabled="locked" @click="openCase(t)">
            {{ t.example ? '管理反例' : '存反例' }}
          </button>
          <button v-if="!demo && !t.diagnostic" type="button" :disabled="locked" @click="edit(t)">编辑自检句</button>
          <button v-if="!t.retired || t.paused" type="button" :disabled="locked" @click="configure(t.key, { paused: !t.paused })">
            {{ t.paused ? '恢复回想' : '暂停回想' }}
          </button>
        </div>
      </div>
    </div>
    <div v-else-if="section === 'recent'" class="fold">
      <p class="minor">最近 {{ deck.recent.length }} 次首答。每项每天只记第一次，回想不计入做题数和复测。</p>
      <details v-for="r in deck.recent" :key="r.token">
        <summary>{{ r.day.slice(5) }} · {{ r.skill }} · <strong :class="{ caution: !r.correct }">{{ verdict(r) }}</strong></summary>
        <p>{{ r.prompt }}</p>
        <RecallComparison v-if="r.input" :result="r" />
        <p v-else>你选了 {{ r.picked }}，正确答案是 {{ r.answer }}。</p>
        <p>{{ r.explanation }}</p>
      </details>
    </div>

    <div class="recall-body" :class="{ single: !focus }">
      <div v-if="result" class="response" aria-live="polite">
        <div class="line">
          <strong :class="result.correct ? 'good' : 'caution'">
            <CircleCheck v-if="result.correct" :size="17" /><RotateCcw v-else :size="16" />{{ verdict(result) }}
          </strong>
          <span v-if="focus" class="minor">{{ timing(focus) }}</span>
        </div>
        <p class="minor">{{ result.prompt }}</p>
        <RecallComparison v-if="result.input" :result="result" />
        <p v-else-if="!result.correct" class="answer">你选了 {{ result.picked }}，正确答案是 <strong>{{ result.answer }}</strong>。</p>
        <p v-else class="answer">答案是 <strong>{{ result.answer }}</strong>。</p>
        <p>{{ result.explanation }}</p>
        <div class="actions">
          <button v-if="card" class="button primary" type="button" @click="next">下一张 <ArrowRight :size="15" /></button>
          <button v-else type="button" class="text-button" @click="next"><Check :size="16" />完成今日回想</button>
          <span class="minor">{{ result.correct && result.confident ? '延长间隔，换题时再看能否独立用上。' : result.input ? '明天再手算一次。' : '明天换一组数据再试。' }}</span>
        </div>
      </div>

      <form v-else-if="card" :key="card.token" class="question" @submit.prevent="submit">
        <div class="line"><strong class="skill">{{ card.skill }}</strong><span class="minor">{{ card.reason }}</span></div>
        <h3 ref="prompt" tabindex="-1">{{ card.prompt }}</h3>
        <div v-if="card.input" class="manual-case">
          <div><strong>输入</strong><pre>{{ card.input }}</pre></div>
          <label class="blind">写出预期输出
            <textarea v-model="output" maxlength="250" rows="4" :disabled="locked" placeholder="先手算，再提交。比较时忽略空白差异。" />
          </label>
        </div>
        <fieldset v-else class="choices" :class="{ three: card.options.length === 3 }" aria-label="选择一个答案">
          <label v-for="(option, i) in card.options" :key="i" :class="{ chosen: selected === i }">
            <input v-model="selected" type="radio" name="recall-answer" :value="i" :disabled="locked" />
            <span>{{ 'ABCD'[i] }}</span>{{ option }}
          </label>
        </fieldset>
        <div class="predict">
          <fieldset class="confidence" aria-label="对这次回答有把握吗">
            <legend>把握程度</legend>
            <label v-for="v in [false, true]" :key="String(v)" :class="{ chosen: confidence === v }">
              <input v-model="confidence" type="radio" name="recall-confidence" :value="v" :disabled="locked" />
              {{ v ? '有把握' : '不确定' }}
            </label>
          </fieldset>
          <button type="submit" class="button primary" :disabled="locked || !canSubmit">
            提交回想 <ArrowRight :size="15" />
          </button>
        </div>
      </form>

      <div v-else class="rest">
        <template v-if="!deck.tracks.length">
          <strong>从上次卡住的地方开始</strong>
          <p>做一组理解题，或在实战复盘中确认错因。教练每天最多安排 {{ deck.limit }} 张回想卡。</p>
          <div class="actions">
            <button type="button" class="button outline" @click="emit('learn')">去做理解诊断 <ArrowRight :size="14" /></button>
            <button type="button" class="text-button" @click="emit('practice')">去实战复盘</button>
          </div>
        </template>
        <template v-else>
          <strong>{{ deck.done ? '今天已完成 ' + deck.done + ' 张' : '今天没有到期的回想' }}</strong>
          <p v-if="deck.due && deck.done >= deck.limit">今天最多 3 张，还有 {{ deck.due }} 项将留到下次。</p>
          <p v-else-if="nextDate">下一次在 {{ nextDate.slice(5) }}。答错或不确定，次日再试。连续有把握地答对，间隔延长到 3、7、14 天。</p>
          <p v-else>出现新的复盘错因，或理解诊断需要提示时，教练会在这里出题。</p>
        </template>
      </div>

      <aside v-if="focus" aria-label="这条记忆的进展">
        <h3>{{ focus.topic || '综合' }} · {{ focus.cause }}</h3>
        <ol>
          <li class="marked">
            <button v-if="focus.problemId" type="button" @click="emit('locate', focus.problemId)">{{ focus.sourceDay.slice(5) }} · {{ focus.code }} 复盘 ↗</button>
            <span v-else>{{ focus.sourceDay.slice(5) }} · {{ focus.code }}</span>
          </li>
          <li :class="{ marked: focus.lastState }">{{ focus.lastState ? focus.lastDay.slice(5) + ' · ' + lastLabels[focus.lastState] : '先独立回想，再看解释' }}</li>
          <li v-if="focus.diagnostic" :class="{ marked: focus.retired }">
            {{ focus.retired ? '原诊断题已独立答对' : '下次试着不看提示答对原诊断题' }}
          </li>
          <li v-else :class="{ marked: focus.validations > 0 }">
            <span v-if="focus.transfer">{{ focus.transferCode }} · {{ afterLabels[focus.transfer] }} · </span>
            换题核对 {{ focus.validations }}/2
          </li>
        </ol>
        <button v-if="focus.diagnostic && !focus.retired && (result || !card)" type="button" class="under consult"
          @click="emit('learn', focus.key.replace(/^diagnosis\//, ''))">重做理解诊断 <ArrowRight :size="14" /></button>
        <button v-if="focus.lastState || focus.diagnostic" type="button" class="under consult"
          @click="emit('ask', focus.topic, focus.cause)">问教练，换题还会再犯吗？ <ArrowRight :size="13" /></button>
        <template v-if="!focus.diagnostic && (result || !card)">
          <p class="cue">{{ focus.cue || focus.suggested }}</p>
          <div class="actions">
            <button v-if="!demo && (!focus.retired || focus.example)" type="button" class="under" @click="openCase(focus)">
              {{ focus.example ? '管理反例' : '存反例' }}
            </button>
            <button v-if="!demo" type="button" class="under" @click="edit(focus)">{{ focus.cue ? '改自检句' : '写我的自检句' }}</button>
            <span v-if="scheduled.includes(focus.key)" class="minor">已排入本周</span>
            <button v-else-if="check?.due" class="under" type="button" :disabled="locked" @click="emit('retest', focus.key)">安排换题复测</button>
            <span v-else-if="check?.dueOn" class="minor">{{ check.dueOn.slice(5) }} 换题核对</span>
          </div>
        </template>
      </aside>
    </div>

    <div v-if="caseTrack" ref="exampleHost">
      <RecallExampleForm :key="caseTrack.key" :memory-id="caseTrack.key" :feedback-id="caseTrack.feedbackId"
        :code="caseTrack.code" :example="caseTrack.example" :retired="caseTrack.retired" :busy="locked"
        @updated="caseSaved" @close="caseKey = ''" />
    </div>
    <form v-if="editing" class="custom" @submit.prevent="configure(editing!.key, { cue: cue.trim() })">
      <label for="private-check">{{ editing.topic }} · {{ editing.cause }} 的自检句</label>
      <p class="minor">仅用于本站个人自检，不会作为教练提示词发送。留空可恢复默认建议。</p>
      <button v-if="reviewChecklist" type="button" class="under" @click="cue = reviewChecklist">沿用复盘清单 · {{ reviewChecklist }}</button>
      <input id="private-check" v-model="cue" type="text" maxlength="120" :placeholder="editing.suggested" />
      <div class="actions">
        <button type="submit" :disabled="locked" class="button primary">保存自检句</button>
        <button type="button" class="text-button" @click="editKey = ''">取消</button>
        <span class="minor">{{ cue.length }}/120</span>
      </div>
    </form>
    <p v-if="message" role="status" class="feedback good">{{ message }}</p>
    <p v-if="error" role="alert" class="feedback caution">{{ error }} <button class="under" @click="emit('refresh')">刷新记忆</button></p>
    <footer v-if="deck.tracks.length">
      <div v-if="stats.count" class="metrics">
        <span>近 30 天首答正确 <strong>{{ stats.correct }}/{{ stats.count }}</strong></span>
        <span>有把握却答错 <strong>{{ stats.confidentWrong }}</strong> 次</span>
        <span>答对但不确定 <strong>{{ stats.unsureRight }}</strong> 次</span>
      </div>
      <div v-if="stats.transferred || stats.repeated" class="metrics">
        <span>回想后换题的最近结果</span>
        <span>独立核对 <strong>{{ stats.transferred }}</strong> 项</span>
        <span>同错再现 <strong>{{ stats.repeated }}</strong> 项</span>
      </div>
      <span v-if="!stats.count || !(stats.transferred || stats.repeated)" class="minor">回想只看首答，不计做题数和独立复测。</span>
    </footer>
  </section>
</template>

<style scoped>
.recall-panel {
  --recall-color: color-mix(in srgb, #0d9b8b 64%, var(--ink));
  --recall-tint: color-mix(in srgb, var(--recall-color) 7%, var(--surface-subtle));
  --recall-line: color-mix(in srgb, var(--recall-color) 28%, var(--border));
  scroll-margin-top: 70px;
  min-width: 0;
  padding: 18px 22px;
  color: var(--ink);
  font-size: 14px;
  line-height: 1.65;
  overflow-wrap: anywhere;
}
pre, .blind textarea { display:block; width:100%; min-width:0; padding:10px 12px; border-radius:8px; color:var(--ink); background:var(--surface-subtle); font: 14px/1.5 ui-monospace,monospace; white-space:pre-wrap; overflow-wrap:anywhere; }
.manual-case { display:grid; grid-template-columns: minmax(0,1fr) minmax(0,1fr); gap:14px; }
.manual-case pre { margin:4px 0 0; max-height:210px; overflow:auto; }
.blind { display:flex; flex-direction:column; font-weight:600; }
.blind textarea { border:1px solid var(--border-strong); resize:vertical; margin-top:4px; flex:1; font-weight:400; }
:root[data-theme='dark'] .recall-panel { --recall-color: #6cdbc7; }
.recall-panel:focus, h3:focus { outline: none; }
.recall-head, .title, .tools, .line, .predict, .actions, .progress, .manage-row, .metrics, footer {
  display: flex; flex-wrap: wrap; align-items: center; gap: 10px;
}
.recall-head, .predict, .manage-row, footer { justify-content: space-between; }
.title h2 { font-size: 17px; font-weight: 700; }
.symbol { display: inline-flex; padding: 6px; color: var(--recall-color); background: var(--recall-tint); border-radius: 10px; }
.minor, .progress, .metrics { font-size: 12.5px; color: var(--muted); }
.progress { gap: 4px; font-variant-numeric: tabular-nums; }
.progress i { width: 17px; height: 5px; border-radius: 5px; background: var(--border-strong); }
.progress i:last-of-type { margin-right: 4px; }
.progress i.filled { background: var(--recall-color); }
.tools { gap: 4px; }
.tools button, .under, .line strong {
  display: inline-flex; gap: 5px; align-items: center; font-size: 13px; font-weight: 600;
}
.tools button { padding: 7px 9px; color: var(--ink-soft); border-radius: 8px; }
.tools button:hover, .tools button[aria-expanded="true"] { color: var(--recall-color); background: var(--recall-tint); }
.recall-body { display: grid; grid-template-columns: minmax(0, 1.9fr) minmax(270px, 1fr); gap: 24px; margin-top: 16px; }
.recall-body.single { grid-template-columns: 1fr; }
.skill, .good, .under { color: var(--recall-color); }
.caution { color: color-mix(in srgb, #e17e23 72%, var(--ink)); }
.question, .response, .rest, .custom { display: grid; align-content: center; gap: 12px; min-width: 0; }
.rest { justify-items: start; gap: 6px; color: var(--ink-soft); }
.rest strong { font-size: 16px; color: var(--ink); }
.rest .actions { margin-top: 6px; }
.rest .button { color: var(--ink); background: var(--surface-subtle); }
.question h3 { line-height: 1.65; font-size: 16px; font-weight: 620; }
.response { gap: 8px; }
.response .line strong { font-size: 16px; }
.response p { line-height: 1.7; }
.answer { font-size: 15px; }
fieldset { min-width: 0; border: 0; margin: 0; padding: 0; }
.choices { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.choices.three { grid-template-columns: repeat(3, minmax(0, 1fr)); }
fieldset label {
  position: relative; display: flex; gap: 9px; align-items: center; justify-content: center; padding: 9px 10px;
  border-radius: 10px; font-variant-numeric: tabular-nums; background: var(--surface); color: var(--ink);
  font-size: 14px; font-weight: 600; border: 1px solid var(--border-strong); cursor: pointer;
}
fieldset label input { position: absolute; inset: 0; width: 100%; height: 100%; margin: 0; opacity: 0; cursor: pointer; }
fieldset label:has(input:focus-visible) { outline: 2px solid var(--recall-color); outline-offset: 2px; }
fieldset label span { font-size: 12px; color: var(--muted); }
@media (hover: hover) {
  fieldset label:hover { border-color: var(--recall-color); }
}
fieldset label.chosen { background: var(--recall-tint); color: var(--recall-color); border-color: var(--recall-color); }
fieldset label.chosen span { color: inherit; }
.confidence { display: flex; align-items: center; gap: 6px; }
.confidence legend { float: left; margin-right: 6px; color: var(--muted); font-size: 13px; }
.confidence label { font-size: 13px; padding: 6px 14px; border-radius: 24px; }
aside { align-self: start; background: var(--recall-tint); border: 1px solid var(--recall-line); border-radius: 14px; padding: 14px 16px; }
aside h3 { font-size: 14px; font-weight: 650; }
aside ol { padding: 0; margin: 10px 0 0; list-style: none; font-size: 13px; color: var(--ink-soft); }
aside li { position: relative; padding: 0 0 7px 21px; }
aside li:last-child { padding-bottom: 0; }
aside li::before { content: ''; position: absolute; top: 7px; left: 0; height: 8px; width: 8px; border-radius: 50%; border: 1.5px solid var(--recall-color); }
aside li:not(:last-child)::after { content: ''; position: absolute; top: 17px; bottom: -5px; left: 3.5px; border-left: 1px solid var(--recall-line); }
aside li.marked::before { background: var(--recall-color); }
aside li button, .under { color: var(--recall-color); text-align: left; }
aside button:hover, .under:hover { text-decoration: underline; }
.consult { margin: 9px 12px 0 0; }
.cue { margin: 10px 0 5px; border-top: 1px solid var(--recall-line); padding-top: 9px; font-size: 13.5px; }
.fold, .custom { margin-top: 12px; padding: 12px 16px; background: var(--surface-subtle); border-radius: 12px; }
.fold { max-height: 320px; overflow: auto; }
.manage-row, details { padding: 10px 0 6px; border-top: 1px solid var(--border); margin-top: 7px; font-size: 13px; }
summary { cursor: pointer; color: var(--ink); }
details p { margin-top: 6px; color: var(--ink-soft); }
.custom { gap: 6px; }
.custom label { font-weight: 600; }
.custom input { background: var(--surface); color: var(--ink); padding: 10px; border: 1px solid var(--border-strong); border-radius: 8px; width: 100%; min-width: 0; }
.feedback { margin-top: 12px; font-size: 13px; }
footer { border-top: 1px solid var(--border); padding-top: 12px; margin-top: 18px; }
.metrics { gap: 6px 16px; }
.metrics strong { color: var(--ink); font-size: 14px; }
@media (max-width: 1150px) {
  .choices:not(.three) { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 920px) {
  .recall-body { grid-template-columns: minmax(0,1fr); gap: 14px; }
}
@media (max-width: 600px) {
  .recall-panel { padding: 14px; }
  .manual-case { grid-template-columns: minmax(0,1fr); gap:8px; }
  .recall-head { gap: 6px; }
  .tools button { padding: 5px 6px; }
  .question h3 { font-size: 15px; }
  .predict .button { width: 100%; }
  .confidence { flex-wrap: wrap; }
  fieldset label { padding: 9px 5px; }
  .metrics { gap: 4px 10px; }
}
</style>

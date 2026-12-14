<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { api } from '../api'

const props = defineProps<{ demo: boolean; username: string }>()
const emit = defineEmits<{ plan: []; login: []; lab: []; practice: [task: string] }>()
interface View {
  status: 'none' | 'waiting' | 'ready' | 'open' | 'seen' | 'skipped' | 'committed'
  dueAt?: number
  roundId?: string
  prompt?: { title: string; values: number[]; budget: number; mode: 'books' | 'water' }
  attempt?: { count: number; left?: number; right?: number; amount?: number; noHelp: boolean; committedAt: number; outcome: string }
  reveal?: { count: number; left: number; right: number; explanation: string; sourceStillConfirmed: boolean; url: string }
}
const path = '/transfer/retest'
interface History { taskId: string; cause?: string; state: string; createdAt: number }
const view = ref<View>()
const history = ref<History[]>([])
const previousRetests = ref<{ title:string; committedAt:number; outcome:string; sourceStillConfirmed:boolean }[]>([])
const error = ref('')
const busy = ref(false)
const count = ref<number | ''>('')
const left = ref<number | ''>('')
const right = ref<number | ''>('')
const amount = ref<number | ''>('')
const noHelp = ref('')
let restoring = false
const draftKey = (roundId: string) => 'xunlian:retest-input:' + encodeURIComponent(props.username) + ':' + roundId
function clearDraft(id?: string) { if (id) try { localStorage.removeItem(draftKey(id)) } catch { /* optional browser storage */ } }
function adopt(next: View) {
  const previous = view.value
  view.value = next
  if (next.status !== 'open' || !next.roundId || previous?.roundId === next.roundId) return
  restoring = true
  try {
    const d = JSON.parse(localStorage.getItem(draftKey(next.roundId)) ?? '{}')
    const value = (v: unknown) => typeof v === 'number' && Number.isInteger(v) && v >= 0 && v <= 3000 ? v : ''
    count.value = value(d.count); left.value = value(d.left); right.value = value(d.right); amount.value = value(d.amount)
    noHelp.value = d.noHelp === 'none' || d.noHelp === 'other' ? d.noHelp : ''
  } catch { count.value = ''; left.value = ''; right.value = ''; amount.value = ''; noHelp.value = '' }
  finally { restoring = false }
}
watch([count,left,right,amount,noHelp], () => {
  const id = view.value?.roundId
  if (!restoring && view.value?.status === 'open' && id)
    try { localStorage.setItem(draftKey(id),JSON.stringify({count:count.value,left:left.value,right:right.value,amount:amount.value,noHelp:noHelp.value})) }
    catch { /* optional browser storage */ }
}, {flush:'sync'})
const outcomes: Record<string,string> = {
  target_pass: '首答覆盖目标，未观察到该错法复现',
  compatible_recurrence: '首答与原错法相符，错因待核对',
  incorrect_other: '首答不正确，不能据此归因',
  inconclusive: '未纳入无提示统计',
}
async function run(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await action() }
  catch (e) { error.value = e instanceof Error ? e.message : '操作未完成' }
  finally { busy.value = false }
}
function refresh() {
  return run(async () => {
    const next = await api<View>(path)
    adopt(next)
    if (['none', 'committed', 'skipped', 'seen'].includes(next.status)) {
      history.value = await api<History[]>('/transfer/history')
      previousRetests.value = await api<typeof previousRetests.value>(path + '/history')
    }
  })
}
function open() { return run(async () => { adopt(await api<View>(path + '/open', 'POST', {})) }) }
function seen() {
  return run(async () => {
    const roundId = view.value?.roundId
    adopt(await api<View>(path + '/seen', 'POST', { roundId }))
    clearDraft(roundId)
  })
}
function commit() {
  return run(async () => {
    const roundId = view.value?.roundId
    const water = view.value?.prompt?.mode === 'water'
    const next = await api<View>(path + '/commit', 'POST', {
      roundId,
      count: count.value === '' ? null : count.value,
      left: !water && Number(count.value) > 0 && left.value !== '' ? left.value : null,
      right: !water && Number(count.value) > 0 && right.value !== '' ? right.value : null,
      amount: water && amount.value !== '' ? amount.value : null,
      noHelp: noHelp.value === 'none',
    })
    adopt(next)
    if (next.status === 'committed' && next.roundId === roundId) clearDraft(roundId)
  })
}
onMounted(() => { if (!props.demo) return refresh() })
</script>

<template>
  <section class="panel evidence-panel retest-panel">
    <div class="evidence-body">
      <span class="section-kicker">训练验证</span>
      <h1>跨题复测</h1>
      <p>用一道不同的题手算验证。首答提交前不展示提示，提交后再看判定和解释。</p>
      <p v-if="error" role="alert" class="practice-alert">{{ error }} <button class="text-button" @click="refresh">刷新状态</button></p>
      <template v-if="demo">
        <p>请使用个人账号保存复测和首答。</p><button class="button primary" @click="emit('login')">登录或注册</button>
      </template>
      <template v-else-if="view?.status === 'none'">
        <p>暂无待复测题。支持的练习里确认错因后，可以安排一次复测。</p>
        <div class="practice-actions">
          <button class="button primary" type="button" @click="emit('lab')">打开反例实验题</button>
          <button class="text-button" type="button" @click="emit('plan')">返回周训练计划</button>
        </div>
      </template>
      <template v-else-if="view?.status === 'waiting'">
        <h2>已安排</h2>
        <p>可开始时间：{{ view.dueAt ? new Date(view.dueAt).toLocaleString() : '稍后' }}。留出间隔再做，不把刚看完的提示当成掌握。</p>
        <button class="button secondary" type="button" :disabled="busy" @click="refresh">刷新状态</button>
      </template>
      <template v-else-if="view?.status === 'ready'">
        <p>复测已就绪。打开后如果认出做过的题，可以跳过，不扣分。</p>
        <button class="button primary" type="button" :disabled="busy" @click="open">开始复测</button>
      </template>
      <template v-else-if="view?.status === 'seen' || view?.status === 'skipped'">
        <p>这次未计入复测：已见过题目、主动跳过，或原错因已撤回。</p>
      </template>
      <template v-else-if="view?.prompt">
        <h2>{{ view.prompt.title }}</h2>
        <p v-if="view.prompt.mode === 'water'">这些是珊瑚柱的高度。低于水位的柱子要补水到同一高度，高于水位的不加水。在总水量限制下，求最高的整数水位，并写出实际用了多少水。</p>
        <p v-else>任选一本作为起点，依次完整阅读连续的书。给定每本耗时和总时间，最多能读几本？再填一段达到这个数量的区间，书从 1 编号。</p>
        <div class="evidence-case">
          <strong>{{ view.prompt.mode === 'water' ? '珊瑚柱高度' : '用时（按题目顺序）' }}</strong>
          <pre>{{ view.prompt.values.join('　') }}</pre>
          <span>{{ view.prompt.mode === 'water' ? '总水量' : '总时间' }}：{{ view.prompt.budget }}</span>
        </div>
        <form v-if="view.status === 'open'" class="evidence-form" @submit.prevent="commit">
          <div v-if="view.prompt.mode === 'water'" class="evidence-grid">
            <label>最高水位<input v-model.number="count" type="number" min="1" max="1000" :disabled="busy" required /></label>
            <label>实际用水<input v-model.number="amount" type="number" min="0" max="3000" :disabled="busy" required /></label>
          </div>
          <div v-else class="evidence-grid">
            <label>最大数量<input v-model.number="count" type="number" min="0" :max="view.prompt.values.length" :disabled="busy" required /></label>
            <label v-if="count !== 0">起点<input v-model.number="left" type="number" min="1" :max="view.prompt.values.length" :disabled="busy" required /></label>
            <label v-if="count !== 0">终点<input v-model.number="right" type="number" min="1" :max="view.prompt.values.length" :disabled="busy" required /></label>
          </div>
          <div class="retest-control">
            <label for="retest-external-help">本次是否用了站外帮助？</label>
            <select id="retest-external-help" v-model="noHelp" required :disabled="busy"><option value="" disabled>请选择</option><option value="none">没有</option><option value="other">有，或记不清</option></select>
          </div>
          <div class="practice-actions">
            <button class="button primary" type="submit" :disabled="busy">提交并锁定首答</button>
            <button class="text-button" type="button" :disabled="busy" @click="seen">这题我见过，换一道</button>
          </div>
        </form>
        <section v-else-if="view.attempt && view.reveal" class="coach-result" aria-live="polite">
          <h3>{{ outcomes[view.attempt.outcome] ?? '首答已保存' }}</h3>
          <p v-if="view.prompt.mode === 'water'">你的首答：水位 {{ view.attempt.count }}，用水 {{ view.attempt.amount }}。{{ view.reveal.explanation }}</p>
          <template v-else>
            <p>你的首答：{{ view.attempt.count }} 本<span v-if="view.attempt.count">，第 {{ view.attempt.left }} 至 {{ view.attempt.right }} 本</span>。</p>
            <p>可读 {{ view.reveal.count }} 本。{{ view.reveal.explanation }}</p>
          </template>
          <p v-if="!view.reveal.sourceStillConfirmed">原错因已撤回；首答事实保留，不再作为该错因的迁移证据。</p>
          <p class="fineprint">这是手算首答，不是代码 AC。系统只能记录站内行为和你的自报，不能验证站外帮助。</p>
          <div class="practice-actions">
            <a class="text-button" :href="view.reveal.url" target="_blank" rel="noopener noreferrer">查看原题 ↗</a>
            <button class="text-button" type="button" @click="emit('lab')">回到反例练习</button>
          </div>
        </section>
      </template>
      <p v-else-if="!error" role="status">正在读取……</p>
      <section v-if="history.length && view && ['none', 'committed', 'skipped', 'seen'].includes(view.status)" class="coach-result">
        <h2>错因证据</h2>
        <ul v-if="previousRetests.length" aria-label="更早的复测首答">
          <li v-for="past in previousRetests" :key="past.committedAt">{{ past.title }} · {{ outcomes[past.outcome] }}{{ past.sourceStillConfirmed ? '' : '（源错因已撤回）' }}</li>
        </ul>
        <p class="fineprint">只用已确认的记录调整下一次用例顺序。撤回记录会保留原始输出，但不再参与推荐。</p>
        <ul>
          <li v-for="row in history" :key="row.taskId">
            <button class="text-button" type="button" @click="emit('practice', row.taskId)">{{ new Date(row.createdAt).toLocaleDateString() }} · {{ row.cause || (row.state === 'match' ? '未发现输出差异' : '错因未确认') }}</button>
          </li>
        </ul>
      </section>
    </div>
  </section>
</template>

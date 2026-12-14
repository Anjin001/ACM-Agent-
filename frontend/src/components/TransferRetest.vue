<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api'

const props = defineProps<{ demo: boolean }>()
const emit = defineEmits<{ plan: []; login: []; lab: []; practice: [task: string] }>()
interface View {
  status: 'none' | 'waiting' | 'ready' | 'open' | 'seen' | 'skipped' | 'committed'
  dueAt?: number
  prompt?: { title: string; values: number[]; budget: number }
  attempt?: { count: number; left?: number; right?: number; noHelp: boolean; committedAt: number; outcome: string }
  reveal?: { count: number; left: number; right: number; explanation: string; sourceStillConfirmed: boolean }
}
const path = '/transfer/retest'
interface History { taskId: string; cause?: string; state: string; createdAt: number }
const view = ref<View>()
const history = ref<History[]>([])
const error = ref('')
const busy = ref(false)
const count = ref<number | ''>('')
const left = ref<number | ''>('')
const right = ref<number | ''>('')
const noHelp = ref('')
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
    view.value = await api<View>(path)
    if (['none', 'committed', 'skipped', 'seen'].includes(view.value.status))
      history.value = await api<History[]>('/transfer/history')
  })
}
function open() { return run(async () => { view.value = await api<View>(path + '/open', 'POST', {}) }) }
function seen() { return run(async () => { view.value = await api<View>(path + '/seen', 'POST', {}) }) }
function commit() {
  return run(async () => {
    view.value = await api<View>(path + '/commit', 'POST', {
      count: count.value === '' ? null : count.value,
      left: Number(count.value) > 0 && left.value !== '' ? left.value : null,
      right: Number(count.value) > 0 && right.value !== '' ? right.value : null,
      noHelp: noHelp.value === 'none',
    })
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
        <p>任选一本作为起点，依次完整阅读连续的书。给定每本耗时和总时间，最多能读几本？再填一段达到这个数量的区间，书从 1 编号。</p>
        <div class="evidence-case"><strong>用时（按题目顺序）</strong><pre>{{ view.prompt.values.join('　') }}</pre><span>总时间：{{ view.prompt.budget }}</span></div>
        <form v-if="view.status === 'open'" class="evidence-form" @submit.prevent="commit">
          <div class="evidence-grid">
            <label>最大数量<input v-model.number="count" type="number" min="0" :max="view.prompt.values.length" :disabled="busy" required /></label>
            <label v-if="count !== 0">起点<input v-model.number="left" type="number" min="1" :max="view.prompt.values.length" :disabled="busy" required /></label>
            <label v-if="count !== 0">终点<input v-model.number="right" type="number" min="1" :max="view.prompt.values.length" :disabled="busy" required /></label>
          </div>
          <label>这次作答有参考过题解或外部提示吗？
            <select v-model="noHelp" required :disabled="busy"><option value="" disabled>请选择</option><option value="none">没有</option><option value="other">有，或记不清</option></select>
          </label>
          <div class="practice-actions">
            <button class="button primary" type="submit" :disabled="busy">提交并锁定首答</button>
            <button class="text-button" type="button" :disabled="busy" @click="seen">这题我见过，跳过</button>
          </div>
        </form>
        <section v-else-if="view.attempt && view.reveal" class="coach-result" aria-live="polite">
          <h3>{{ outcomes[view.attempt.outcome] ?? '首答已保存' }}</h3>
          <p>你的首答：{{ view.attempt.count }} 本<span v-if="view.attempt.count">，第 {{ view.attempt.left }} 至 {{ view.attempt.right }} 本</span>。</p>
          <p>可读 {{ view.reveal.count }} 本。{{ view.reveal.explanation }}</p>
          <p v-if="!view.reveal.sourceStillConfirmed">原错因已撤回；首答事实保留，不再作为该错因的迁移证据。</p>
          <p class="fineprint">这是手算首答，不是代码 AC。系统只能记录站内行为和你的自报，不能验证站外帮助。</p>
          <a class="text-button" href="https://codeforces.com/problemset/problem/279/B" target="_blank" rel="noopener noreferrer">查看原题 ↗</a>
        </section>
      </template>
      <p v-else-if="!error" role="status">正在读取……</p>
      <section v-if="history.length && view && ['none', 'committed', 'skipped', 'seen'].includes(view.status)" class="coach-result">
        <h2>错因证据</h2>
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

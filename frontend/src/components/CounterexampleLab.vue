<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api'

const props = defineProps<{ taskId: string }>()
const emit = defineEmits<{ retest: [] }>()
interface Check {
  status: 'match' | 'unattributed' | 'compatible'
  expected: number[]; actual: number[]; witnessNumbers: number[]; contrastNumbers: number[]
}
interface Card {
  version: string; inputs: { number: number; input: string }[]; ordering: 'history' | 'fixed'
  check?: Check; hypothesis?: string; confirmedAt?: number; canQueue: boolean
}
const path = '/transfer/probes/' + encodeURIComponent(props.taskId)
const card = ref<Card>()
const ready = ref(false)
const busy = ref(false)
const error = ref('')
const outputs = ref<Record<number, string | number>>({})
const inspected = ref(false)

async function run(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await action() }
  catch (e) { error.value = e instanceof Error ? e.message : '操作未完成' }
  finally { busy.value = false }
}
function load() {
  return run(async () => {
    const value = await api<Card | null>(path)
    card.value = value?.version ? value : undefined
    ready.value = true
  })
}
onMounted(load)
function open() { return run(async () => { card.value = await api<Card>(path + '/open', 'POST', {}) }) }
function compare() {
  return run(async () => {
    const values = card.value?.inputs.map(item => String(outputs.value[item.number] ?? '').trim()) ?? []
    if (values.some(v => !/^\d{1,7}$/.test(v))) { error.value = '每组请填写一个非负整数。'; return }
    card.value = await api<Card>(path + '/check', 'POST', { actual: values.map(Number) })
  })
}
function confirm(confirmed: boolean) {
  return run(async () => {
    card.value = await api<Card>(path + '/confirm', 'POST', { confirmed })
    inspected.value = false
  })
}
function queue() {
  return run(async () => {
    await api('/transfer/retest/queue/' + encodeURIComponent(props.taskId), 'POST', {})
    emit('retest')
  })
}
</script>

<template>
  <details class="panel evidence-panel">
    <summary><strong>反例实验室</strong><small>用具体输入核对代码行为</small></summary>
    <div class="evidence-body">
      <p>这组测试专为当前题准备。把输入交给你的程序，再填运行输出。系统只核对数字，不读取、上传或运行你的代码。</p>
      <p v-if="error" role="alert" class="practice-alert">{{ error }}</p>
      <button v-if="!ready && !busy" type="button" class="button secondary" @click="load">重试读取</button>
      <button v-if="ready && !card" type="button" class="button secondary" :disabled="busy" @click="open">打开反例测试</button>
      <template v-if="card">
        <p class="fineprint">{{ card.ordering === 'history' ? '按照以前已确认的错因调整顺序；题组不变。' : '没有可用的已确认历史，按固定顺序展示。' }}</p>
        <form class="evidence-form" @submit.prevent="compare">
          <div class="evidence-grid">
            <div v-for="item in card.inputs" :key="item.number" class="evidence-case">
              <strong>输入 {{ item.number }}</strong>
              <pre>{{ item.input }}</pre>
              <template v-if="card.check">
                <span>期望 {{ card.check.expected[item.number - 1] }} · 你填的 {{ card.check.actual[item.number - 1] }}</span>
                <small v-if="card.check.witnessNumbers.includes(item.number)">已发现输出差异</small>
              </template>
              <label v-else>程序输出<input v-model="outputs[item.number]" type="text" inputmode="numeric" maxlength="7" required /></label>
            </div>
          </div>
          <button v-if="!card.check" class="button primary" type="submit" :disabled="busy">比较并保存这组输出</button>
        </form>
        <section v-if="card.check" class="coach-result" aria-live="polite">
          <h3>{{ card.check.status === 'match' ? '这组输入未发现差异' : '发现可重跑的输出差异' }}</h3>
          <p v-if="card.check.witnessNumbers.length">按展示顺序，第 {{ card.check.witnessNumbers[0] }} 组首次不一致。</p>
          <p v-if="card.check.contrastNumbers.length">保留区分能力的最小对照组：{{ card.check.contrastNumbers.join('、') }}。这里只区分内置的几种已知行为，不证明源码原因。</p>
          <p v-if="card.hypothesis">与内置行为吻合：{{ card.hypothesis }}。</p>
          <p v-else-if="card.check.status === 'unattributed'">当前模型不能唯一归因，保留反例，不写入错因记忆。</p>
          <p v-else>仅表示这批输入一致，不代表程序通过评测。</p>
          <template v-if="card.hypothesis">
            <template v-if="!card.confirmedAt">
              <label class="evidence-choice"><input v-model="inspected" type="checkbox" />我检查过自己的实现，确认这是实际错因。</label>
              <button class="button secondary" type="button" :disabled="busy || !inspected" @click="confirm(true)">确认并记住</button>
            </template>
            <template v-else>
              <p>已确认。原始输出和确认状态分别保留。</p>
              <button v-if="card.canQueue" class="button primary" type="button" :disabled="busy" @click="queue">安排跨题复测</button>
              <button class="text-button" type="button" :disabled="busy" @click="confirm(false)">撤回错因</button>
            </template>
          </template>
        </section>
      </template>
    </div>
  </details>
</template>

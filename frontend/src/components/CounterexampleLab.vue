<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { api } from '../api'

const props = defineProps<{ taskId: string; username: string; lab?: boolean }>()
const emit = defineEmits<{ diagnosed: []; practice: [taskId: string] }>()
interface Check {
  status: 'match' | 'unattributed' | 'compatible'
  expected: number[]; actual: number[]; witnessNumbers: number[]; contrastNumbers: number[]
}
interface Card {
  version: string; inputs: { number: number; input: string }[]; ordering: 'history' | 'fixed'
  batchInput?: string; queryBudgets: number[]
  check?: Check; hypothesis?: string; confirmedAt?: number
  repair?: { actual: number[]; differences: number[]; checkedAt: number }
}
const path = '/counterexamples/probes/' + encodeURIComponent(props.taskId)
const history = ref<{ taskId: string; cause?: string; state: string; createdAt: number }[]>()
function loadHistory(event: Event) {
  if (!(event.currentTarget as HTMLDetailsElement).open || history.value) return
  void run(async () => { history.value = await api<typeof history.value>('/counterexamples/history') })
}
const localKey = 'xunlian:probe-output:' + encodeURIComponent(props.username) + ':' + encodeURIComponent(props.taskId)
const card = ref<Card>()
const ready = ref(false)
const busy = ref(false)
const error = ref('')
const message = ref('')
const bulk = ref('')
const legacy = ref<Record<number, string | number>>({})
const repairing = ref(false)
const input = ref<HTMLTextAreaElement>()
const output = ref<HTMLTextAreaElement>()
const opened = ref(!!props.lab)
const first = computed(() => card.value?.check?.witnessNumbers[0])
const expectedCount = computed(() => card.value?.queryBudgets.length ?? 0)
function forgetDraft() { try { localStorage.removeItem(localKey) } catch { /* optional browser storage */ } }
watch(bulk, value => {
  try {
    if (value.length <= 512 && /^[0-9+\-\s]*$/.test(value) && value.trim() && !repairing.value)
      localStorage.setItem(localKey, value)
    else if (!value.trim()) localStorage.removeItem(localKey)
  } catch { /* optional browser storage */ }
}, { flush: 'sync' })

async function run(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true; error.value = ''; message.value = ''
  try { await action() }
  catch (e) { error.value = e instanceof Error ? e.message : '操作未完成' }
  finally { busy.value = false }
}
function load() {
  return run(async () => {
    const value = await api<Card | null>(path)
    card.value = value?.version ? value : undefined
    if (!card.value && props.lab) card.value = await api<Card>(path + '/open', 'POST', {})
    if (card.value?.batchInput && !card.value.check) {
      try { bulk.value = localStorage.getItem(localKey) ?? '' } catch { /* optional browser storage */ }
    }
    if (card.value?.check) forgetDraft()
    ready.value = true
  })
}
onMounted(load)
function open() { return run(async () => { card.value = await api<Card>(path + '/open', 'POST', {}) }) }
async function copy() {
  try {
    await navigator.clipboard.writeText(card.value?.batchInput ?? '')
    message.value = '已复制整份测试输入'
    await nextTick()
    output.value?.focus()
  } catch {
    input.value?.focus(); input.value?.select()
    message.value = '已选中输入，请按 Ctrl+C 复制'
  }
}
function compare() {
  return run(async () => {
    let data: { output: string } | { actual: number[] }
    if (card.value?.batchInput || repairing.value) {
      const words = bulk.value.trim() ? bulk.value.trim().split(/\s+/) : []
      if (words.length !== expectedCount.value) {
        error.value = '应有 ' + expectedCount.value + ' 个整数，收到 ' + words.length + ' 个'
        return
      }
      const invalid = words.findIndex(w => !/^[+-]?\d{1,10}$/.test(w))
      if (invalid !== -1) {
        error.value = '第 ' + (invalid + 1) + ' 项不是整数；请去掉提示和调试日志'
        return
      }
      data = { output: bulk.value }
    } else {
      const values = card.value?.inputs.map(item => String(legacy.value[item.number] ?? '').trim()) ?? []
      if (values.some(v => !/^[+-]?\d{1,10}$/.test(v))) { error.value = '每组请填写一个整数。'; return }
      data = { actual: values.map(Number) }
    }
    card.value = await api<Card>(path + (repairing.value ? '/repair' : '/check'), 'POST', data)
    emit('diagnosed')
    repairing.value = false
    forgetDraft()
    bulk.value = ''
  })
}
async function startRepair() {
  repairing.value = true
  bulk.value = ''
  await nextTick()
  output.value?.focus()
}
function confirm(confirmed: boolean) {
  return run(async () => {
    card.value = await api<Card>(path + '/confirm', 'POST', { confirmed })
    emit('diagnosed')
  })
}
</script>

<template>
  <details class="panel evidence-panel" :open="opened" @toggle="opened = ($event.currentTarget as HTMLDetailsElement).open">
    <summary><strong>检查程序输出</strong><small>用本题的反例排查 WA</small></summary>
    <div class="evidence-body">
      <p class="fineprint">在你自己的环境里跑 C++，把输出贴回来。这里用内置参考答案核对，不运行你的代码。</p>
      <p v-if="error" role="alert" class="practice-alert">{{ error }}</p>
      <p v-if="message" role="status" class="fineprint">{{ message }}</p>
      <p v-if="!ready && busy" role="status">正在准备测试……</p>
      <button v-if="!ready && !busy" type="button" class="button secondary" @click="load">重试读取</button>
      <button v-if="ready && !card" type="button" class="button secondary" :disabled="busy" @click="open">准备测试</button>
      <template v-if="card">
        <div v-if="card.batchInput && (!card.check || repairing)" class="evidence-grid evidence-io">
          <div class="evidence-case">
            <label>测试输入<textarea ref="input" :value="card.batchInput" rows="9" readonly spellcheck="false" /></label>
            <button class="button secondary" type="button" @click="copy">复制测试输入</button>
          </div>
          <form class="evidence-form" @submit.prevent="compare">
            <label>{{ repairing ? '修改后程序输出' : '程序输出' }}<textarea ref="output" v-model="bulk" rows="5" maxlength="512" spellcheck="false" :disabled="busy" placeholder="直接粘贴终端输出" required /></label>
            <small>把输入交给你的程序运行一次。粘贴 {{ expectedCount }} 个整数，空格或换行均可。不会上传源码。</small>
            <div class="practice-actions">
              <button class="button primary" type="submit" :disabled="busy || !bulk.trim()">{{ repairing ? '核对修复结果' : '核对输出' }}</button>
              <button v-if="repairing" class="text-button" type="button" :disabled="busy" @click="repairing = false; bulk = ''">取消</button>
            </div>
          </form>
        </div>
        <form v-if="!card.batchInput && (!card.check || repairing)" class="evidence-form" @submit.prevent="compare">
          <small>这次练习已使用旧版测试，继续保留原输入和顺序。</small>
          <div class="evidence-grid">
            <div v-for="item in card.inputs" :key="item.number" class="evidence-case">
              <strong>输入 {{ item.number }}</strong><pre>{{ item.input }}</pre>
              <label v-if="!repairing">程序输出<input v-model="legacy[item.number]" type="text" inputmode="numeric" maxlength="11" required /></label>
            </div>
          </div>
          <label v-if="repairing">修改后程序输出<textarea ref="output" v-model="bulk" maxlength="512" required /></label>
          <button class="button primary" type="submit" :disabled="busy">{{ repairing ? '核对修复结果' : '核对输出' }}</button>
        </form>
        <section v-if="card.check" class="coach-result" aria-live="polite">
          <h3>{{ first ? '发现输出差异' : '这份输入的所有输出一致' }}</h3>
          <p v-if="first">第 {{ first }} 项（预算 {{ card.queryBudgets[first-1] }}）：预期 {{ card.check.expected[first-1] }}，你的输出 {{ card.check.actual[first-1] }}。</p>
          <p v-if="card.hypothesis">可能的错因：{{ card.hypothesis }}。请先看自己的实现。</p>
          <p v-else-if="first">暂不能归因，原始差异已保留。</p>
          <p v-else>只覆盖这份输入，不等于原站通过。</p>
          <p v-if="card.repair">{{ card.repair.differences.length ? '修改后仍有 ' + card.repair.differences.length + ' 项不一致。' : '修改后这份输入的输出全部一致。' }} 原始反例仍保留。</p>
          <div v-if="first && !repairing" class="practice-actions">
            <button class="button secondary" type="button" :disabled="busy" @click="startRepair">修好后再核对</button>
          </div>
          <template v-if="card.hypothesis && !card.confirmedAt">
            <button class="text-button" type="button" :disabled="busy" @click="confirm(true)">我已核对代码，确认并记住</button>
          </template>
          <p v-else-if="card.confirmedAt">错因已确认。 <button class="text-button" type="button" :disabled="busy" @click="confirm(false)">撤回</button></p>
          <details>
            <summary>全部结果与对照依据</summary>
            <p class="fineprint">{{ card.ordering === 'history' ? '按历史错因排序' : '按固定顺序展示' }} · 原始输出</p>
            <ol>
              <li v-for="(value, index) in card.check.expected" :key="index">
                预算 {{ card.queryBudgets[index] }}：预期 {{ value }} / 你的输出 {{ card.check.actual[index] }}
                <strong v-if="card.check.contrastNumbers.includes(index + 1)">（最小对照组）</strong>
              </li>
            </ol>
            <p class="fineprint">对照组只区分系统内置的几种行为，不证明源码原因。</p>
          </details>
        </section>
      </template>
      <details @toggle="loadHistory">
        <summary>以前的反例记录</summary>
        <p v-if="history && !history.some(row => row.taskId !== taskId)" class="fineprint">暂无其他记录。</p>
        <ul v-else-if="history">
          <li v-for="row in history.filter(item => item.taskId !== taskId)" :key="row.taskId">
            <button class="text-button" type="button" @click="emit('practice', row.taskId)">
              {{ new Date(row.createdAt).toLocaleDateString() }} · {{ row.cause || (row.state === 'match' ? '未发现输出差异' : '错因未确认') }}
            </button>
          </li>
        </ul>
      </details>
    </div>
  </details>
</template>

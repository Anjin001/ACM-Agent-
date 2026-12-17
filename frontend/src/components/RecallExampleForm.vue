<script setup lang="ts">
import { ref } from 'vue'
import { api } from '../api'
import type { ExampleSeed, RecallDeck, RecallExample } from '../types'

const props = defineProps<{
  memoryId: string
  feedbackId: string
  code: string
  example?: RecallExample | null
  seed?: ExampleSeed
  busy?: boolean
  retired?: boolean
}>()
const emit = defineEmits<{ updated: [deck: RecallDeck]; close: [] }>()
const question = ref('')
const input = ref(props.seed?.input || '')
const expected = ref(props.seed?.expected || '')
const reason = ref('')
const rows = (value: string) => Math.max(3, Math.min(9, value.trimEnd().split('\n').length))
const confirmed = ref(false)
const removing = ref(false)
const sending = ref(false)
const error = ref('')

async function commit(remove = false) {
  if (sending.value || props.busy || (remove ? !props.example || !removing.value : props.retired || !confirmed.value)) return
  sending.value = true
  error.value = ''
  try {
    const url = '/memory/recall/examples'
    const deck = remove ? await api<RecallDeck>(url + '/' + props.example!.id, 'DELETE')
      : await api<RecallDeck>(url, 'POST', {
          key: props.memoryId, feedbackId: props.feedbackId, replaceId: props.example?.id || '',
          question: question.value, input: input.value, expected: expected.value,
          reason: reason.value, confirmed: confirmed.value,
        })
    emit('updated', deck)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '保存失败，请刷新后重试'
  } finally {
    sending.value = false
  }
}
</script>

<template>
  <form class="example-form" @submit.prevent="commit()">
    <strong>{{ code }} · {{ retired ? '已完成两次换题核对' : example ? '更换我的反例' : '存一个反例，明天再答' }}</strong>
    <p v-if="retired">回想已停止。你可以保留或移除这组反例，复盘和换题进度不受影响。</p>
    <p v-else>只保存小样例，不填源码或密钥。次日起先盲写输出，再和知识点变式交替练习。不会发给模型。</p>
    <p v-if="seed" class="source">已带入{{ seed.source }}，请先自己核对。输出比较忽略空白差异，不适合浮点近似和多解题。</p>
    <p v-if="example" class="source">当前是 {{ example.createdOn }} 的 {{ example.code }} 反例。{{ retired ? "移除" : "更换或移除" }}将清除这组反例的首答记录。</p>
    <template v-if="!retired">
      <label>一句话题意
        <input v-model.trim="question" required maxlength="180" placeholder="例如，统计数组中小于等于每个查询值的元素个数" />
      </label>
      <div class="io">
        <label>最小输入
          <textarea v-model="input" required :rows="rows(input)" maxlength="350" placeholder="贴入一组合法的小数据" />
        </label>
        <label>预期输出
          <textarea v-model="expected" required :rows="rows(expected)" maxlength="250" placeholder="先手算，次日核对" />
        </label>
      </div>
      <label>这组数据为什么容易错
        <input v-model.trim="reason" required maxlength="250" placeholder="例如，右边界必须越过最后一个相等元素" />
      </label>
      <label class="confirm"><input v-model="confirmed" type="checkbox" required />我已核对输入合法、输出唯一且正确，按空白分隔逐项比较。</label>
    </template>
    <p v-if="error" role="alert">{{ error }}</p>
    <div class="case-actions">
      <button v-if="!retired" class="button primary" type="submit" :disabled="busy || sending || !confirmed || input.length > 350 || expected.length > 250">{{ example ? '替换反例' : '存入明日回想' }}</button>
      <button type="button" class="text-button" :disabled="sending" @click="emit('close')">取消</button>
      <button v-if="example && !removing" type="button" class="text-button" @click="removing = true">移除旧反例</button>
      <button v-if="removing" type="button" class="text-button remove" :disabled="busy || sending" @click="commit(true)">确认移除反例和相关首答</button>
    </div>
    <p v-if="input.length > 350 || expected.length > 250" role="alert">请先缩小反例，输入最多 350 字，输出最多 250 字。</p>
  </form>
</template>

<style scoped>
.example-form { scroll-margin:80px 0; display:grid; gap:10px; background:var(--surface-subtle); border-radius:12px; padding:16px; color:var(--ink); margin:12px 0; min-width:0; }
.example-form > strong { font-size:15px; }
.example-form p { font-size:13px; color:var(--muted); margin:0; line-height:1.6; }
.example-form label { display:grid; gap:5px; font-size:13.5px; font-weight:600; min-width:0; }
.example-form input:not([type=checkbox]), .example-form textarea { background:var(--surface); border:1px solid var(--border-strong); border-radius:9px; width:100%; min-width:0; padding:10px; color:var(--ink); font-size:14px; font-weight:400; }
.example-form textarea { resize:vertical; font-family:ui-monospace, monospace; }
.io { display:grid; grid-template-columns:1fr 1fr; gap:12px; min-width:0; }
.example-form .confirm,.case-actions { display:flex; gap:8px; align-items:center; }
.example-form .confirm { font-weight:450; }
.confirm input { width:16px; height:16px; flex-shrink:0; }
.case-actions { flex-wrap:wrap; }
.example-form [role=alert], .example-form .remove { color:color-mix(in srgb, #ea5750 75%,var(--ink)); }
.example-form .source { color:var(--ink-soft); }
@media (max-width:550px) { .io { grid-template-columns:minmax(0,1fr); } }
</style>

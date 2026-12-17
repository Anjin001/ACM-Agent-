<script setup lang="ts">
import { computed } from 'vue'
import type { RecallResult } from '../types'

const props = defineProps<{ result: RecallResult }>()
const tokens = (text: string) => text.trim().split(/\s+/u)
const rows = computed(() => {
  const given = tokens(props.result.picked)
  const expected = tokens(props.result.answer)
  return Array.from({ length: Math.max(given.length, expected.length) }, (_, i) => ({
    index: i + 1, given: given[i], expected: expected[i], mismatch: given[i] !== expected[i],
  }))
})
const differences = computed(() => rows.value.filter(row => row.mismatch))
const caption = computed(() => {
  const positions = differences.value.slice(0, 6).map(row => row.index).join('、')
  if (!positions) return '共 ' + rows.value.length + ' 项，输出全部一致'
  if (differences.value.length > 6) return '有 ' + differences.value.length + ' 项不同，第一处在第 ' + differences.value[0].index + ' 项'
  return '第 ' + positions + ' 项不同'
})
</script>

<template>
  <div class="comparison">
    <div class="comparison-head">
      <strong>{{ caption }}</strong>
      <span>按空白分隔逐项核对</span>
    </div>
    <div class="scroll" tabindex="0" role="region" aria-label="输出逐项对照">
      <table>
        <thead><tr><th scope="col">序号</th><th scope="col">你的输出</th><th scope="col">核实的预期</th></tr></thead>
        <tbody>
          <tr v-for="row in rows" :key="row.index" :class="{ mismatch: row.mismatch }">
            <th scope="row">{{ row.index }}<span v-if="row.mismatch" aria-label="不一致"> ×</span></th>
            <td>{{ row.given ?? '缺少' }}</td><td>{{ row.expected ?? '多出' }}</td>
          </tr>
        </tbody>
      </table>
    </div>
    <details><summary>查看原始输入</summary><pre>{{ result.input }}</pre></details>
  </div>
</template>

<style scoped>
.comparison { font-size: 13px; min-width: 0; }
.comparison-head { display:flex; justify-content:space-between; gap:6px; flex-wrap:wrap; margin: 6px 0; }
.comparison-head span, summary { color:var(--muted); }
.scroll { border:1px solid var(--border); border-radius:9px; max-height:218px; overflow:auto; }
table { table-layout:fixed; width:100%; min-width:0; border-collapse: collapse; }
th, td { padding:5px 10px; overflow-wrap:anywhere; text-align:left; white-space:normal; line-height:1.45; }
tr > th:first-child { width:64px; }
thead { position:sticky; top:0; background:var(--surface-subtle); color:var(--ink-soft); }
tbody { font: 14px/1.45 ui-monospace,monospace; }
tbody tr { border-top:1px solid var(--border); }
tbody th { color:var(--muted); font-size:12px; font-weight:500; }
tr.mismatch { background:color-mix(in srgb,#ed9820 10%,transparent); font-weight:700; }
tr.mismatch th, tr.mismatch td:nth-child(2) { color:color-mix(in srgb,#e5701a 64%,var(--ink)); }
tr.mismatch td:last-child { color:color-mix(in srgb,#0d9b8b 65%,var(--ink)); }
summary { padding-top:6px; cursor:pointer; }
pre { margin:6px 0; padding:8px; border-radius:8px; max-height:180px; overflow:auto; white-space:pre-wrap; background:var(--surface-subtle); }
</style>

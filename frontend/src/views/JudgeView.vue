<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import {
  AlertTriangle,
  Bug,
  CheckCircle2,
  Cpu,
  History,
  Lightbulb,
  LoaderCircle,
  Play,
  Plus,
  Sparkles,
  Terminal,
  Trash2,
} from 'lucide-vue-next'
import { api } from '../api'
import { useCoachStore } from '../stores/coach'
import type {
  JudgeCaseInput,
  JudgeHistoryEntry,
  JudgeRunResult,
  JudgeStatus,
  StressResult,
} from '../types'

const store = useCoachStore()
const route = useRoute()

const mode = ref<'run' | 'stress'>('run')
const status = ref<JudgeStatus | null>(null)
const statusError = ref('')
const history = ref<JudgeHistoryEntry[]>([])
const running = ref(false)
const problemId = ref(typeof route.query.problemId === 'string' ? route.query.problemId : '')
const taskId = ref(typeof route.query.taskId === 'string' ? route.query.taskId : '')

const code = ref(`#include <iostream>
#include <vector>
#include <algorithm>
using namespace std;

int main() {
    ios::sync_with_stdio(false);
    cin.tie(nullptr);
    int n;
    if (!(cin >> n)) return 0;
    long long sum = 0;
    for (int i = 0; i < n; i++) {
        long long x;
        cin >> x;
        sum += x;
    }
    cout << sum << '\\n';
    return 0;
}
`)
const timeLimitMs = ref(2000)
const cases = ref<JudgeCaseInput[]>([
  { input: '4\n1 2 3 4\n', expectedOutput: '10' },
  { input: '3\n1000000000 1000000000 1000000000\n', expectedOutput: '3000000000' },
])
const runResult = ref<JudgeRunResult | null>(null)

const bruteCode = ref(`#include <iostream>
#include <vector>
using namespace std;
int main() {
    int n, target;
    cin >> n >> target;
    vector<int> a(n);
    for (int &x : a) cin >> x;
    for (int x : a) {
        if (x == target) { cout << "YES\\n"; return 0; }
    }
    cout << "NO\\n";
    return 0;
}
`)

const fastCode = ref(`#include <iostream>
#include <vector>
using namespace std;
int main() {
    int n, target;
    cin >> n >> target;
    vector<int> a(n);
    for (int &x : a) cin >> x;
    int l = 0, r = n - 1;
    // 经典边界 Bug：l < r 会漏掉单元素或最后一个位置
    while (l < r) {
        int mid = l + (r - l) / 2;
        if (a[mid] == target) { cout << "YES\\n"; return 0; }
        if (a[mid] < target) l = mid + 1;
        else r = mid - 1;
    }
    cout << "NO\\n";
    return 0;
}
`)

const generatorCode = ref(`#include <iostream>
#include <vector>
#include <algorithm>
#include <random>
using namespace std;
int main() {
    long long seed = 1;
    cin >> seed;
    mt19937 rng(static_cast<unsigned>(seed * 998244353ULL + 17));
    int n = rng() % 8 + 1;
    vector<int> a(n);
    for (int i = 0; i < n; i++) a[i] = rng() % 15;
    sort(a.begin(), a.end());
    int target = (rng() % 2 == 0) ? a[rng() % n] : (rng() % 15);
    cout << n << ' ' << target << '\\n';
    for (int i = 0; i < n; i++) cout << a[i] << (i + 1 == n ? '\\n' : ' ');
    return 0;
}
`)

const rounds = ref(50)
const stressTimeLimitMs = ref(1500)
const stressResult = ref<StressResult | null>(null)

async function loadStatus() {
  try {
    status.value = await api<JudgeStatus>('/judge/status')
    history.value = await api<JudgeHistoryEntry[]>('/judge/history')
    statusError.value = ''
  } catch (err) {
    statusError.value = err instanceof Error ? err.message : '无法获取本地判题环境状态'
  }
}

function addCase() {
  if (cases.value.length >= 20) return
  cases.value.push({ input: '', expectedOutput: '' })
}

function removeCase(index: number) {
  if (cases.value.length <= 1) return
  cases.value.splice(index, 1)
}

async function runCode() {
  if (running.value) return
  running.value = true
  runResult.value = null
  try {
    runResult.value = await api<JudgeRunResult>('/judge/run', 'POST', {
      code: code.value,
      language: 'cpp17',
      problemId: problemId.value || null,
      taskId: taskId.value || null,
      timeLimitMs: timeLimitMs.value,
      cases: cases.value,
    })
    history.value = await api<JudgeHistoryEntry[]>('/judge/history')
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '判题运行失败', true)
  } finally {
    running.value = false
  }
}

async function runStress() {
  if (running.value) return
  running.value = true
  stressResult.value = null
  try {
    stressResult.value = await api<StressResult>('/judge/stress', 'POST', {
      bruteCode: bruteCode.value,
      fastCode: fastCode.value,
      generatorCode: generatorCode.value,
      problemId: problemId.value || null,
      rounds: rounds.value,
      timeLimitMs: stressTimeLimitMs.value,
    })
    history.value = await api<JudgeHistoryEntry[]>('/judge/history')
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '对拍运行失败', true)
  } finally {
    running.value = false
  }
}

function askAgentAboutStress() {
  if (!stressResult.value?.failingInput) return
  store.openAgent(
    `我对拍定位到一组反例，输入是：\n${stressResult.value.failingInput}\n暴力输出：${stressResult.value.bruteOutput}\n我的正解输出：${stressResult.value.fastOutput}\n请帮我分析这类边界或逻辑问题该如何排查。`,
  )
}

onMounted(() => {
  void loadStatus()
})
</script>

<template>
  <div class="page-heading">
    <div>
      <h1>本地 C++17 判题与自动对拍。</h1>
      <p>直接调用本机编译器运行自定义样例，或用暴力解 + 正解 + 随机数据生成器自动定位第一组反例。</p>
    </div>
    <div class="heading-actions">
      <button
        v-if="problemId"
        class="button outline"
        @click="store.openHints(problemId)"
      >
        <Lightbulb :size="15" />打开本题分级提示
      </button>
      <div class="mode-switch">
        <button :class="{ active: mode === 'run' }" @click="mode = 'run'">
          <Terminal :size="15" />样例运行
        </button>
        <button :class="{ active: mode === 'stress' }" @click="mode = 'stress'">
          <Bug :size="15" />三程序对拍
        </button>
      </div>
    </div>
  </div>

  <div v-if="statusError" class="notice error">{{ statusError }}</div>
  <div v-else-if="status" class="compiler-bar">
    <span class="compiler-dot" :class="{ ok: status.available }" />
    <Cpu :size="15" />
    <strong v-if="status.available">本地编译器就绪：{{ status.version }}</strong>
    <strong v-else>未检测到本机 g++ / clang++，请安装 MinGW 或 GCC 后重试</strong>
    <span class="mono bar-meta">{{ status.standard }} · 仅限本机 127.0.0.1 执行 · 超时强杀并清理临时产物</span>
  </div>

  <div v-if="mode === 'run'" class="judge-grid">
    <section class="editor-shell">
      <div class="editor-head">
        <div class="editor-title">
          <Terminal :size="15" />
          <span class="mono">solution.cpp</span>
          <input
            v-model.trim="problemId"
            class="inline-prob-input mono"
            placeholder="关联题号（选填，如 CF-706-B）"
          />
        </div>
        <div class="editor-controls">
          <label class="tl-label">
            时限
            <input v-model.number="timeLimitMs" type="number" min="200" max="5000" step="100" />
            ms
          </label>
          <button
            class="button primary"
            :disabled="running || !status?.available"
            @click="runCode"
          >
            <LoaderCircle v-if="running" :size="15" class="spinning" />
            <Play v-else :size="15" />
            {{ running ? '编译运行中…' : '编译并运行' }}
          </button>
        </div>
      </div>
      <textarea v-model="code" class="code-textarea mono" spellcheck="false" rows="19" />
    </section>

    <div class="cases-column">
      <section class="panel">
        <div class="panel-heading">
          <h2>测试样例（{{ cases.length }}）</h2>
          <button class="text-button" @click="addCase"><Plus :size="15" />添加样例</button>
        </div>
        <div class="case-cards">
          <div v-for="(item, idx) in cases" :key="idx" class="case-card">
            <div class="case-card-head">
              <strong class="mono">Case #{{ idx + 1 }}</strong>
              <button
                v-if="cases.length > 1"
                class="icon-button"
                aria-label="删除样例"
                @click="removeCase(idx)"
              >
                <Trash2 :size="14" />
              </button>
            </div>
            <div class="case-io-grid">
              <label>
                <span>标准输入 (stdin)</span>
                <textarea v-model="item.input" class="mono small-io" rows="3" spellcheck="false" />
              </label>
              <label>
                <span>期望输出（留空则仅运行）</span>
                <textarea v-model="item.expectedOutput" class="mono small-io" rows="3" spellcheck="false" />
              </label>
            </div>
          </div>
        </div>
      </section>

      <section v-if="runResult" class="panel result-panel">
        <div class="panel-heading">
          <h2>
            判题结果
            <span class="verdict-pill" :class="runResult.verdict">{{ runResult.verdict }}</span>
          </h2>
          <span class="mono muted">
            通过 {{ runResult.passedCount }}/{{ runResult.totalCount }} · 最大耗时 {{ runResult.maxTimeMs }} ms
          </span>
        </div>
        <pre v-if="runResult.compileOutput" class="compile-log mono">{{ runResult.compileOutput }}</pre>
        <div v-if="runResult.cases.length" class="case-results">
          <article v-for="c in runResult.cases" :key="c.caseNumber" class="case-res-row">
            <div class="case-res-head">
              <span class="mono">#{{ c.caseNumber }}</span>
              <span class="verdict-pill" :class="c.verdict">{{ c.verdict }}</span>
              <span class="mono muted">{{ c.timeMs }} ms</span>
              <span v-if="c.message" class="res-msg">{{ c.message }}</span>
            </div>
            <div class="res-outputs">
              <div>
                <small>实际 stdout</small>
                <pre class="mono">{{ c.stdout || '(空)' }}</pre>
              </div>
              <div v-if="c.stderr">
                <small>stderr</small>
                <pre class="mono err-pre">{{ c.stderr }}</pre>
              </div>
            </div>
          </article>
        </div>
      </section>
    </div>
  </div>

  <div v-else class="stress-workspace">
    <div class="stress-toolbar panel">
      <div class="stress-info">
        <Bug :size="18" class="accent-cobalt" />
        <div>
          <strong>三程序随机对拍（暴力解 vs 正解 vs 生成器）</strong>
          <p>默认预置了一个经典的「二分 `l < r` 遗漏边界」演示案例，直接点击右侧按钮即可体验自动定位反例。</p>
        </div>
      </div>
      <div class="stress-controls">
        <label class="tl-label">
          轮数
          <input v-model.number="rounds" type="number" min="1" max="200" />
        </label>
        <label class="tl-label">
          单轮时限
          <input v-model.number="stressTimeLimitMs" type="number" min="200" max="5000" step="100" />
          ms
        </label>
        <button class="button primary" :disabled="running || !status?.available" @click="runStress">
          <LoaderCircle v-if="running" :size="15" class="spinning" />
          <Play v-else :size="15" />
          {{ running ? '正在对拍…' : '开始自动对拍' }}
        </button>
      </div>
    </div>

    <div class="stress-editors">
      <section class="editor-shell">
        <div class="editor-head"><span class="mono">brute.cpp · 暴力标准解</span></div>
        <textarea v-model="bruteCode" class="code-textarea mono" spellcheck="false" rows="15" />
      </section>
      <section class="editor-shell">
        <div class="editor-head"><span class="mono">fast.cpp · 待测正解</span></div>
        <textarea v-model="fastCode" class="code-textarea mono" spellcheck="false" rows="15" />
      </section>
      <section class="editor-shell">
        <div class="editor-head"><span class="mono">gen.cpp · 随机数据生成器</span></div>
        <textarea v-model="generatorCode" class="code-textarea mono" spellcheck="false" rows="15" />
      </section>
    </div>

    <section v-if="stressResult" class="panel stress-result">
      <div class="panel-heading">
        <h2>
          对拍结论
          <span class="verdict-pill" :class="stressResult.verdict">{{ stressResult.verdict }}</span>
        </h2>
        <span class="mono muted">
          已执行 {{ stressResult.roundsCompleted }} / {{ stressResult.totalRounds }} 轮
        </span>
      </div>

      <pre v-if="stressResult.compileOutput" class="compile-log mono">
[{{ stressResult.failedProgram }} 编译失败]
{{ stressResult.compileOutput }}
      </pre>

      <div v-if="stressResult.failingInput" class="counterexample-grid">
        <div class="ce-box">
          <h3><AlertTriangle :size="15" />第 {{ stressResult.roundsCompleted }} 轮反例输入</h3>
          <pre class="mono">{{ stressResult.failingInput }}</pre>
        </div>
        <div class="ce-box ok-box">
          <h3><CheckCircle2 :size="15" />暴力解输出 ({{ stressResult.bruteTimeMs }} ms)</h3>
          <pre class="mono">{{ stressResult.bruteOutput }}</pre>
        </div>
        <div class="ce-box bad-box">
          <h3><Bug :size="15" />待测正解输出 ({{ stressResult.fastTimeMs }} ms)</h3>
          <pre class="mono">{{ stressResult.fastOutput }}</pre>
        </div>
      </div>

      <div v-if="stressResult.diagnosis" class="diagnosis-card">
        <div class="diag-head">
          <strong>
            <Sparkles :size="15" />
            {{ stressResult.engine === 'model' ? 'AI 归因分析' : '静态 + 反例自动归因' }}
          </strong>
          <button v-if="stressResult.failingInput" class="text-button" @click="askAgentAboutStress">
            让 AI 教练继续追问这道反例
          </button>
        </div>
        <p>{{ stressResult.diagnosis }}</p>
      </div>
    </section>
  </div>

  <section v-if="history.length" class="panel history-panel">
    <div class="panel-heading">
      <h2><History :size="16" class="inline-icon" />最近判题与对拍记录</h2>
      <span class="muted small-text">仅保存摘要与结论</span>
    </div>
    <div class="history-list">
      <div v-for="item in history" :key="item.id" class="history-row">
        <span class="verdict-pill" :class="item.verdict">{{ item.verdict }}</span>
        <span class="quiet-badge">{{ item.mode === 'stress' ? '对拍' : '样例' }}</span>
        <strong v-if="item.problemId" class="mono">{{ item.problemId }}</strong>
        <span class="history-summary">{{ item.summary }}</span>
        <span class="mono muted">{{ item.elapsedMs }} ms</span>
        <time class="muted small-text">{{ store.formatDate(item.createdAt) }}</time>
      </div>
    </div>
  </section>
</template>

<style scoped>
.mode-switch {
  display: inline-flex;
  background: #e9eef7;
  padding: 3px;
  border-radius: 10px;
}
.mode-switch button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 14px;
  border-radius: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-muted);
}
.mode-switch button.active {
  background: #fff;
  color: var(--cobalt);
  box-shadow: 0 1px 3px rgba(16, 23, 38, 0.08);
}
.compiler-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 11px 16px;
  margin-bottom: 18px;
  border-radius: 10px;
  background: #fff;
  border: 1px solid var(--line);
  font-size: 13px;
}
.compiler-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #c93b2b;
}
.compiler-dot.ok {
  background: #0d8a52;
}
.bar-meta {
  margin-left: auto;
  font-size: 12px;
  color: var(--ink-muted);
}
.judge-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.25fr) minmax(0, 1fr);
  gap: 18px;
  align-items: start;
}
.editor-shell {
  border-radius: 12px;
  overflow: hidden;
  background: var(--editor-bg);
  border: 1px solid #24314a;
}
.editor-head {
  padding: 10px 14px;
  background: var(--editor-surface);
  color: var(--editor-ink);
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 13px;
}
.editor-title {
  display: flex;
  align-items: center;
  gap: 8px;
}
.inline-prob-input {
  width: 210px;
  padding: 5px 9px;
  font-size: 12px;
  background: #101726;
  color: #e5edf9;
  border-color: #2f3f5f;
}
.editor-controls,
.stress-controls {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.tl-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
}
.tl-label input {
  width: 78px;
  padding: 5px 8px;
  font-size: 12.5px;
}
.editor-head .tl-label input {
  background: #101726;
  color: #e5edf9;
  border-color: #2f3f5f;
}
.code-textarea {
  width: 100%;
  background: var(--editor-bg);
  color: var(--editor-ink);
  border: 0;
  border-radius: 0;
  padding: 14px 16px;
  font-size: 13px;
  line-height: 1.6;
  resize: vertical;
}
.code-textarea:focus {
  box-shadow: none;
}
.cases-column {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.case-cards {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.case-card {
  padding: 12px;
  border-radius: 9px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
}
.case-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}
.case-io-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
.case-io-grid label span {
  display: block;
  font-size: 11.5px;
  color: var(--ink-muted);
  margin-bottom: 4px;
}
.small-io {
  min-height: 64px;
  font-size: 12.5px;
  padding: 8px;
}
.compile-log {
  background: #101726;
  color: #ffb4a9;
  padding: 12px;
  border-radius: 8px;
  font-size: 12px;
  overflow-x: auto;
  white-space: pre-wrap;
}
.case-results {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.case-res-row {
  padding: 10px 12px;
  border-radius: 8px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
}
.case-res-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 6px;
}
.res-msg {
  font-size: 12.5px;
  color: var(--verdict-wa);
}
.res-outputs {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 8px;
}
.res-outputs pre {
  margin: 4px 0 0;
  padding: 8px;
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 6px;
  font-size: 12px;
  max-height: 120px;
  overflow: auto;
}
.err-pre {
  color: var(--verdict-wa);
}
.stress-workspace {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.stress-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}
.stress-info {
  display: flex;
  gap: 10px;
  align-items: flex-start;
}
.stress-info p {
  font-size: 12.5px;
  color: var(--ink-muted);
  margin-top: 3px;
}
.accent-cobalt {
  color: var(--cobalt);
  margin-top: 2px;
}
.stress-editors {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}
.counterexample-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}
.ce-box {
  padding: 12px;
  border-radius: 9px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
}
.ce-box.ok-box {
  border-color: #b7e4cc;
  background: #f3fbf7;
}
.ce-box.bad-box {
  border-color: #f3c2bc;
  background: #fef6f5;
}
.ce-box h3 {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  margin-bottom: 8px;
}
.ce-box pre {
  margin: 0;
  font-size: 12.5px;
  white-space: pre-wrap;
  max-height: 180px;
  overflow: auto;
}
.diagnosis-card {
  padding: 14px 16px;
  border-radius: 10px;
  background: var(--cobalt-soft);
  border: 1px solid #cddbff;
}
.diag-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  margin-bottom: 6px;
}
.diag-head strong {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--cobalt);
}
.diagnosis-card p {
  white-space: pre-wrap;
  line-height: 1.7;
}
.history-panel {
  margin-top: 18px;
}
.inline-icon {
  vertical-align: -2px;
  margin-right: 6px;
}
.history-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.history-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 9px 12px;
  border-radius: 8px;
  border: 1px solid var(--line);
  font-size: 13px;
}
.history-summary {
  flex: 1;
  min-width: 200px;
}
@media (max-width: 1120px) {
  .judge-grid,
  .stress-editors,
  .counterexample-grid {
    grid-template-columns: 1fr;
  }
}
</style>

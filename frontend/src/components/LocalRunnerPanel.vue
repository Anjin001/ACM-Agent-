<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'
import DiagnosisCard from './DiagnosisCard.vue'
import { detectEdits, editSignal, sampleSignal, pairSignal } from '../../../desktop/debug-trace.mjs'
import { reportSignal, type TraceScope } from '../utils/diagnosis'
import { maxSamples } from '../../../desktop/runner-limits.json'
import {
  Play,
  FolderOpen,
  Plus,
  Trash2,
  Radio,
  CheckCircle2,
  XCircle,
  AlertTriangle,
  Sparkles,
  Eye,
  EyeOff,
  ExternalLink,
  Terminal,
  Shuffle,
  Bug,
  ArrowRight,
} from 'lucide-vue-next'
import type {
  CapturedProblem,
  CompanionStatus,
  RunnerResponse,
  RunnerSample,
  StressTestResponse,
  ToolchainsReport,
} from '../desktop'

const props = defineProps<{
  activeProblem?: CapturedProblem | null
  desktopMode: boolean
  username?: string
  aiConfigured?: boolean
}>()

const emit = defineEmits<{
  diagnosed: []
  celebrate: [message: string]
  notify: [message: string, isError?: boolean]
  'open-docker-demo': []
}>()

interface PresetProblem {
  code: string
  name: string
  url: string
  timeLimit: number
  cpp: string
  python: string
  java: string
  tests: RunnerSample[]
}

interface StressPreset {
  id: string
  label: string
  desc: string
  language: 'cpp' | 'python'
  rounds: number
  gen: string
  brute: string
  sol: string
}

const presets: PresetProblem[] = [
  {
    code: '474B',
    name: 'Worms（前缀和 + 二分）',
    url: 'https://codeforces.com/problemset/problem/474/B',
    timeLimit: 1000,
    cpp: `#include <bits/stdc++.h>
using namespace std;

int main() {
    ios::sync_with_stdio(false);
    cin.tie(nullptr);
    int n;
    if (!(cin >> n)) return 0;
    vector<int> pref(n);
    for (int i = 0; i < n; i++) {
        cin >> pref[i];
        if (i) pref[i] += pref[i - 1];
    }
    int m;
    cin >> m;
    while (m--) {
        int q;
        cin >> q;
        int idx = int(lower_bound(pref.begin(), pref.end(), q) - pref.begin()) + 1;
        cout << idx << '\\n';
    }
    return 0;
}
`,
    python: `import bisect, sys

data = list(map(int, sys.stdin.read().split()))
if data:
    n = data[0]
    pref = []
    s = 0
    for x in data[1:1+n]:
        s += x
        pref.append(s)
    m = data[1+n]
    out = [str(bisect.bisect_left(pref, q) + 1) for q in data[2+n:2+n+m]]
    print("\\n".join(out))
`,
    java: `import java.util.*;

public class Main {
    public static void main(String[] args) {
        Scanner in = new Scanner(System.in);
        int n = in.nextInt();
        int[] pref = new int[n];
        for (int i = 0; i < n; i++)
            pref[i] = in.nextInt() + (i == 0 ? 0 : pref[i - 1]);
        StringBuilder out = new StringBuilder();
        for (int m = in.nextInt(); m > 0; m--) {
            int pos = Arrays.binarySearch(pref, in.nextInt());
            out.append(pos >= 0 ? pos + 1 : -pos).append('\\n');
        }
        System.out.print(out);
    }
}
`,
    tests: [
      { input: '5\n2 7 3 4 9\n3\n1 25 11\n', expected: '1\n5\n3\n' },
      { input: '3\n1 1 1\n3\n1 2 3\n', expected: '1\n2\n3\n' },
    ],
  },
  {
    code: '1324D',
    name: 'Pair of Topics（移项 + 排序双指针）',
    url: 'https://codeforces.com/problemset/problem/1324/D',
    timeLimit: 2000,
    cpp: `#include <bits/stdc++.h>
using namespace std;

int main() {
    ios::sync_with_stdio(false);
    cin.tie(nullptr);
    int n;
    if (!(cin >> n)) return 0;
    vector<long long> a(n), b(n), c(n);
    for (int i = 0; i < n; i++) cin >> a[i];
    for (int i = 0; i < n; i++) cin >> b[i];
    for (int i = 0; i < n; i++) c[i] = a[i] - b[i];
    sort(c.begin(), c.end());
    long long ans = 0;
    for (int i = 0; i < n; i++) {
        if (c[i] <= 0) continue;
        int j = int(lower_bound(c.begin(), c.begin() + i, -c[i] + 1) - c.begin());
        ans += (i - j);
    }
    cout << ans << '\\n';
    return 0;
}
`,
    python: `import bisect, sys

data = list(map(int, sys.stdin.read().split()))
if data:
    n = data[0]
    a = data[1:1+n]
    b = data[1+n:1+2*n]
    c = sorted(x - y for x, y in zip(a, b))
    ans = 0
    for i, val in enumerate(c):
        if val > 0:
            j = bisect.bisect_left(c, -val + 1, 0, i)
            ans += i - j
    print(ans)
`,
    java: `import java.util.*;

public class Main {
    public static void main(String[] args) {
        Scanner in = new Scanner(System.in);
        int n = in.nextInt();
        long[] c = new long[n];
        for (int i = 0; i < n; i++) c[i] = in.nextLong();
        for (int i = 0; i < n; i++) c[i] -= in.nextLong();
        Arrays.sort(c);
        long ans = 0;
        int l = 0, r = n - 1;
        while (l < r) {
            if (c[l] + c[r] > 0) {
                ans += r - l;
                r--;
            } else l++;
        }
        System.out.println(ans);
    }
}
`,
    tests: [
      { input: '5\n4 8 2 6 2\n4 5 4 1 3\n', expected: '7\n' },
      { input: '4\n1 3 2 4\n1 3 2 4\n', expected: '0\n' },
    ],
  },
  {
    code: '455A',
    name: 'Boredom（值域线性 DP）',
    url: 'https://codeforces.com/problemset/problem/455/A',
    timeLimit: 1000,
    cpp: `#include <bits/stdc++.h>
using namespace std;

int main() {
    ios::sync_with_stdio(false);
    cin.tie(nullptr);
    int n;
    if (!(cin >> n)) return 0;
    const int MAXA = 100000;
    vector<long long> sum(MAXA + 1, 0);
    int mx = 0;
    for (int i = 0; i < n; i++) {
        int x;
        cin >> x;
        sum[x] += x;
        mx = max(mx, x);
    }
    long long prev2 = 0, prev1 = sum[1];
    for (int v = 2; v <= mx; v++) {
        long long cur = max(prev1, prev2 + sum[v]);
        prev2 = prev1;
        prev1 = cur;
    }
    cout << prev1 << '\\n';
    return 0;
}
`,
    python: `import sys
data = list(map(int, sys.stdin.read().split()))
if data:
    n = data[0]
    arr = data[1:1+n]
    mx = max(arr) if arr else 0
    cnt = [0] * (mx + 2)
    for x in arr:
        cnt[x] += x
    p2, p1 = 0, cnt[1]
    for v in range(2, mx + 1):
        p2, p1 = p1, max(p1, p2 + cnt[v])
    print(p1)
`,
    java: `import java.util.*;

public class Main {
    public static void main(String[] args) {
        Scanner in = new Scanner(System.in);
        long[] sum = new long[100001];
        for (int n = in.nextInt(); n > 0; n--) {
            int x = in.nextInt();
            sum[x] += x;
        }
        long prev2 = 0, prev1 = 0;
        for (long value : sum) {
            long best = Math.max(prev1, prev2 + value);
            prev2 = prev1;
            prev1 = best;
        }
        System.out.println(prev1);
    }
}
`,
    tests: [
      { input: '2\n1 2\n', expected: '2\n' },
      { input: '3\n1 2 3\n', expected: '4\n' },
      { input: '9\n1 2 1 3 2 2 2 2 3\n', expected: '10\n' },
    ],
  },
]

const stressGenCpp = `#include <bits/stdc++.h>
using namespace std;

int main(int argc, char** argv) {
    unsigned int seed = (argc > 1) ? stoul(argv[1]) : 1u;
    mt19937 rng(seed * 2654435761u + 97u);
    int n = uniform_int_distribution<int>(3, 9)(rng);
    vector<int> a(n);
    for (int i = 0; i < n; i++) a[i] = uniform_int_distribution<int>(1, 15)(rng);
    sort(a.begin(), a.end());
    int q = uniform_int_distribution<int>(1, 18)(rng);
    cout << n << ' ' << q << '\\n';
    for (int i = 0; i < n; i++) cout << a[i] << (i + 1 == n ? '\\n' : ' ');
    return 0;
}
`

const stressBruteCpp = `#include <bits/stdc++.h>
using namespace std;

// O(n) 暴力标程：返回首个 >= q 的 1-based 下标，不存在返回 -1
int main() {
    int n, q;
    if (!(cin >> n >> q)) return 0;
    for (int i = 1; i <= n; i++) {
        int x;
        cin >> x;
        if (x >= q) {
            cout << i << '\\n';
            return 0;
        }
    }
    cout << -1 << '\\n';
    return 0;
}
`

const stressPresets: StressPreset[] = [
  {
    id: 'hack-demo',
    label: '演示抓 Hack（二分漏判越界）',
    desc: '待测二分忘记判 a[l] < q 的无解边界，几组内自动抓出最小反例',
    language: 'cpp',
    rounds: 50,
    gen: stressGenCpp,
    brute: stressBruteCpp,
    sol: `#include <bits/stdc++.h>
using namespace std;

// 故意埋入经典 Bug：当所有元素都 < q 时漏判 -1
int main() {
    int n, q;
    if (!(cin >> n >> q)) return 0;
    vector<int> a(n);
    for (int i = 0; i < n; i++) cin >> a[i];
    int l = 0, r = n - 1;
    while (l < r) {
        int mid = l + (r - l) / 2;
        if (a[mid] >= q) r = mid;
        else l = mid + 1;
    }
    cout << (l + 1) << '\\n';
    return 0;
}
`,
  },
  {
    id: 'ac-demo',
    label: '二分正解（50 组零反例）',
    desc: '补齐边界特判后循环对拍 50 组随机数据全通过',
    language: 'cpp',
    rounds: 50,
    gen: stressGenCpp,
    brute: stressBruteCpp,
    sol: `#include <bits/stdc++.h>
using namespace std;

int main() {
    int n, q;
    if (!(cin >> n >> q)) return 0;
    vector<int> a(n);
    for (int i = 0; i < n; i++) cin >> a[i];
    auto it = lower_bound(a.begin(), a.end(), q);
    if (it == a.end()) cout << -1 << '\\n';
    else cout << int(it - a.begin()) + 1 << '\\n';
    return 0;
}
`,
  },
]

const mode = ref<'sample' | 'stress'>('sample')

/* ---- Sample Runner State ---- */
const language = ref<'cpp' | 'python' | 'java'>('cpp')
const problemTitle = ref(`${presets[0].code} · ${presets[0].name}`)
const problemUrl = ref(presets[0].url)
const timeLimitMs = ref(presets[0].timeLimit)
const code = ref(presets[0].cpp)
const tests = ref<RunnerSample[]>(presets[0].tests.map((t) => ({ ...t })))

const toolchains = ref<ToolchainsReport | null>(null)
const companion = ref<CompanionStatus | null>(null)
const running = ref(false)
const response = ref<RunnerResponse | null>(null)

const linkedFilePath = ref('')
const linkedFileName = ref('')
const autoRunOnSave = ref(true)
const watching = ref(false)

/* ---- 3-File Stress Test State ---- */
const stressLang = ref<'cpp' | 'python'>('cpp')
const stressRounds = ref(50)
const stressTimeLimit = ref(1500)
const stressPresetId = ref(stressPresets[0].id)
const stressRoleTab = ref<'gen' | 'brute' | 'sol'>('sol')
const generatorCode = ref(stressPresets[0].gen)
const bruteCode = ref(stressPresets[0].brute)
const solutionCode = ref(stressPresets[0].sol)
const stressRunning = ref(false)
const stressResult = ref<StressTestResponse | null>(null)

const traceScope = ref<TraceScope | null>(null)
let lastSample = '', lastSolution = ''
let pendingSave = false
let stressRevision = 0
let disposed = false
const stressSource = computed(() => [stressLang.value, generatorCode.value, bruteCode.value, solutionCode.value])
watch(stressSource, () => {
  stressRevision++
  stressResult.value = null
}, { flush: 'sync' })

function detachPractice() {
  traceScope.value = null
  lastSample = lastSolution = ''
  pendingSave = false
}

function linkPractice(item: CapturedProblem) {
  detachPractice()
  if (!item.id || !props.username || item.practiceUsername !== props.username ||
      !['practice-linked', 'practice-note'].includes(item.source || '')) return
  traceScope.value = { problemId: item.id, taskId: item.practiceTaskId, username: props.username }
  lastSample = code.value
  // Default stress examples must not become evidence for the opened exercise.
  stressPresetId.value = ''
  generatorCode.value = bruteCode.value = ''
  stressLang.value = language.value === 'python' ? 'python' : 'cpp'
  solutionCode.value = lastSolution = language.value === 'java' ? '' : code.value
}

let unsubFile: (() => void) | null = null
let unsubCompanion: (() => void) | null = null

const currentPreset = computed(() =>
  presets.find((p) => problemTitle.value.toUpperCase().startsWith(p.code)),
)

function loadPreset(preset: PresetProblem) {
  detachPractice()
  problemTitle.value = `${preset.code} · ${preset.name}`
  problemUrl.value = preset.url
  timeLimitMs.value = preset.timeLimit
  code.value = preset[language.value]
  tests.value = preset.tests.map((t) => ({ ...t }))
  response.value = null
}

function loadStressPreset(p: StressPreset) {
  detachPractice()
  stressPresetId.value = p.id
  stressLang.value = p.language
  stressRounds.value = p.rounds
  generatorCode.value = p.gen
  bruteCode.value = p.brute
  solutionCode.value = p.sol
  stressResult.value = null
}

function switchLanguage(next: 'cpp' | 'python' | 'java') {
  if (language.value === next) return
  const preset = currentPreset.value
  if (!linkedFilePath.value && preset && code.value === preset[language.value]) {
    code.value = preset[next]
  }
  language.value = next
  lastSample = ''
  response.value = null
}

function applyCapturedProblem(item: CapturedProblem) {
  const codeTag = item.code ? item.code.toUpperCase() : ''
  const matchedPreset = codeTag ? presets.find((p) => p.code === codeTag) : null
  problemTitle.value = codeTag && !item.name.toUpperCase().includes(codeTag)
    ? `${codeTag} · ${item.name}`
    : item.name || codeTag || '已捕获题目'
  problemUrl.value = item.url || matchedPreset?.url || ''
  timeLimitMs.value = item.timeLimit || matchedPreset?.timeLimit || 2000
  if (item.tests && item.tests.length) {
    tests.value = item.tests.map((t) => ({ input: t.input, expected: t.expected }))
  } else if (matchedPreset) {
    tests.value = matchedPreset.tests.map((t) => ({ ...t }))
  } else {
    tests.value = [{ input: '', expected: '' }]
  }
  if (item.source === 'practice-note') {
    // Load the saved input and oracle only. Preset solutions can mask the original mistake.
    if (!linkedFilePath.value) code.value = ''
    mode.value = 'sample'
  } else if (item.codeText && item.codeText.trim()) {
    code.value = item.codeText
    mode.value = 'sample'
  } else if (item.source === 'practice-linked') {
    if (!linkedFilePath.value) code.value = ''
    mode.value = 'sample'
  } else if (!linkedFilePath.value && matchedPreset) {
    code.value = matchedPreset[language.value]
  }
  linkPractice(item)
  response.value = null
}

watch(
  () => props.activeProblem,
  (val) => {
    if (val) applyCapturedProblem(val)
    else detachPractice()
  },
  { immediate: true },
)

// 输入变化后，上一轮的通过标记不再适用。
let sampleRevision = 0
watch([code, language, tests], () => {
  sampleRevision++
  response.value = null
}, { deep: true, flush: 'sync' })

function addSample() {
  if (tests.value.length >= maxSamples) return
  tests.value.push({ input: '', expected: '' })
}

function removeSample(idx: number) {
  if (tests.value.length <= 1) return
  tests.value.splice(idx, 1)
}

async function runLocalTests() {
  if (!window.xunlianDesktop?.runSamples) {
    emit('notify', '本地编译运行需要通过循练桌面客户端启动', true)
    return
  }
  if (running.value) return
  running.value = true
  const revision = sampleRevision
  const owner = traceScope.value
  const tested = code.value
  const suite = tests.value.map(t => ({ input: t.input, expected: t.expected }))
  const limit = timeLimitMs.value
  try {
    const res = await window.xunlianDesktop.runSamples({
      language: language.value,
      code: tested,
      tests: suite,
      timeLimitMs: limit,
    })
    if (disposed || revision !== sampleRevision || limit !== timeLimitMs.value || owner !== traceScope.value) return
    response.value = res
    if (owner && res.ok && res.stage === 'done') {
      const changes = detectEdits(lastSample, tested, language.value)
      lastSample = tested
      reportSignal(owner, sampleSignal(res, suite, changes, limit))
    }
    if (res.ok && res.allPassed) {
      emit('celebrate', `${problemTitle.value} 全部 ${res.totalCount} 组样例本地 AC！`)
    }
  } catch (err) {
    emit('notify', err instanceof Error ? err.message : '本地运行失败', true)
  } finally {
    running.value = false
    if (pendingSave && !disposed && watching.value && mode.value === 'sample' && autoRunOnSave.value) {
      pendingSave = false
      void runLocalTests()
    }
  }
}

async function runLocalStress() {
  if (!window.xunlianDesktop?.runStressTest) {
    emit('notify', '暴力随机对拍需要通过循练桌面客户端启动', true)
    return
  }
  if (stressRunning.value) return
  const revision = stressRevision
  const owner = traceScope.value
  const tested = solutionCode.value
  const lang = stressLang.value
  stressRunning.value = true
  stressResult.value = null
  try {
    const res = await window.xunlianDesktop.runStressTest({
      language: stressLang.value,
      generatorCode: generatorCode.value,
      bruteCode: bruteCode.value,
      solutionCode: solutionCode.value,
      rounds: stressRounds.value,
      timeLimitMs: stressTimeLimit.value,
    })
    if (disposed || revision !== stressRevision || owner !== traceScope.value) return
    stressResult.value = res
    if (owner && res.ok && (res.stage === 'hacked' || res.stage === 'done')) {
      const changes = detectEdits(lastSolution, tested, lang)
      lastSolution = tested
      reportSignal(owner, pairSignal(res, changes))
    }
    if (res.ok && res.allPassed) {
      emit('celebrate', res.message)
    } else if (res.ok && res.hackCase) {
      emit('notify', res.message, true)
    }
  } catch (err) {
    emit('notify', err instanceof Error ? err.message : '随机对拍执行失败', true)
  } finally {
    stressRunning.value = false
  }
}

function sendHackToSampleRunner() {
  const hack = stressResult.value?.hackCase
  if (!hack) return
  language.value = stressLang.value
  code.value = solutionCode.value
  lastSample = code.value
  problemTitle.value = `Hack 反例 · 第 ${hack.round} 组 (${hack.verdict})`
  problemUrl.value = ''
  tests.value = [{ input: hack.input, expected: hack.expected }]
  response.value = null
  mode.value = 'sample'
  emit('notify', '已把 Hack 反例输入与标程输出送入「样例评测」，改完可直接复测！')
}

async function pickAndWatchFile() {
  if (!window.xunlianDesktop?.pickCodeFile) return
  const picked = await window.xunlianDesktop.pickCodeFile()
  if (!picked || disposed) return
  linkedFilePath.value = picked.path
  linkedFileName.value = picked.name
  language.value = picked.language
  code.value = picked.content
  lastSample = picked.content
  const watchRes = await window.xunlianDesktop.watchCodeFile?.(picked.path)
  watching.value = !!watchRes?.watching
  emit('notify', `已绑定本地文件 ${picked.name}，在 IDE 保存即可自动同步`)
}

async function toggleWatch() {
  if (!linkedFilePath.value || !window.xunlianDesktop) return
  if (watching.value) {
    await window.xunlianDesktop.unwatchCodeFile?.()
    watching.value = false
  } else {
    const res = await window.xunlianDesktop.watchCodeFile?.(linkedFilePath.value)
    watching.value = !!res?.watching
  }
}

async function simulateCompanionCapture() {
  if (!window.xunlianDesktop?.simulateCompanion) return
  const item = await window.xunlianDesktop.simulateCompanion()
  applyCapturedProblem(item)
  mode.value = 'sample'
  companion.value = (await window.xunlianDesktop.getCompanionStatus?.()) || companion.value
  emit('notify', `已模拟 Competitive Companion 捕获 ${item.code || item.name}`)
}

onMounted(async () => {
  if (!window.xunlianDesktop?.isDesktop) return
  toolchains.value = (await window.xunlianDesktop.getToolchains?.()) || null
  companion.value = (await window.xunlianDesktop.getCompanionStatus?.()) || null
  if (toolchains.value && !toolchains.value.cpp.available && toolchains.value.python.available) {
    switchLanguage('python')
    stressLang.value = 'python'
  }
  if (window.xunlianDesktop.onWatchedFileChanged) {
    unsubFile = window.xunlianDesktop.onWatchedFileChanged((payload) => {
      if (payload.path === linkedFilePath.value) {
        code.value = payload.content
        if (autoRunOnSave.value && mode.value === 'sample') {
          if (running.value) pendingSave = true
          else void runLocalTests()
        } else if (traceScope.value && code.value.trim()) {
          reportSignal(traceScope.value, editSignal(detectEdits(lastSample, code.value, language.value)))
          lastSample = code.value
        }
      }
    })
  }
  if (window.xunlianDesktop.onCompanionProblem) {
    unsubCompanion = window.xunlianDesktop.onCompanionProblem(async (prob) => {
      applyCapturedProblem(prob)
      mode.value = 'sample'
      companion.value = (await window.xunlianDesktop?.getCompanionStatus?.()) || companion.value
    })
  }
})

onUnmounted(() => {
  disposed = true
  detachPractice()
  unsubFile?.()
  unsubCompanion?.()
})
</script>

<template>
  <div class="runner-root">
    <!-- Top Mode Switcher: Sample Runner vs True 3-File ACM Stress Test -->
    <div class="runner-mode-bar">
      <div class="mode-pills" role="tablist" aria-label="本地评测模式">
        <button
          type="button"
          role="tab"
          :aria-selected="mode === 'sample'"
          :class="{ active: mode === 'sample' }"
          @click="mode = 'sample'"
        >
          <Terminal :size="14" />样例评测 &amp; 插件收题
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="mode === 'stress'"
          :class="{ active: mode === 'stress' }"
          @click="mode = 'stress'"
        >
          <Shuffle :size="14" />暴力随机对拍（三程序抓 Hack）
        </button>
      </div>

      <div class="mode-right-actions">
        <button
          type="button"
          class="sim-btn"
          title="打开单题陪练中的 CF706B Docker 隔离对拍与反例实验"
          @click="emit('open-docker-demo')"
        >
          <Bug :size="13" />隔离反例演示 (706B)
        </button>
        <button
          v-if="desktopMode && mode === 'sample'"
          type="button"
          class="sim-btn"
          @click="simulateCompanionCapture"
        >
          <Sparkles :size="13" />模拟收题演示
        </button>
      </div>
    </div>

    <DiagnosisCard v-if="traceScope" v-bind="traceScope" compact :ai-configured="aiConfigured"
      @changed="emit('diagnosed')" />
    <!-- Toolchain & Companion Status Banner -->
    <section class="runner-status-card">
      <div class="runner-badges">
        <span v-if="traceScope" class="tc-badge ok">{{ activeProblem?.code }} · 已关联陪练</span>
        <span class="tc-badge mono" :class="{ ok: toolchains?.cpp.available }">
          <Terminal :size="13" />
          {{ toolchains?.cpp.available ? toolchains.cpp.version : desktopMode ? '未检测到 g++' : '需桌面客户端' }}
        </span>
        <span class="tc-badge mono" :class="{ ok: toolchains?.python.available }">
          {{ toolchains?.python.available ? toolchains.python.version : 'Python 3' }}
        </span>
        <span class="tc-badge mono" :class="{ ok: companion?.listening }">
          <Radio :size="13" />
          Companion :{{ companion?.port || 10043 }}
          {{ companion?.listening ? '监听中' : desktopMode ? '未就绪' : '仅桌面端' }}
        </span>
      </div>
      <p class="runner-hint-text">
        <template v-if="mode === 'stress'">
          标准 ACM 暴力对拍引擎：一次编译 <code>gen</code>（随机造数据）+ <code>std</code>（暴力标程）+ <code>sol</code>（待测正解），自动循环对拍并捕获第一组 Hack 反例。
        </template>
        <template v-else-if="desktopMode">
          支持 Codeforces / 洛谷浏览器 <strong>Competitive Companion</strong> 一键推题，也可绑定 VS Code / CLion 中的本地 <code>.cpp</code> 文件实现保存即测。
        </template>
        <template v-else>
          当前为浏览器模式；通过 <code>启动桌面客户端.bat</code> 启动后即可调用本机 g++ / Python 毫秒级样例评测与三程序暴力随机对拍。
        </template>
      </p>
    </section>

    <!-- ==================== TAB 1: SAMPLE RUNNER ==================== -->
    <template v-if="mode === 'sample'">
      <section class="runner-card">
        <div class="runner-bar">
          <div class="runner-prob-head">
            <strong>{{ problemTitle }}</strong>
            <span class="mono tl-chip">限时 {{ timeLimitMs }}ms</span>
            <a
              v-if="problemUrl"
              :href="problemUrl"
              target="_blank"
              rel="noopener noreferrer"
              class="prob-link"
            >
              原题 <ExternalLink :size="12" />
            </a>
          </div>
          <div class="preset-chips">
            <button
              v-for="p in presets"
              :key="p.code"
              type="button"
              class="preset-chip mono"
              :class="{ active: problemTitle.toUpperCase().startsWith(p.code) }"
              @click="loadPreset(p)"
            >
              {{ p.code }}
            </button>
          </div>
        </div>

        <div class="editor-toolbar">
          <div class="lang-switch" role="tablist">
            <button type="button" :class="{ active: language === 'cpp' }" @click="switchLanguage('cpp')">
              C++20 (g++)
            </button>
            <button type="button" :class="{ active: language === 'python' }" @click="switchLanguage('python')">
              Python 3
            </button>
            <button type="button" :class="{ active: language === 'java' }" @click="switchLanguage('java')">
              Java
            </button>
          </div>

          <div class="file-tools">
            <button v-if="desktopMode" type="button" class="tool-btn" @click="pickAndWatchFile">
              <FolderOpen :size="13" />{{ linkedFileName ? `已绑定 ${linkedFileName}` : '绑定本地文件' }}
            </button>
            <button v-if="linkedFilePath" type="button" class="tool-btn" :class="{ watching }" @click="toggleWatch">
              <Eye v-if="watching" :size="13" /><EyeOff v-else :size="13" />
              {{ watching ? '保存自动测' : '已暂停监听' }}
            </button>
            <button
              type="button"
              class="run-primary-btn"
              :disabled="running || !desktopMode"
              @click="runLocalTests"
            >
              <Play :size="14" />{{ running ? '编译运行中…' : '本地编译并跑样例' }}
            </button>
          </div>
        </div>

        <textarea
          v-model="code"
          class="code-area mono"
          spellcheck="false"
          rows="11"
          placeholder="粘贴或绑定本地 C++ / Python / Java 代码…"
        />
      </section>

      <section v-if="response" class="verdict-card" :class="response.allPassed ? 'is-ac' : 'is-fail'">
        <div class="verdict-head">
          <div class="verdict-title">
            <CheckCircle2 v-if="response.allPassed" :size="18" class="ic-ac" />
            <AlertTriangle v-else-if="response.stage === 'compile' || response.uncheckedCount" :size="18" class="ic-warn" />
            <XCircle v-else :size="18" class="ic-fail" />
            <strong>{{ response.message }}</strong>
          </div>
          <span v-if="response.compileMs" class="mono small-meta">编译 {{ response.compileMs }}ms</span>
        </div>

        <pre v-if="response.compilerError" class="ce-log mono">{{ response.compilerError }}</pre>

        <div v-if="response.results.length" class="case-results">
          <article v-for="res in response.results" :key="res.index" class="case-res-row">
            <div class="case-res-head">
              <span class="verdict-pill mono" :class="'v-' + res.verdict.toLowerCase()">{{ res.verdict === 'DONE' ? '未核对' : res.verdict }}</span>
              <strong class="mono">样例 #{{ res.index }}</strong>
              <span class="mono small-meta">{{ res.elapsedMs }} ms</span>
            </div>
            <div v-if="res.verdict !== 'AC' || res.stderr" class="diff-grid mono">
              <div>
                <label>预期输出</label>
                <pre>{{ res.expected || '（未填预期）' }}</pre>
              </div>
              <div>
                <label>实际输出</label>
                <pre>{{ res.actual || '（空输出）' }}</pre>
              </div>
            </div>
            <pre v-if="res.stderr" class="stderr-box mono">stderr: {{ res.stderr }}</pre>
          </article>
        </div>
      </section>

      <section class="runner-card">
        <div class="samples-head">
          <h3>测试样例（{{ tests.length }} / {{ maxSamples }} 组）</h3>
          <button type="button" class="tool-btn" :disabled="tests.length >= maxSamples" @click="addSample">
            <Plus :size="13" />添加样例
          </button>
        </div>

        <div class="samples-list">
          <div v-for="(sample, idx) in tests" :key="idx" class="sample-item">
            <div class="sample-item-head">
              <span class="mono">样例 #{{ idx + 1 }}</span>
              <button
                v-if="tests.length > 1"
                type="button"
                class="del-btn"
                aria-label="删除样例"
                @click="removeSample(idx)"
              >
                <Trash2 :size="13" />
              </button>
            </div>
            <div class="sample-io-grid">
              <label>
                <span>输入 (stdin)</span>
                <textarea v-model="sample.input" class="mono" rows="3" spellcheck="false" />
              </label>
              <label>
                <span>预期输出 (expected)</span>
                <textarea v-model="sample.expected" class="mono" rows="3" spellcheck="false" />
              </label>
            </div>
          </div>
        </div>
      </section>
    </template>

    <!-- ==================== TAB 2: TRUE 3-FILE ACM STRESS TESTER ==================== -->
    <template v-else>
      <section class="runner-card">
        <div class="runner-bar">
          <div class="stress-preset-row">
            <button
              v-for="sp in stressPresets"
              :key="sp.id"
              type="button"
              class="stress-preset-btn"
              :class="{ active: stressPresetId === sp.id }"
              @click="loadStressPreset(sp)"
            >
              <Bug v-if="sp.id === 'hack-demo'" :size="13" />
              <CheckCircle2 v-else :size="13" />
              {{ sp.label }}
            </button>
          </div>
        </div>

        <div class="editor-toolbar">
          <div class="stress-controls">
            <div class="lang-switch" role="tablist">
              <button type="button" :class="{ active: stressLang === 'cpp' }" @click="stressLang = 'cpp'">
                C++20 (g++)
              </button>
              <button type="button" :class="{ active: stressLang === 'python' }" @click="stressLang = 'python'">
                Python 3
              </button>
            </div>

            <label class="inline-select">
              <span>对拍组数</span>
              <select v-model.number="stressRounds" class="mono">
                <option :value="20">20 组</option>
                <option :value="50">50 组</option>
                <option :value="100">100 组</option>
                <option :value="200">200 组</option>
              </select>
            </label>

            <label class="inline-select">
              <span>单组限时</span>
              <select v-model.number="stressTimeLimit" class="mono">
                <option :value="1000">1000ms</option>
                <option :value="1500">1500ms</option>
                <option :value="2000">2000ms</option>
              </select>
            </label>
          </div>

          <button
            type="button"
            class="run-primary-btn stress-go"
            :disabled="stressRunning || !desktopMode"
            @click="runLocalStress"
          >
            <Shuffle :size="14" />{{ stressRunning ? '正在循环对拍…' : `开始暴力对拍 (${stressRounds} 组)` }}
          </button>
        </div>

        <!-- 3-File Role Tabs: gen / std / sol -->
        <div class="role-tabs" role="tablist">
          <button
            type="button"
            role="tab"
            :aria-selected="stressRoleTab === 'gen'"
            :class="{ active: stressRoleTab === 'gen' }"
            @click="stressRoleTab = 'gen'"
          >
            <span class="role-num mono">1</span>随机数据生成器 <code>gen</code>
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="stressRoleTab === 'brute'"
            :class="{ active: stressRoleTab === 'brute' }"
            @click="stressRoleTab = 'brute'"
          >
            <span class="role-num mono">2</span>暴力标程 <code>std</code>
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="stressRoleTab === 'sol'"
            :class="{ active: stressRoleTab === 'sol' }"
            @click="stressRoleTab = 'sol'"
          >
            <span class="role-num mono">3</span>待测正解 <code>sol</code>
          </button>
        </div>

        <textarea
          v-if="stressRoleTab === 'gen'"
          v-model="generatorCode"
          class="code-area mono"
          spellcheck="false"
          rows="12"
          placeholder="生成器通过 argv[1] 或 stdin 读取随机种子并输出合法测试数据…"
        />
        <textarea
          v-else-if="stressRoleTab === 'brute'"
          v-model="bruteCode"
          class="code-area mono"
          spellcheck="false"
          rows="12"
          placeholder="填写一定正确的暴力标程…"
        />
        <textarea
          v-else
          v-model="solutionCode"
          class="code-area mono"
          spellcheck="false"
          rows="12"
          placeholder="填写待验证的正解代码…"
        />
      </section>

      <!-- Stress Test Verdict & Captured Hack Counterexample -->
      <section
        v-if="stressResult"
        class="verdict-card"
        :class="stressResult.allPassed ? 'is-ac' : 'is-fail'"
      >
        <div class="verdict-head">
          <div class="verdict-title">
            <CheckCircle2 v-if="stressResult.allPassed" :size="18" class="ic-ac" />
            <Bug v-else-if="stressResult.hackCase" :size="18" class="ic-fail" />
            <AlertTriangle v-else :size="18" class="ic-warn" />
            <strong>{{ stressResult.message }}</strong>
          </div>
          <span class="mono small-meta">
            已测 {{ stressResult.executedRounds }}/{{ stressResult.totalRounds }} 组
            <template v-if="stressResult.maxElapsedMs !== undefined">
              · 峰值 {{ stressResult.maxElapsedMs }}ms / 均 {{ stressResult.avgElapsedMs }}ms
            </template>
          </span>
        </div>

        <pre v-if="stressResult.compilerError" class="ce-log mono">{{ stressResult.compilerError }}</pre>

        <div v-if="stressResult.hackCase" class="hack-box">
          <div class="hack-head">
            <div class="case-res-head">
              <span class="verdict-pill mono" :class="'v-' + stressResult.hackCase.verdict.toLowerCase()">
                {{ stressResult.hackCase.verdict }}
              </span>
              <strong>第 {{ stressResult.hackCase.round }} 组最小反例</strong>
              <span class="mono small-meta">{{ stressResult.hackCase.elapsedMs }} ms</span>
            </div>
            <button type="button" class="hack-send-btn" @click="sendHackToSampleRunner">
              塞进样例评测调试 <ArrowRight :size="13" />
            </button>
          </div>

          <div class="hack-input-block mono">
            <label>Hack 输入数据 (stdin)</label>
            <pre>{{ stressResult.hackCase.input }}</pre>
          </div>

          <div class="diff-grid mono">
            <div>
              <label>暴力标程输出 (std)</label>
              <pre>{{ stressResult.hackCase.expected || '（空）' }}</pre>
            </div>
            <div>
              <label>待测正解输出 (sol)</label>
              <pre>{{ stressResult.hackCase.actual || '（空）' }}</pre>
            </div>
          </div>

          <pre v-if="stressResult.hackCase.stderr" class="stderr-box mono">stderr: {{ stressResult.hackCase.stderr }}</pre>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.runner-root {
  display: grid;
  gap: 14px;
}
.runner-mode-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.mode-right-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.mode-pills {
  display: inline-flex;
  padding: 3px;
  border-radius: 12px;
  background: #e2e8f0;
  gap: 3px;
}
.mode-pills button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 13px;
  border-radius: 9px;
  font-size: 13px;
  font-weight: 650;
  color: #475569;
}
.mode-pills button.active {
  background: #0f172a;
  color: #ffffff;
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.16);
}

.runner-status-card {
  padding: 13px 16px;
  border-radius: 16px;
  background: linear-gradient(135deg, #ecfeff, #f0fdf4);
  border: 1px solid #bae6fd;
  display: grid;
  gap: 8px;
}
.runner-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
}
.tc-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border-radius: 99px;
  font-size: 12px;
  font-weight: 600;
  background: rgba(255, 255, 255, 0.88);
  border: 1px solid #cbd5e1;
  color: #64748b;
}
.tc-badge.ok {
  border-color: #86efac;
  color: #166534;
  background: #ffffff;
}
.sim-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 12px;
  border-radius: 99px;
  font-size: 12px;
  font-weight: 650;
  background: #0f172a;
  color: #ffffff;
}
.sim-btn:hover { background: #1e293b; }
.runner-hint-text {
  font-size: 12.5px;
  line-height: 1.55;
  color: #334155;
}
.runner-hint-text code {
  padding: 1px 5px;
  border-radius: 5px;
  background: rgba(15, 23, 42, 0.07);
  font-size: 12px;
}

.runner-card {
  padding: 16px;
  border-radius: 16px;
  background: #ffffff;
  border: 1px solid #e2e8f0;
  display: grid;
  gap: 12px;
}
.runner-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.runner-prob-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.runner-prob-head strong { font-size: 15px; color: #0f172a; }
.tl-chip {
  font-size: 11.5px;
  padding: 2px 7px;
  border-radius: 6px;
  background: #f1f5f9;
  color: #475569;
}
.prob-link {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 12.5px;
  font-weight: 600;
  color: #0284c7;
}
.preset-chips { display: flex; gap: 5px; }
.preset-chip {
  padding: 3px 9px;
  border-radius: 99px;
  font-size: 12px;
  font-weight: 650;
  background: #f1f5f9;
  color: #475569;
  border: 1px solid transparent;
}
.preset-chip:hover { border-color: #94a3b8; color: #0f172a; }
.preset-chip.active { background: #0f172a; color: #ffffff; }

.stress-preset-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.stress-preset-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 12px;
  border-radius: 10px;
  font-size: 12.5px;
  font-weight: 650;
  background: #f8fafc;
  border: 1px solid #cbd5e1;
  color: #334155;
}
.stress-preset-btn:hover { border-color: #0f172a; color: #0f172a; }
.stress-preset-btn.active {
  background: #0f172a;
  border-color: #0f172a;
  color: #ffffff;
}

.editor-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.stress-controls {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.inline-select {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  font-weight: 600;
  color: #475569;
}
.inline-select select {
  width: auto;
  padding: 5px 9px;
  font-size: 12.5px;
  border-radius: 8px;
}

.lang-switch {
  display: inline-flex;
  padding: 3px;
  border-radius: 10px;
  background: #f1f5f9;
  gap: 2px;
}
.lang-switch button {
  padding: 5px 10px;
  border-radius: 7px;
  font-size: 12.5px;
  font-weight: 600;
  color: #64748b;
}
.lang-switch button.active {
  background: #ffffff;
  color: #0f172a;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}

.role-tabs {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.role-tabs button {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 9px 10px;
  border-radius: 11px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  font-size: 13px;
  font-weight: 650;
  color: #475569;
}
.role-tabs button:hover { border-color: #94a3b8; color: #0f172a; }
.role-tabs button.active {
  background: #ecfeff;
  border-color: #06b6d4;
  color: #0e7490;
}
.role-tabs code {
  font-size: 11.5px;
  padding: 1px 5px;
  border-radius: 5px;
  background: rgba(15, 23, 42, 0.07);
}
.role-num {
  width: 19px;
  height: 19px;
  border-radius: 99px;
  display: grid;
  place-items: center;
  font-size: 11px;
  background: rgba(15, 23, 42, 0.09);
}
.role-tabs button.active .role-num {
  background: #0891b2;
  color: #ffffff;
}

.file-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.tool-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 11px;
  border-radius: 10px;
  font-size: 12.5px;
  font-weight: 600;
  background: #f8fafc;
  border: 1px solid #cbd5e1;
  color: #334155;
}
.tool-btn:hover { border-color: #0f172a; color: #0f172a; }
.tool-btn.watching { background: #ecfdf5; border-color: #86efac; color: #15803d; }

.run-primary-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 14px;
  border-radius: 10px;
  font-size: 13px;
  font-weight: 700;
  background: linear-gradient(135deg, #16a34a, #059669);
  color: #ffffff;
  box-shadow: 0 6px 14px rgba(16, 185, 129, 0.25);
}
.run-primary-btn.stress-go {
  background: linear-gradient(135deg, #0284c7, #4f46e5);
  box-shadow: 0 6px 14px rgba(79, 70, 229, 0.24);
}
.run-primary-btn:hover:not(:disabled) { filter: brightness(1.05); transform: translateY(-1px); }
.run-primary-btn:disabled { opacity: 0.55; cursor: not-allowed; }

.code-area {
  width: 100%;
  padding: 13px 14px;
  border-radius: 12px;
  background: #0f172a;
  color: #e2e8f0;
  border: 1px solid #1e293b;
  font-size: 13px;
  line-height: 1.55;
  resize: vertical;
  tab-size: 4;
}
.code-area:focus {
  outline: none;
  border-color: #22c55e;
  box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.2);
}

.verdict-card {
  padding: 14px 16px;
  border-radius: 16px;
  border: 1px solid #e2e8f0;
  display: grid;
  gap: 10px;
}
.verdict-card.is-ac { background: #f0fdf4; border-color: #86efac; }
.verdict-card.is-fail { background: #fffbeb; border-color: #fde68a; }
.verdict-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.verdict-title {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 14.5px;
  color: #0f172a;
}
.ic-ac { color: #16a34a; }
.ic-warn { color: #d97706; }
.ic-fail { color: #dc2626; }
.small-meta { font-size: 12px; color: #64748b; }
.ce-log {
  padding: 10px 12px;
  border-radius: 10px;
  background: #1e293b;
  color: #fca5a5;
  font-size: 12px;
  line-height: 1.5;
  overflow-x: auto;
  white-space: pre-wrap;
}

.case-results { display: grid; gap: 8px; }
.case-res-row, .hack-box {
  padding: 11px 13px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.92);
  border: 1px solid rgba(15, 23, 42, 0.08);
  display: grid;
  gap: 9px;
}
.hack-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.hack-send-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 5px 11px;
  border-radius: 9px;
  background: #0f172a;
  color: #ffffff;
  font-size: 12px;
  font-weight: 650;
}
.hack-send-btn:hover { background: #16a34a; }
.case-res-head {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 13px;
}
.verdict-pill {
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 11.5px;
  font-weight: 800;
}
.v-ac { background: #dcfce7; color: #166534; }
.v-done { background: #fef3c7; color: #92400e; }
.v-wa { background: #fee2e2; color: #b91c1c; }
.v-tle { background: #fef3c7; color: #b45309; }
.v-re { background: #f3e8ff; color: #7e22ce; }

.hack-input-block label, .diff-grid label {
  display: block;
  font-size: 11.5px;
  color: #64748b;
  margin-bottom: 3px;
}
.hack-input-block pre, .diff-grid pre, .stderr-box {
  padding: 8px 10px;
  border-radius: 8px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  font-size: 12px;
  overflow-x: auto;
  white-space: pre-wrap;
}
.diff-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}
.stderr-box { background: #fef2f2; border-color: #fecaca; color: #991b1b; }

.samples-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.samples-head h3 { font-size: 14.5px; font-weight: 700; color: #0f172a; }
.samples-list { display: grid; gap: 10px; }
.sample-item {
  padding: 11px 12px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  display: grid;
  gap: 8px;
}
.sample-item-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12.5px;
  font-weight: 650;
  color: #334155;
}
.del-btn { color: #94a3b8; padding: 3px; border-radius: 6px; }
.del-btn:hover { color: #dc2626; background: #fee2e2; }
.sample-io-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
.sample-io-grid label {
  display: grid;
  gap: 4px;
  font-size: 12px;
  color: #64748b;
}
.sample-io-grid textarea {
  font-size: 12.5px;
  padding: 8px 10px;
  border-radius: 8px;
  background: #ffffff;
  border: 1px solid #cbd5e1;
  resize: vertical;
}
</style>

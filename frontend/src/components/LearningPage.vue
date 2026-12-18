<script setup lang="ts">
import { computed, nextTick, ref, onUnmounted, watch } from 'vue'
import {
  Brain,
  History,
  Lightbulb,
  RefreshCw,
  Sparkles,
  ExternalLink,
  CheckCircle2,
  CircleHelp,
  ArrowRight,
  FlaskConical,
} from 'lucide-vue-next'
import { api } from '../api'
import { resourcesFor } from '../diagnosticResources'
import type { AppState, Assessment, ChallengeResult } from '../types'
interface Question {
  id: string
  route: string
  topic: string
  prompt: string
  options: string[]
  hintCount: number
  source: 'ai' | 'local'
}
interface Challenge {
  id: string
  title: string
  topic: string
  description: string
  code: string
  fixes: string[]
}
const props = defineProps<{ state: AppState; initialQuestion?: string }>()
const emit = defineEmits<{ update: [state: AppState]; route: [names: string[]]; memory: []; settings: [] }>()
const catalog = ref<{ questions: Question[]; challenges: Challenge[] }>({
  questions: [],
  challenges: [],
})
const route = ref<string>(history.state?.diagnosticRoute === 'algorithms' ? 'algorithms' : 'foundation')
const answers = ref<Record<string, number>>({})
const hints = ref<Record<string, string>>({})
const results = ref<Record<string, Assessment>>({})
const result = computed(() => results.value[route.value])
const reviewCount = computed(() => result.value?.items.filter(i => !i.correct || i.hintLevel > 0).length ?? 0)
const quiz = ref<HTMLElement>()
const challengePanel = ref<HTMLElement>()
const busy = ref('')
const quizLocked = computed(() => !!busy.value || !!result.value)
const error = ref('')
const failed = ref('')
const challenge = ref('binary')
const numbers = ref('3')
const target = ref(3)
const fix = ref(-1)
const explanation = ref('')
const challengeResult = ref<ChallengeResult | null>(null)
watch([numbers, target, fix, explanation, challenge], () => {
  challengeResult.value = null
})
let mounted = true
onUnmounted(() => {
  mounted = false
})
const questions = computed(() =>
  catalog.value.questions.filter((item) => item.route === route.value),
)
const answered = computed(() => questions.value.filter(q => answers.value[q.id] !== undefined).length)
const selectedChallenge = computed(() =>
  catalog.value.challenges.find((item) => item.id === challenge.value),
)
async function run(name: string, action: () => Promise<void>) {
  if (busy.value) return
  busy.value = name
  error.value = ''
  failed.value = ''
  try {
    await action()
  } catch (failure) {
    if (mounted) {
      failed.value = name
      error.value = failure instanceof Error ? failure.message : '请求失败，请重试'
    }
  } finally {
    if (mounted) busy.value = ''
  }
}
type Change = 'local' | 'generate' | 'resume'
const aiPanel = ref(false)
const aiMode = ref<'review' | 'explore'>('review')
const pending = ref<Change>()
const latest = ref<Record<string, string>>({})
const canGenerate = computed(() => !props.state.demo && props.state.aiConfigured)
const modelCount = computed(() => questions.value.filter(q => q.source === 'ai').length)
const canResume = computed(() => !!latest.value[route.value] && latest.value[route.value] !== questions.value[0]?.id)
function closeOptions() {
  aiPanel.value = false
  pending.value = undefined
  if (['generate', 'resume', 'replace'].includes(failed.value)) failed.value = ''
}
function toggleAI() {
  if (aiPanel.value) closeOptions()
  else {
    closeOptions()
    aiPanel.value = true
  }
}
function chooseRoute(name: string) {
  route.value = name
  closeOptions()
  // Consume a one-time recall link. Reloading is always free, even after an AI sheet.
  history.replaceState({ ...history.state, diagnosticRoute: name, diagnosticAfter: questions.value[0]?.id }, '', '#learning')
}

function load(ignoreFocus = false) {
  run('load', async () => {
    const params = new URLSearchParams()
    const focus = ignoreFocus ? '' : props.initialQuestion
    if (focus) params.set('focus', focus)
    else if (history.state?.diagnosticAfter) params.set('after', history.state.diagnosticAfter)
    const data = await api<typeof catalog.value & { latest: Record<string, string> }>('/learning' + (params.size ? '?' + params : ''))
    if (!mounted) return
    catalog.value = data
    latest.value = data.latest ?? {}
    const target = data.questions.find(q => q.id === focus)
    chooseRoute(target?.route ?? route.value)
    if (target) {
      await nextTick()
      const item = document.getElementById('question-' + target.id)
      item?.focus({ preventScroll: true })
      item?.scrollIntoView({ block: 'start' })
    }
  })
}
load()

function replaceSet(change: Change = 'local') {
  if (busy.value || !questions.value.length) return
  if (change === 'generate' && !canGenerate.value) return
  if (change !== 'generate' && answered.value && !result.value && pending.value !== change) {
    closeOptions()
    pending.value = change
    return
  }
  const name = route.value
  const previous = questions.value
  const fromResult = !!result.value
  run(change === 'local' ? 'replace' : change, async () => {
    const params = new URLSearchParams({ route: name })
    if (change === 'resume') params.set('focus', latest.value[name])
    else params.set('after', previous[0].id)
    type Sheet = { questions: Question[]; latest?: Record<string, string> }
    const data = change === 'generate'
      ? await api<Sheet>('/learning/generate', 'POST', { route: name, after: previous[0].id, mode: aiMode.value })
      : await api<Sheet>('/learning?' + params)
    if (!mounted) return
    const incoming = data.questions.filter(q => q.route === name)
    if (incoming.length !== previous.length || incoming.some(q => previous.some(old => old.id === q.id))) {
      throw new Error('暂未获取到新题，原有作答已保留，请重试。')
    }
    if (data.latest) latest.value = data.latest
    if (change === 'generate') latest.value[name] = incoming[0].id
    // Keep the other route and the counterexample editor intact until a new set is ready.
    delete results.value[name]
    for (const question of previous) {
      delete answers.value[question.id]
      delete hints.value[question.id]
    }
    catalog.value.questions = [...catalog.value.questions.filter(q => q.route !== name), ...incoming]
    chooseRoute(name)
    await nextTick()
    quiz.value?.focus({ preventScroll: true })
    if (fromResult || change !== 'local') quiz.value?.scrollIntoView({ block: 'start' })
  })
}
function hint(id: string) {
  run(id, async () => {
    const data = await api<{ state: AppState; hint: string }>('/learning/hint', 'POST', {
      revision: props.state.revision,
      questionId: id,
    })
    if (mounted) {
      emit('update', data.state)
      hints.value[id] = data.hint
    }
  })
}
function assess() {
  if (quizLocked.value) return
  run('assess', async () => {
    const selected = Object.fromEntries(questions.value.map(q => [q.id, answers.value[q.id]]))
    const data = await api<{ state: AppState; result: Assessment }>(
      '/learning/assessment',
      'POST',
      { revision: props.state.revision, route: route.value, answers: selected },
    )
    if (mounted) {
      emit('update', data.state)
      results.value[route.value] = data.result
      closeOptions()
      await nextTick()
      quiz.value?.querySelector<HTMLElement>('.assessment-result')?.focus()
    }
  })
}
function chooseChallenge(id: string) {
  if (id === challenge.value || busy.value) return
  challenge.value = id
  numbers.value =
    challenge.value === 'overflow'
      ? '1000000000, 1000000000, 1000000000'
      : challenge.value === 'average'
        ? '1, 2'
        : '3'
  target.value = 3
  fix.value = -1
  explanation.value = ''
  challengeResult.value = null
}
function verify() {
  run('challenge', async () => {
    if (fix.value < 0 || !explanation.value.trim()) throw new Error('请选择修复方式并填写解释')
    const parts = numbers.value.trim().split(/[\s,，]+/)
    if (parts.some((part) => !/^-?\d+$/.test(part)))
      throw new Error('数组请填写整数，使用逗号或空格分隔')
    const data = await api<{ state: AppState; result: ChallengeResult }>(
      '/learning/challenge',
      'POST',
      {
        revision: props.state.revision,
        challengeId: challenge.value,
        numbers: parts.map(Number),
        target: target.value,
        fix: fix.value,
        explanation: explanation.value,
      },
    )
    if (mounted) {
      emit('update', data.state)
      challengeResult.value = data.result
      await nextTick()
      challengePanel.value?.querySelector<HTMLElement>('.assessment-result')?.focus()
    }
  })
}
</script>

<template>
  <div v-if="failed === 'load'" class="notice error" role="alert">
    {{ error }} <button type="button" class="text-button" @click="load()">重试</button>
    <button v-if="initialQuestion" type="button" class="text-button" @click="load(true)">打开新题组</button>
  </div>
  <div v-else-if="busy === 'load' && !catalog.questions.length" class="notice" role="status">正在读取理解题与反例挑战…</div>

  <div v-else class="learning-layout" role="tabpanel" aria-labelledby="ability-learning">
    <section ref="quiz" class="panel assessment-panel quiz" aria-label="理解题诊断" tabindex="-1">
      <div class="panel-heading">
        <h2><Brain :size="20" />理解题诊断</h2>
        <div class="progress" role="status">
          <span>已答 {{ answered }} / {{ questions.length }}</span>
          <span class="segments" aria-hidden="true">
            <i v-for="q in questions" :key="q.id" :class="{ filled: answers[q.id] !== undefined }" />
          </span>
        </div>
      </div>
      <div class="route-row">
        <div class="routes" role="group" aria-label="诊断路线">
          <button type="button" :aria-pressed="route === 'foundation'" :disabled="!!busy" @click="chooseRoute('foundation')">编程与基础算法</button>
          <button type="button" :aria-pressed="route === 'algorithms'" :disabled="!!busy" @click="chooseRoute('algorithms')">算法进阶</button>
        </div>
        <div class="quiz-tools">
          <button class="text-button ai-trigger" type="button" :disabled="!!busy || !!pending" :aria-expanded="aiPanel"
            aria-controls="diagnostic-ai" @click="toggleAI"><Sparkles :size="15" />AI 出题</button>
          <button class="text-button" type="button" :disabled="!!busy || !!pending" @click="replaceSet()">
            <RefreshCw :size="15" />{{ busy === 'replace' ? '正在换题…' : '换一组' }}
          </button>
          <button class="text-button jump" type="button" @click="challengePanel?.focus()">反例挑战 ↓</button>
        </div>
      </div>
      <div v-if="aiPanel" id="diagnostic-ai" class="ai-options" role="group" aria-label="AI 出题设置">
        <template v-if="canGenerate">
          <div class="ai-choice" role="group" aria-label="出题方式">
            <button type="button" :disabled="!!busy" :aria-pressed="aiMode === 'review'" @click="aiMode = 'review'">优先补弱</button>
            <button type="button" :disabled="!!busy" :aria-pressed="aiMode === 'explore'" @click="aiMode = 'explore'">拓展新专题</button>
          </div>
          <p>{{ aiMode === 'review' ? '优先练近期答错、用过提示或确认过错因的专题，最多选两个，其余练新专题。' : '尽量避开最近练过的专题，轮换代码跟踪、反例和算法选择等题型。' }}</p>
          <p class="ai-budget">生成和复核最多调用模型两次，可能产生费用。只发送路线、能力档位、专题和出题要求，复核时发送新题和打乱后的选项。</p>
          <p v-if="!result && answered" class="ai-warning">新题就绪后会清空当前 {{ answered }} 道未提交的作答。</p>
          <div class="ai-actions">
            <button class="button primary" type="button" :disabled="!!busy" @click="replaceSet('generate')">
              <Sparkles :size="15" />{{ busy === 'generate' ? '正在生成并复核…' : '生成 6 道题' }}
            </button>
            <span v-if="busy === 'generate'" role="status">旧题会保留到新题通过检查。</span>
            <button v-else type="button" class="text-button" @click="closeOptions">取消</button>
          </div>
        </template>
        <template v-else>
          <p>{{ state.demo ? '登录个人账号后可以使用自己的模型出题。' : '先在个人设置中配置 DeepSeek 或兼容模型，就能根据近期错题生成新题。' }}普通换题始终免费。</p>
          <button class="text-button" type="button" @click="emit('settings')">{{ state.demo ? '登录个人账号' : '去配置模型' }} <ArrowRight :size="14" /></button>
        </template>
      </div>
      <div v-if="pending" class="switch-confirm" role="group" aria-label="确认换题">
        <span>本组已答 {{ answered }} 题，换题后未提交的答案会清空。</span>
        <button type="button" class="text-button" :disabled="!!busy" @click="closeOptions">继续作答</button>
        <button type="button" class="button outline" :disabled="!!busy" @click="replaceSet(pending)">确认换题</button>
      </div>
      <p v-if="['replace', 'generate', 'resume'].includes(failed)" class="notice error" role="alert">{{ error }}</p>
      <div class="set-info">
        <p v-if="modelCount" class="learning-description">
          <strong>AI 出题 {{ modelCount }} 道</strong><template v-if="modelCount < questions.length"> · 本地补充 {{ questions.length - modelCount }} 道</template>
          · 已打乱选项复核，仍可能有误。
        </p>
        <p v-else-if="!result" class="learning-description">本地出题 · 刷新免费换题，提交后查看解析和实战题。</p>
        <button v-if="canResume" type="button" class="text-button" :disabled="!!busy || !!pending" @click="replaceSet('resume')">
          <History :size="14" />上次 AI 题
        </button>
      </div>

      <form @submit.prevent="assess">
        <article v-for="(question, index) in questions" :id="'question-' + question.id" :key="question.id"
          class="diagnostic-question" tabindex="-1">
          <div class="diagnostic-title">
            <span class="number">{{ index + 1 }}</span>
            <h3 :id="'prompt-' + question.id">{{ question.prompt }}</h3>
            <small>{{ modelCount && question.source === 'local' ? '本地 · ' : '' }}{{ question.topic }}</small>
          </div>
          <fieldset class="diagnostic-options" :aria-labelledby="'prompt-' + question.id" :disabled="quizLocked">
            <label v-for="(option, optionIndex) in question.options" :key="optionIndex"
              :class="{ selected: answers[question.id] === optionIndex, correct: result?.items[index].answer === optionIndex }">
              <input v-model="answers[question.id]" :value="optionIndex" :name="question.id" type="radio" required />
              <span>{{ option }}</span>
              <CheckCircle2 v-if="result?.items[index].answer === optionIndex" :size="16" />
            </label>
          </fieldset>
          <template v-if="!result">
            <button type="button" class="text-button hint" :disabled="!!busy || (state.workspace.learningHints[question.id] || 0) >= question.hintCount"
              @click="hint(question.id)">
              <Lightbulb :size="15" />
              <template v-if="busy === question.id">读取提示中…</template>
              <template v-else-if="state.workspace.learningHints[question.id] >= question.hintCount">已用全部提示</template>
              <template v-else-if="state.workspace.learningHints[question.id]">继续提示（已用 {{ state.workspace.learningHints[question.id] }} 级）</template>
              <template v-else>给我一级提示</template>
            </button>
            <p v-if="failed === question.id" class="notice error" role="alert">{{ error }}</p>
            <p v-if="hints[question.id]" class="knowledge-hint" role="status">{{ hints[question.id] }}</p>
          </template>
          <div v-else class="answer-explanation">
            <strong :class="result.items[index].correct ? 'answer-correct' : 'answer-incorrect'">
              {{ result.items[index].correct ? '回答正确' : '需要再检查' }} · 正确选项 {{ question.options[result.items[index].answer] }}
            </strong>
            <p>{{ result.items[index].explanation }}</p>
            <div v-if="resourcesFor(question.topic)" class="follow-up">
              <a :href="resourcesFor(question.topic)?.lesson" target="_blank" rel="noopener noreferrer">
                OI Wiki · {{ question.topic }} <ExternalLink :size="12" />
              </a>
              <a :href="resourcesFor(question.topic)?.task" target="_blank" rel="noopener noreferrer">
                CSES · {{ resourcesFor(question.topic)?.title }} <ExternalLink :size="12" />
              </a>
            </div>
          </div>
        </article>
        <p v-if="failed === 'assess'" class="notice error" role="alert">{{ error }}</p>
        <button v-if="!result" class="button primary" :disabled="!!busy || !questions.length" type="submit">
          {{ busy === 'assess' ? '正在保存' : '提交诊断并查看解释' }}<ArrowRight :size="15" />
        </button>
      </form>

      <div v-if="result" class="assessment-result" tabindex="-1" role="status">
        <h3>本次理解题答对 {{ result.correct }} / {{ result.total }}</h3>
        <p>其中 {{ result.items.filter(item => item.hintLevel > 0).length }} 题使用过提示。</p>
        <div class="tag-list">
          <span v-for="name in result.suggestedTopics" :key="name">{{ name }}</span>
        </div>
        <div v-if="reviewCount" class="diagnostic-recall">
          <p>有 {{ reviewCount }} 道题答错或看过提示。独立答对原题后，教练会停止这道题的提醒。</p>
          <button type="button" class="text-button" @click="emit('memory')">去今日回想 <ArrowRight :size="14" /></button>
        </div>
        <div class="actions">
          <button class="button outline" type="button" @click="emit('route', result.suggestedTopics)">根据诊断设置训练专题</button>
          <button class="text-button" type="button" :disabled="!!busy" @click="replaceSet()">开始新一轮作答</button>
        </div>
      </div>
    </section>

    <div class="learning-side">
      <section ref="challengePanel" class="panel assessment-panel challenge" aria-label="代码验证挑战" tabindex="-1">
        <div class="panel-heading">
          <h2><FlaskConical :size="20" />代码验证挑战</h2>
          <span class="small-text muted">已验证 {{ state.workspace.challenges.length }} 次</span>
        </div>
        <select aria-label="选择反例挑战" :value="challenge" :disabled="!!busy" @change="chooseChallenge(($event.target as HTMLSelectElement).value)">
          <option v-for="item in catalog.challenges" :key="item.id" :value="item.id">{{ item.title }}</option>
        </select>
        <template v-if="selectedChallenge">
          <p class="learning-description">{{ selectedChallenge.description }}</p>
          <pre class="challenge-code"><code>{{ selectedChallenge.code }}</code></pre>
          <form @submit.prevent="verify">
            <fieldset :disabled="!!busy">
              <div :class="{ 'binary-input': challenge === 'binary' }">
                <label>构造测试数组<input v-model="numbers" required placeholder="用逗号或空格分隔整数" /></label>
                <label v-if="challenge === 'binary'">查找目标<input v-model.number="target" type="number" required /></label>
              </div>
              <label>你认为应该怎样修复
                <select v-model.number="fix" required>
                  <option disabled :value="-1">选择一种修复方式</option>
                  <option v-for="(option, index) in selectedChallenge.fixes" :key="index" :value="index">{{ option }}</option>
                </select>
              </label>
              <label>解释为什么这组输入能暴露问题
                <textarea v-model="explanation" required maxlength="1500" rows="3" placeholder="写出预期结果、程序结果与导致差异的原因" />
              </label>
              <p v-if="failed === 'challenge'" class="notice error" role="alert">{{ error }}</p>
              <button class="button primary" type="submit">
                {{ busy === 'challenge' ? '正在验证' : '验证反例并保存' }}<ArrowRight :size="15" />
              </button>
            </fieldset>
          </form>
          <div v-if="challengeResult" class="assessment-result" tabindex="-1" role="status">
            <h3>
              <CheckCircle2 v-if="challengeResult.counterexample" :size="18" /><CircleHelp v-else :size="18" />
              {{ challengeResult.counterexample ? '反例已验证' : '这组数据没有暴露差异' }}
            </h3>
            <div class="verification-outputs">
              <div><small>预设缺陷程序</small><strong>{{ challengeResult.buggyOutput }}</strong></div>
              <div><small>参考实现</small><strong>{{ challengeResult.referenceOutput }}</strong></div>
            </div>
            <p>{{ challengeResult.correctFix ? '所选修复方式与预设参考方案一致。' : '请再次检查修复选项，反例记录和说明已经保存。' }}</p>
            <p>按预设程序的固定规则验证，文字解释仅作个人复盘。</p>
          </div>
        </template>
        <button type="button" class="text-button jump" @click="quiz?.focus()">返回理解题 ↑</button>
      </section>

      <section v-if="state.workspace.assessments.length" class="panel assessment-panel" aria-label="最近的诊断记录">
        <div class="panel-heading">
          <h2><History :size="18" />最近的诊断记录</h2>
          <span class="small-text muted">已保存 {{ state.workspace.assessments.length }} 次</span>
        </div>
        <div v-for="item in [...state.workspace.assessments].reverse().slice(0, 5)" :key="item.id" class="assessment-history">
          <span>{{ item.route === 'foundation' ? '基础路线' : '算法进阶' }}{{ item.items[0]?.questionId.startsWith('ai-') ? ' · AI' : '' }}</span>
          <strong>{{ item.correct }} / {{ item.total }}</strong>
          <small>{{ new Date(item.createdAt).toLocaleString('zh-CN') }}</small>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.learning-layout {
  --teal: color-mix(in srgb, #078678 72%, var(--ink));
  --tint: color-mix(in srgb, var(--teal) 7%, var(--surface-subtle));
  --warm: color-mix(in srgb, #e48a1c 60%, var(--ink));
  display: grid;
  grid-template-columns: minmax(0, 1.7fr) minmax(352px, 1fr);
  align-items: start;
  gap: 18px;
  color: var(--ink);
  overflow-wrap: anywhere;
}
:root[data-theme='dark'] .learning-layout {
  --teal: #6cdbc7;
  --warm: #fdba74;
  color-scheme: dark;
}
.learning-side { min-width: 0; display: grid; grid-template-columns: minmax(0, 1fr); gap: 18px; }
.assessment-panel { min-width: 0; padding: 22px 24px; scroll-margin-top: 76px; }
.panel-heading { margin-bottom: 16px; }
.panel-heading h2 svg, .answer-correct { color: var(--teal); }
.challenge h2 svg { color: color-mix(in srgb, #8471ed 80%, var(--ink)); }
.progress, .segments, .route-row, .routes, .actions, .assessment-history, .assessment-result h3 {
  display: flex; align-items: center; gap: 10px; flex-wrap: wrap;
}
.progress { font-size: 13px; font-weight: 600; color: var(--teal); font-variant-numeric: tabular-nums; }
.segments { gap: 4px; }
.segments i { width: 15px; height: 5px; border-radius: 4px; background: var(--border-strong); }
.segments .filled { background: var(--teal); }
.route-row { justify-content: space-between; }
.quiz-tools, .switch-confirm { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
.quiz-tools .text-button { padding-inline: 0; color: var(--teal); }
.quiz-tools .ai-trigger {
  border: 1px solid color-mix(in srgb, var(--teal) 24%, var(--border)); border-radius: 9px;
  background: var(--tint); padding: 7px 11px;
}
.quiz-tools .ai-trigger[aria-expanded="true"], .ai-choice button[aria-pressed="true"] {
  color: var(--surface); background: var(--teal); border-color: var(--teal);
}
.ai-options { margin-top: 14px; padding: 14px; background: var(--tint); border: 1px solid var(--border); border-radius: 12px; }
.ai-options p { margin: 6px 0; color: var(--ink-soft); font-size: 13px; line-height: 1.65; }
.ai-options .ai-budget, .ai-actions span { color: var(--muted); font-size: 12px; }
.ai-options .ai-warning { color: var(--warm); }
.ai-actions, .ai-choice, .set-info, .follow-up { display: flex; gap: 8px 12px; align-items: center; flex-wrap: wrap; }
.ai-actions, .follow-up { margin-top: 10px; }
.ai-actions .primary { font-size: 13px; padding: 8px 13px; }
.ai-choice { gap: 5px; margin-bottom: 8px; }
.ai-choice button {
  padding: 6px 10px; border: 1px solid var(--border); border-radius: 8px;
  background: var(--surface); color: var(--ink-soft); font-size: 13px; font-weight: 600;
}
.set-info { justify-content: space-between; gap: 4px 10px; }
.set-info .text-button, .follow-up a, .set-info strong { color: var(--teal); font-weight: 650; font-size: 12.5px; }
.set-info .text-button { margin-top: 8px; padding: 3px 0; }
.follow-up a { display: inline-flex; gap: 4px; align-items: center; overflow-wrap: anywhere; text-decoration: none; }
.follow-up a:hover { text-decoration: underline; }
.diagnostic-question h3, .diagnostic-options label span, .answer-explanation p { white-space: pre-wrap; overflow-wrap: anywhere; }
.switch-confirm { margin-top: 12px; padding: 10px 12px; background: var(--tint); border-radius: 10px; font-size: 13px; }
.switch-confirm span { flex: 1 1 180px; }
.routes { gap: 5px; }
.routes button {
  padding: 7px 13px; background: var(--surface-subtle); border: 1px solid var(--border); border-radius: 9px;
  color: var(--ink-soft); font-size: 13px; font-weight: 600;
}
.routes button[aria-pressed="true"] { background: var(--ink); color: var(--bg); border-color: transparent; }
.routes button:hover:not(:disabled) { border-color: var(--ink); }
.learning-description, .diagnostic-title h3 { text-wrap: pretty; }
.challenge .learning-description { text-wrap: balance; }
.learning-description { margin: 12px 0 16px; font-size: 13px; color: var(--muted); line-height: 1.7; }
.jump { display: none; padding-inline: 0; color: var(--teal); }
.diagnostic-question { padding: 20px 0 16px; border-top: 1px solid var(--border); scroll-margin-top: 82px; }
.diagnostic-title { display: grid; grid-template-columns: auto 1fr auto; gap: 10px; align-items: start; }
.number {
  display: inline-grid; place-items: center; height: 24px; min-width: 24px; border-radius: 7px;
  font-size: 13px; font-weight: 700; background: var(--tint); color: var(--teal);
}
.diagnostic-title h3 { font-size: 15.5px; line-height: 1.65; font-weight: 650; }
.diagnostic-title small, .tag-list span {
  color: var(--ink-soft); background: var(--accent-soft); padding: 2px 8px; border-radius: 6px; font-size: 12px;
}
fieldset { min-width: 0; border: 0; padding: 0; margin: 0; }
.diagnostic-options {
  display: grid; grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 9px; margin: 13px 0 6px 34px;
}
.diagnostic-options label {
  min-width: 0; min-height: 44px; display: flex; flex-direction: row; align-items: center; gap: 10px;
  color: var(--ink-soft); background: var(--surface); border: 1px solid var(--border-strong);
  border-radius: 10px; padding: 9px 13px; line-height: 1.55; font-size: 14px; font-weight: 500; cursor: pointer;
}
.diagnostic-options input[type="radio"] {
  width: 16px; height: 16px; flex: 0 0 16px; margin: 0; padding: 0; cursor: inherit;
  accent-color: var(--teal); box-shadow: none; scroll-margin-top: 140px;
}
.assessment-result:focus-visible, .diagnostic-question:focus-visible,
.diagnostic-options label:has(input:focus-visible), .routes button:focus-visible, .text-button:focus-visible {
  outline: 2px solid var(--teal); outline-offset: 2px;
}
@media (hover: hover) {
  .diagnostic-options:enabled label:hover { border-color: var(--teal); }
}
.diagnostic-options label.selected, .diagnostic-options label.correct {
  border-color: var(--teal); background: var(--tint); color: var(--teal); font-weight: 650;
}
.diagnostic-options label.correct svg { margin-left: auto; }
.diagnostic-options:disabled label { cursor: default; }
.diagnostic-question:has(.answer-incorrect) .selected {
  color: var(--warm); border-color: var(--warm); background: color-mix(in srgb, var(--warm) 7%, var(--surface));
}
.hint { margin-left: 30px; padding: 4px; color: var(--muted); font-size: 12.5px; font-weight: 550; }
.knowledge-hint, .answer-explanation {
  margin: 8px 0 0 34px; padding: 11px 14px; color: var(--ink-soft);
  border-radius: 9px; font-size: 13.5px; line-height: 1.7; background: var(--surface-subtle);
}
.knowledge-hint { background: color-mix(in srgb, var(--warm) 9%, var(--surface)); }
.answer-incorrect { color: var(--warm); }
.challenge fieldset { display: grid; gap: 13px; }
.challenge label { display: grid; min-width: 0; gap: 5px; font-size: 13px; font-weight: 600; color: var(--ink-soft); }
.challenge select, .challenge input, .challenge textarea { min-width: 0; font-size: 13.5px; font-weight: 400; }
.challenge > select { font-weight: 600; background-color: var(--surface-subtle); }
.challenge-code {
  display: block; max-width: 100%; overflow-x: auto; background: #122038; color: #d7e4f5;
  border-radius: 12px; margin: 0 0 16px; padding: 15px; font-size: 12.5px; line-height: 1.75;
}
.challenge-code code { font-family: 'Cascadia Code', Consolas, monospace; }
.binary-input { display: grid; grid-template-columns: minmax(0, 1fr) 33%; gap: 12px; }
.assessment-result { border-radius: 12px; padding: 16px; display: grid; gap: 9px; color: var(--ink-soft); background: var(--tint); font-size: 13.5px; }
.assessment-result h3 { font-size: 16px; color: var(--ink); }
.tag-list { display: flex; flex-wrap: wrap; gap: 6px; }
.actions .button.outline { color: var(--ink); background: var(--surface); }
.diagnostic-recall .text-button { color: var(--teal); padding-inline: 0; margin-top: 4px; }
.challenge .assessment-result { margin-top: 14px; }
.verification-outputs { display: grid; gap: 8px; grid-template-columns: repeat(2, minmax(0,1fr)); }
.verification-outputs div { padding: 8px 12px; background: var(--surface); border-radius: 8px; }
.verification-outputs strong { display: block; font-size: 16px; }
.assessment-history { gap: 6px 12px; padding: 12px 0; border-top: 1px solid var(--border); font-size: 14px; }
.assessment-history:last-child { padding-bottom: 0; }
.assessment-history strong { color: var(--teal); }
.assessment-history small { color: var(--muted); margin-left: auto; }
@media (min-width: 1051px) {
  .learning-side { align-self: stretch; align-content: start; display: flex; flex-direction: column; }
  .learning-side > section:last-child:not(.challenge) { position: sticky; top: 72px; }
}
@media (max-width: 1050px) {
  .learning-layout { grid-template-columns: minmax(0, 1fr); }
  .jump { display: inline-flex; }
  .challenge .jump { margin-top: 12px; }
}
@media (max-width: 660px) {
  .assessment-panel { padding: 16px; }
  .segments { display: none; }
  .quiz-tools { width: 100%; justify-content: space-between; }
  .diagnostic-title { grid-template-columns: auto 1fr; gap: 6px 9px; }
  .diagnostic-title h3 { font-size: 15px; text-wrap: balance; }
  .diagnostic-title small { grid-column: 2; justify-self: start; }
  .diagnostic-question { scroll-margin-top: 164px; }
  .diagnostic-options { grid-template-columns: minmax(0, 1fr); margin-left: 0; gap: 7px; }
  .hint, .answer-explanation, .knowledge-hint { margin-left: 0; }
  .quiz .button { width: 100%; }
  .routes button { padding: 6px 9px; }
}
</style>

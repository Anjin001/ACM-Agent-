import type {
  Feedback, Observation, PracticeEvidence, PracticeSnapshot, Problem, ProblemNote, ProblemRun, Workspace,
} from '../types'
import { outcomeLabel } from './review'

export const verdicts: Record<string, string> = {
  WRONG_ANSWER: 'WA', TIME_LIMIT_EXCEEDED: 'TLE', RUNTIME_ERROR: 'RE', MEMORY_LIMIT_EXCEEDED: 'MLE',
  COMPILATION_ERROR: 'CE', OK: 'AC', PRESENTATION_ERROR: 'PE', IDLENESS_LIMIT_EXCEEDED: 'ILE',
  CHALLENGED: '被挑战', PARTIAL: '部分通过', TESTING: '判题中', PENDING: '等待判题',
}

export interface PracticeCase {
  id: string
  code: string
  title: string
  problem?: Problem
  run?: ProblemRun
  feedback: Feedback[]
  memo?: ProblemNote
  sessions: { key: string; value: PracticeSnapshot }[]
  patterns: Observation[]
  at: number
  passed: boolean
  inProgress: boolean
  canQuote: boolean
  relevant: boolean
  status: string
  subject: string
  trail: string[]
}

function time(value?: string) {
  return value ? Date.parse(value) || 0 : 0
}

export function causeText(f?: Feedback) {
  if (!f) return ''
  // New practice drafts and unchecked guesses must not be displayed as confirmed causes.
  return (f.confirmedCause ?? f.mistakeNote ?? '').trim()
}

export interface TraceNotice { problemId: string; taskId: string; updated: number; pending: boolean; analyzing?: boolean }

export function buildCases(w: Workspace, problems: Record<string, Problem>, evidence: PracticeEvidence | null,
                           observations: Observation[], traces: TraceNotice[] = []): PracticeCase[] {
  const map = new Map<string, PracticeCase>()
  function row(id: string, problem?: Problem | null) {
    const seen = map.get(id)
    if (seen) return seen
    const p = problems[id] || problem || undefined
    const c: PracticeCase = {
      id, code: p?.code || id, title: p?.title || '', problem: p, feedback: [], sessions: [], patterns: [],
      at: 0, passed: false, inProgress: false, canQuote: true, relevant: false, status: '', subject: '', trail: [],
    }
    map.set(id, c)
    return c
  }
  for (const run of evidence?.attempts ?? []) row(run.problemId, run.problem).run = run
  for (const f of w.feedback) row(f.problemId).feedback.push(f)
  for (const n of Object.values(w.problemNotes || {})) row(n.problemId).memo = n
  for (const [key, value] of Object.entries(w.practices || {})) row(value.problemId).sessions.push({ key, value })
  const traced = new Map<string, number>()
  for (const item of traces) {
    if (!problems[item.problemId] && !map.has(item.problemId)) continue
    row(item.problemId)
    traced.set(item.problemId, Math.max(traced.get(item.problemId) || 0, item.updated))
  }
  for (const o of observations) {
    if (!o.cause || o.kind !== 'error_pattern') continue
    for (const id of new Set(o.evidence.filter(e => e.role === 'example').map(e => e.problemId))) {
      const item = map.get(id)
      if (!item) continue
      if (!o.active || o.status === 'stable') item.canQuote = false
      else item.patterns.push(o)
    }
  }
  for (const c of map.values()) {
    c.feedback.sort((a, b) => time(b.createdAt) - time(a.createdAt))
    c.sessions.sort((a, b) => (b.value.startedAt || 0) - (a.value.startedAt || 0))
    const f = c.feedback[0]
    const session = c.sessions[0]?.value
    const open = c.sessions.some(s => !s.value.finishedAt)
    c.inProgress = open
    if (!c.title) c.title = session?.title || '题库暂未收录'
    const latestReview = time(f?.createdAt)
    const cfTime = (c.run?.lastAt ?? 0) * 1000
    c.at = Math.max(traced.get(c.id) || 0, cfTime, latestReview, time(c.memo?.createdAt), session?.startedAt || 0)
    c.trail = c.run?.trail || session?.submissions?.map(s => s.verdict) || []
    const cfLatest = !!c.run && cfTime > latestReview
    c.passed = !open && (cfLatest ? !!c.run?.accepted : !!f && ['assisted', 'editorial', 'unverified', 'independent'].includes(f.outcome))
    c.status = open ? '练习中' : cfLatest
      ? (c.run?.accepted ? ((c.run?.errors ?? 0) > 0 ? '改后 AC' : 'CF 已通过') : '未见 AC')
      : f?.outcome === 'stuck' ? '仍在探索' : f?.outcome === 'unverified' ? '待确认' : f ? outcomeLabel(f.outcome) : '已记录'
    const priority = (o: Observation) => (o.sourceId === c.memo?.id ? 4 : o.sourceId === f?.id ? 2 : 0) + Number(o.status !== 'stable')
    c.patterns.sort((a, b) => priority(b) - priority(a))
    c.subject = c.memo?.topic || f?.confirmedTopic || c.patterns[0]?.topic || c.problem?.tags[0] || ''
    c.relevant = !!(traced.has(c.id) || open || c.memo || c.patterns.length || c.run?.errors || c.feedback.some(item =>
      item.outcome !== 'independent' || causeText(item) || item.mistakeNote?.trim()) ||
      session?.reports?.some(r => r.kind !== 'statement') || (!c.run && c.trail.some(v => v !== 'OK')))
  }
  return [...map.values()].sort((a, b) => b.at - a.at || a.code.localeCompare(b.code))
}

const topicChecks: Record<string, string> = {
  '二分': '把判定结果写成一排真和假。试全真、全假、只在最后一个位置翻转，核对返回的是哪一侧。',
  '二分答案': '枚举小范围内的全部答案，打印每个值的判定结果，检查单调性和临界值是否满足条件。',
  '双指针': '只保留两个元素，分别试窗口刚好合法和刚好不合法，核对左右指针移动时删掉的值。',
  '动态规划': '先手算规模为 1 和 2 的状态，把程序每轮的状态打印出来，找到第一次偏离的位置。',
  '背包DP': '只放一件物品，容量取它重量的两倍。核对转移时是否意外重复取了这件物品。',
  '图论': '在题目允许的范围内画一张小图，逐步记录访问次序，核对方向、重边和不可达点。',
  '最短路': '造两条抵达同一点的路径，让较短的那条晚一点被发现。逐步检查距离是否更新。',
  '搜索': '只留一个起点和两个分支，手推访问标记何时写入、回溯时是否需要撤销。',
  '数据结构': '用短数组同步跑朴素实现和当前实现，按操作顺序核对第一次不同的查询结果。',
  '字符串': '试一段全相同字符和一段有重叠匹配的短串，逐位比较匹配位置与手算结果。',
  '计算几何': '固定前两点，让第三点分别在直线上、左侧和右侧，核对方向判断与精度处理。',
  '多项式与FFT': '先用两轮循环算一份小规模卷积，逐项比对，特别检查最高项和补零长度。',
  '组合计数': '把规模缩到能列出所有方案，逐个检查哪些方案没算到，哪些被算了两次。',
  '排序': '只保留三个元素，让其中两个主关键字相同，核对相等时的次序和比较函数。',
  '贪心': '给小规模数据枚举所有可行选择，对比贪心答案，找出第一个不同的决策。',
  '前缀和与差分': '只做一次单点操作和一次覆盖整个区间的操作，核对首尾两格与下标偏移。',
}

export function practiceCheck(item: PracticeCase) {
  const failure = [...item.trail].reverse().find(v => v !== 'OK' && verdicts[v])
  const topic = topicChecks[item.subject]
  if (topic && (failure === 'WRONG_ANSWER' || (!failure && item.relevant))) return topic
  switch (failure) {
    case 'WRONG_ANSWER': return '先写一个能手算的小输入，对比期望与实际输出，逐步缩到第一个出错的位置。'
    case 'TIME_LIMIT_EXCEEDED': return '把最大数据规模代入最内层循环，统计最坏情况下会执行多少次。'
    case 'RUNTIME_ERROR': return '用最小合法输入复现崩溃，检查首尾下标、除数和递归深度。'
    case 'MEMORY_LIMIT_EXCEEDED': return '按最大输入计算数组占用，再检查临时副本与每组数据释放的位置。'
    case 'COMPILATION_ERROR': return '用相同语言版本编译，先修第一条报错，再重新构建。'
    case 'PRESENTATION_ERROR': return '逐行比较输出，检查空格、换行与多余调试信息。'
  }
  if (item.passed && item.feedback[0]?.outcome === 'independent') return '换一道同专题的新题，看看能否再次独立找出关键条件。'
  if (item.passed) return '合上题解，独立写出关键步骤。再用一个没见过的样例验证。'
  return '写下当前解法应该满足的条件，手推一个最小样例，找到最先不符合预期的一步。'
}

export function problemQuestion(item: PracticeCase) {
  const f = item.feedback[0]
  const confirmed = item.patterns.flatMap(o => o.evidence)
    .filter(e => e.role === 'example' && e.problemId === item.id && e.feedbackId.startsWith('diag-'))
    .sort((a, b) => b.createdAt.localeCompare(a.createdAt))[0]
  const fact = item.canQuote ? item.memo?.text || causeText(f) || confirmed?.detail?.split('\n')[0] : ''
  const history = item.trail.map(v => verdicts[v] || v).join(' → ')
  const parts = [
    '帮我复盘 ' + item.code + ' ' + item.title + '。',
    history ? '判题记录为 ' + history + '。' : '',
    f ? '最近一次复盘为' + outcomeLabel(f.outcome) + '，用时 ' + f.minutes + ' 分钟。' : '',
    fact ? '我记录的卡点是「' + fact.slice(0, 400) + '」。' : '',
    '先给一个可以动手验证的最小用例或排查步骤。证据不够请先问我，不要直接给完整题解。',
  ]
  return parts.join('').slice(0, 1000)
}

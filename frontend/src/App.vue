<script setup lang="ts">
import { defineAsyncComponent, ref, computed, onMounted, onUnmounted, watch, nextTick } from 'vue'
import {
  Home,
  Compass,
  BarChart3,
  Zap,
  Sparkles,
  Settings2,
  ChevronsLeftRight,
  ArrowUpRight,
  ArrowRight,
  RefreshCw,
  SlidersHorizontal,
  Clock3,
  Target,
  Check,
  X,
  Plus,
  Undo2,
  CheckCircle2,
  CircleHelp,
  Link2,
  BookOpen,
  LoaderCircle,
  Download,
  Bookmark,
  Code2,
  CalendarDays,
  ListChecks,
  Play,
  Terminal,
  Flame,
  Minus,
  Square,
  Copy,
  ChevronDown,
  ChevronUp,
  MessageSquare,
  Sun,
  Moon,
  TrendingUp,
  TrendingDown,
  AlertTriangle,
  UserPlus,
} from 'lucide-vue-next'
import TaskList from './components/TaskList.vue'
import AbilityAssessment from './components/AbilityAssessment.vue'
import PracticeProfile from './components/PracticeProfile.vue'
import LearningPage from './components/LearningPage.vue'
import MemoryPanel from './components/MemoryPanel.vue'
import RecallPanel from './components/RecallPanel.vue'
import CoachSchedule from './components/CoachSchedule.vue'
import { outcomeLabel } from './utils/review'
import CodeWorkspace from './components/CodeWorkspace.vue'
import TimedAssessment from './components/TimedAssessment.vue'
import ProblemLibrary from './components/ProblemLibrary.vue'
import TopicsPage from './components/TopicsPage.vue'
import CfSyncPage from './components/CfSyncPage.vue'
import TopicPicker from './components/TopicPicker.vue'
import PracticeSession from './components/PracticeSession.vue'
import PlanTemplates from './components/PlanTemplates.vue'
import UpsolvingPanel from './components/UpsolvingPanel.vue'
const LocalRunnerPanel = defineAsyncComponent(() => import('./components/LocalRunnerPanel.vue'))
import CommandPaletteModal from './components/CommandPaletteModal.vue'
import ActivityHeatmap from './components/charts/ActivityHeatmap.vue'
import MaoGuaiCompanionCard from './components/MaoGuaiCompanionCard.vue'
import SlideDrawer from './components/SlideDrawer.vue'
import { api, ApiError } from './api'
import { modelUpdate, notifyTrace } from './utils/diagnosis'
import { cfRank, daysUntil } from './utils/cf'
import { QUICK_MISTAKES } from './utils/review'
import type { CapturedProblem, CompanionStatus, ToolchainsReport } from './desktop'
import type {
  AppState,
  Profile,
  Task,
  SyncJob,
  Problem,
  ProfileModel,
  MemoryPayload,
  RecallDeck,
  PlanTemplate,
  TemplateIntent,
  UpsolvingItem,
  PetView,
} from './types'

type MainView = 'coach' | 'home' | 'library' | 'ability' | 'practice'
type DrawerKind = 'upsolving' | 'runner' | 'coach' | 'templates' | 'settings' | null
type LibraryTab = 'catalog' | 'cf' | 'topics'
type CoachTab = 'journal' | 'workspace' | 'memory'
type TemplateDrawerTab = 'templates' | 'history'

const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const quickMistakes = QUICK_MISTAKES

const theme = ref<'light' | 'dark'>(
  (() => {
    try {
      return localStorage.getItem('xunlian:theme') === 'dark' ? 'dark' : 'light'
    } catch {
      return 'light'
    }
  })(),
)
watch(
  theme,
  (val) => {
    document.documentElement.dataset.theme = val
    try {
      localStorage.setItem('xunlian:theme', val)
    } catch {
      /* ignore */
    }
  },
  { immediate: true },
)
function toggleTheme() {
  theme.value = theme.value === 'dark' ? 'light' : 'dark'
}

const onboardingDismissed = ref(false)

const desktopMode = computed(() => !!window.xunlianDesktop?.isDesktop)
const isMaximized = ref(false)
const petVisible = ref(true)
const spotlightShortcut = ref('Alt+Space')
const commandPaletteOpen = ref(false)
const toolchains = ref<ToolchainsReport | null>(null)
const companionStatus = ref<CompanionStatus | null>(null)
const runnerProblem = ref<CapturedProblem | null>(null)

const state = ref<AppState | null>(null)
const topics = computed(() => state.value?.topics || [])
const libraryTopic = ref('all')
const libraryCompletion = ref('all')
const libraryMinRating = ref(0)
const libraryMaxRating = ref(0)
const libraryDrillLabel = ref('')

const view = ref<MainView>('home')
const drawer = ref<DrawerKind>(null)
const scheduleExpanded = ref(false)
const scheduleMode = ref<'list' | 'week'>('list')
const libraryTab = ref<LibraryTab>('catalog')
const coachTab = ref<CoachTab>('workspace')
const coachChat = ref<InstanceType<typeof CodeWorkspace>>()
async function discussRecall(topic: string, cause: string) {
  openCoach('workspace')
  await nextTick()
  coachChat.value?.discussRecall(topic, cause)
}
const journalSearch = ref('')
const journalStatus = ref('')
const confirmedChecks = ref<Record<string, boolean>>({})
const stalePlan = ref(false)
const quietPet = ref(localStorage.getItem('xunlian-quiet-pet') === 'yes')
watch(quietPet, (on) => localStorage.setItem('xunlian-quiet-pet', on ? 'yes' : 'no'))
const coachTabs = [
  { key: 'workspace', name: '对话与计划' },
  { key: 'memory', name: '长期记忆' },
  { key: 'journal', name: '复盘记录' },
] as const
const templateTab = ref<TemplateDrawerTab>('templates')
type AbilityTab = 'practice' | 'diagnosis' | 'learning' | 'timed'
const abilityTab = ref<AbilityTab>('practice')
const learningQuestion = ref('')
const profileSelection = ref('')
const profileReload = ref(0)
const practiceOrigin = ref<'home' | 'ability' | 'library'>('home')
const practiceTaskId = ref('')
const showStressOnEnter = ref(false)
const focusedTaskId = ref('')
const celebrateKey = ref(0)

function applyHash(rawHash: string) {
  const practiceMatch = rawHash.match(/^#practice\/([a-zA-Z0-9-]+)$/)
  if (practiceMatch) {
    practiceTaskId.value = practiceMatch[1]
    view.value = 'practice'
    drawer.value = null
    return
  }
  practiceTaskId.value = ''
  showStressOnEnter.value = false
  const h = rawHash.replace('#', '')
  const learning = h.match(/^learning(?:\/([a-zA-Z0-9-]+))?$/)
  learningQuestion.value = learning?.[1] ?? ''
  if (h === 'plan') {
    view.value = 'home'
    scheduleExpanded.value = true
    scheduleMode.value = 'week'
    drawer.value = null
  } else if (h === 'templates') {
    view.value = 'home'
    templateTab.value = 'templates'
    drawer.value = 'templates'
  } else if (h === 'runner') {
    drawer.value = 'runner'
  } else if (h === 'upsolving') {
    drawer.value = 'upsolving'
  } else if (h === 'topics') {
    view.value = 'library'
    libraryTab.value = 'topics'
    drawer.value = null
  } else if (h === 'cf') {
    view.value = 'library'
    libraryTab.value = 'cf'
    drawer.value = null
  } else if (h === 'library') {
    view.value = 'library'
    drawer.value = null
  } else if (learning) {
    view.value = 'ability'
    abilityTab.value = 'learning'
    drawer.value = null
  } else if (h === 'ability') {
    view.value = 'ability'
    abilityTab.value = 'practice'
    drawer.value = null
  } else if (['coach', 'code', 'memory', 'review'].includes(h)) {
    view.value = 'coach'
    coachTab.value = h === 'review' ? 'journal' : h === 'memory' ? 'memory' : 'workspace'
    drawer.value = null
  } else if (h === 'settings') {
    drawer.value = 'settings'
  } else {
    view.value = 'home'
    drawer.value = null
  }
}
applyHash(location.hash)

const busy = ref('')
const fatal = ref('')
const toast = ref<{ text: string; error: boolean } | null>(null)
let toastTimer: ReturnType<typeof setTimeout>
let pollTimer: ReturnType<typeof setInterval>
let dayTimer: ReturnType<typeof setInterval>
let polling = false
let previousFocus: HTMLElement | null = null
const desktopCleanups: Array<() => void> = []

const modal = ref<'feedback' | 'auth' | 'account' | 'retest' | null>(null)
interface RetestPreview {
  revision: number
  draftId: string
  slot: {
    problemId: string; code: string; title: string; rating: number | null
    date: string; day: number; minutes: number; available: number; extraMinutes: number
    topic: string; cause: string
  }
}
const retest = ref<(RetestPreview & { claimId: string }) | null>(null)
const activeTask = ref<Task | null>(null)
const feedback = ref({
  checkedTarget: false,
  outcome: '',
  minutes: '' as number | string,
  note: '',
  editorialNotes: '',
  mistakeNote: '',
})
const showExtraReview = ref(false)
const instruction = ref('')
const authMode = ref<'login' | 'register'>('register')
const credentials = ref({ username: '', password: '', remember: false })
const pendingTemplateIntent = ref<TemplateIntent | null>(null)
const draft = ref<Profile | null>(null)
const aiDraft = ref({ baseUrl: '', model: '', apiKey: '' })

watch(() => state.value?.username, resetAiDraft)
watch(drawer, (next, previous) => {
  if (previous === 'settings' && next !== 'settings') aiDraft.value.apiKey = ''
})
const usesLegacyDeepSeek = computed(() => {
  const settings = state.value?.aiSettings
  return !!settings && /^https:\/\/api\.deepseek\.com(?::[0-9]+)?(?:\/|$)/i.test(settings.baseUrl)
    && ['deepseek-chat', 'deepseek-reasoner'].includes(settings.model)
})
const aiEdited = computed(() => {
  const saved = state.value?.aiSettings
  return !state.value?.demo && (!!aiDraft.value.apiKey || aiDraft.value.baseUrl !== (saved?.baseUrl ?? '') ||
    aiDraft.value.model !== (saved?.model ?? ''))
})

const selectedDay = ref(-1)
const profileModel = ref<ProfileModel | null>(null)
const profileError = ref('')
const profileLoading = ref(false)
let profileRequest = 0

const upsolving = ref<UpsolvingItem[]>([])
const upsolvingLoading = ref(false)

watch(
  () => state.value?.username,
  () => {
    profileRequest++
    memoryRequest++
    profileSelection.value = ''
    if (runnerProblem.value?.source === 'practice-note' || runnerProblem.value?.practiceUsername) {
      runnerProblem.value = null
      if (drawer.value === 'runner') drawer.value = null
    }
    practiceOrigin.value = 'home'
    profileModel.value = null
    profileError.value = ''
    profileLoading.value = false
    upsolving.value = []
    memoryLoaded.value = false
    memoryData.value = { observations: [], events: [] }
    instruction.value = state.value?.workspace.proposal?.instruction || ''
    stalePlan.value = false
    journalSearch.value = ''
    journalStatus.value = ''
    confirmedChecks.value = {}
    retest.value = null
    if (modal.value === 'retest') modal.value = null
    void loadMemory()
    focusedTaskId.value = ''
    void loadProfileModel()
    void loadUpsolving()
  },
  { flush: 'sync' },
)

const memoryData = ref<MemoryPayload>({
  observations: [],
  events: [],
})
const memoryBusy = ref('')
const memoryLoaded = ref(false)

const workspace = computed(() => state.value?.workspace)
const typedHandle = computed(() => draft.value?.handle.trim() ?? '')
const handleChanged = computed(() => typedHandle.value.toLowerCase() !== (workspace.value?.profile.handle ?? '').toLowerCase())
const trainingLevel = computed(() => {
  const current = workspace.value
  if (!current) return null
  return !current.profile.manualLevel &&
    current.profile.handle &&
    current.profile.handle.toLowerCase() === current.sync.handle?.toLowerCase()
    ? (current.sync.rating ?? current.profile.level)
    : current.profile.level
})
const rankStyle = computed(() => cfRank(trainingLevel.value))
const competitionCountdown = computed(() => daysUntil(workspace.value?.profile.competitionDate))
const plan = computed(() => workspace.value?.plan)
const tasks = computed(() => plan.value?.tasks || [])
const planProblemIds = computed(() => tasks.value.map((t) => t.problemId))
const reviewedTaskIds = computed(() => workspace.value?.feedback.map((item) => item.taskId) || [])
const taskPractices = computed(() => {
  const practices = workspace.value?.practices ?? {}
  const linked: typeof practices = {}
  for (const task of tasks.value) {
    const practice = practices[task.resumedPracticeId ?? task.id]
    if (practice) linked[task.id] = practice
  }
  return linked
})
const detachedPractices = computed(() =>
  Object.entries(workspace.value?.practices || {}).filter(
    ([taskId, practice]) => !practice.finishedAt && !tasks.value.some((task) => (task.resumedPracticeId ?? task.id) === taskId),
  ),
)
const preflightChecks = computed(() =>
  (plan.value?.basis || [])
    .filter((item) => item.startsWith('训练前检查'))
    .map((item) => item.replace(/^训练前检查\s*[·:]\s*/, '')),
)

watch(
  () => draft.value?.manualLevel,
  (manual) => {
    if (manual && draft.value && trainingLevel.value) draft.value.level = trainingLevel.value
  },
)

const canAssess = computed(() => {
  const current = workspace.value
  if (!current) return false
  return (
    !!current.profile.handle &&
    !!current.sync.syncedAt &&
    current.sync.handle.toLowerCase() === current.profile.handle.toLowerCase()
  )
})
const completed = computed(() =>
  tasks.value.filter((task) => ['independent', 'editorial', 'synced', 'assisted', 'unverified'].includes(task.status)),
)
const problemMap = computed(
  () =>
    Object.fromEntries(
      (state.value?.problems || []).map((problem) => [problem.id, problem]),
    ) as Record<string, Problem>,
)
// Keep a long-running desktop session on the same training day as the server.
function trainingDate() {
  return new Date(Date.now() + 8 * 3600_000).toISOString().slice(0, 10)
}
const today = ref(trainingDate())
const todayIndex = computed(() => (new Date(today.value).getUTCDay() + 6) % 7)
const currentPlanWeek = computed(() => !plan.value ||
  plan.value.weekStart === new Date(Date.parse(today.value) - todayIndex.value * 86400_000).toISOString().slice(0, 10))
function updateTrainingDay() {
  const date = trainingDate()
  if (date === today.value) return
  today.value = date
  focusedTaskId.value = ''
  if (workspace.value?.proposal) stalePlan.value = true
  if (state.value) {
    void loadMemory()
    void loadProfileModel()
    void refreshAssessmentState().catch(() => notify('日期已切换，训练数据需要刷新', true))
  }
}
const nextTask = computed(
  () =>
    tasks.value.find((task) => task.status === 'todo' && task.day >= todayIndex.value) ||
    tasks.value.find((task) => task.status === 'todo') ||
    null,
)
const heroTask = computed(() => {
  if (focusedTaskId.value) {
    const matched = tasks.value.find((t) => t.id === focusedTaskId.value)
    if (matched) return matched
  }
  return nextTask.value
})
const focusLabel = computed(() => {
  const task = heroTask.value
  if (!currentPlanWeek.value) return '往期计划'
  if (!task) return '本周训练'
  if (task.status !== 'todo') return outcomeLabel(task.status)
  if (task.reviewClaimId) return '换题复测'
  return task.day === todayIndex.value ? '今日训练' : task.day < todayIndex.value ? '待补练习' : '接下来练'
})
const heroProblem = computed(() =>
  heroTask.value ? problemMap.value[heroTask.value.problemId] || null : null,
)
const nextProblem = computed(() =>
  nextTask.value ? problemMap.value[nextTask.value.problemId] || null : null,
)
const todayAcCount = computed(() => state.value?.todayAc ?? 0)
const activeMemories = computed(() => memoryData.value.observations.filter(o => o.active && o.status !== 'stable'))
const scheduledChecks = computed(() => currentPlanWeek.value
  ? tasks.value.filter(t => t.status === 'todo' && t.reviewClaimId).map(t => t.reviewClaimId!)
  : [])
const pendingChecks = computed(() => activeMemories.value.filter(o => o.due && !scheduledChecks.value.includes(o.id)))
const nextCheck = computed(() => pendingChecks.value[0])
const trainedMinutes = computed(() =>
  (workspace.value?.feedback || []).reduce((sum, item) => sum + item.minutes, 0),
)
const scheduledMinutes = computed(() => tasks.value.reduce((sum, task) => sum + task.minutes, 0))
const budget = computed(() =>
  (plan.value?.dailyMinutes.length
    ? plan.value.dailyMinutes
    : workspace.value?.profile.dailyMinutes || []
  ).reduce((sum, minutes) => sum + minutes, 0),
)
const syncJob = ref<SyncJob>({
  status: 'idle',
  message: '尚未同步',
  handle: '',
  mode: 'full',
  pages: 0,
  readCount: 0,
})
const visibleTasks = computed(() =>
  selectedDay.value < 0
    ? tasks.value
    : tasks.value.filter((task) => task.day === selectedDay.value),
)
const activePlanDays = computed(() =>
  weekdays
    .map((label, index) => ({
      label,
      index,
      dayTasks: tasks.value.filter((t) => t.day === index),
      budget:
        (plan.value?.dailyMinutes.length
          ? plan.value.dailyMinutes
          : workspace.value?.profile.dailyMinutes || [])[index] ?? 0,
    }))
    .filter((d) => d.dayTasks.length > 0 || (d.index === todayIndex.value && currentPlanWeek.value)),
)
const restPlanDays = computed(() =>
  weekdays
    .map((label, index) => ({
      label,
      index,
      budget:
        (plan.value?.dailyMinutes.length
          ? plan.value.dailyMinutes
          : workspace.value?.profile.dailyMinutes || [])[index] ?? 0,
      hasTask: tasks.value.some((t) => t.day === index),
    }))
    .filter((d) => !d.hasTask && !(d.index === todayIndex.value && currentPlanWeek.value)),
)
const recentFeedback = computed(() => [...(workspace.value?.feedback || [])].sort((a,b) =>
  Number(b.outcome === 'unverified') - Number(a.outcome === 'unverified') || b.createdAt.localeCompare(a.createdAt)))
const filteredReviews = computed(() => {
  const query = journalSearch.value.trim().toLowerCase()
  return recentFeedback.value.filter(f => {
    if (journalStatus.value && journalStatus.value !== f.outcome) return false
    const p = problemMap.value[f.problemId]
    return [p?.code,p?.title,f.problemId,f.note,f.confirmedCause,f.confirmedTopic,f.mistakeNote,f.editorialNotes,f.causes?.join(' '),outcomeLabel(f.outcome),formatDate(f.createdAt)]
      .join(' ').toLowerCase().includes(query)
  })
})
function openCoach(tab: CoachTab = 'workspace') {
  const withinCoach = view.value === 'coach'
  drawer.value = null
  view.value = 'coach'
  coachTab.value = tab
  location.hash = tab === 'memory' ? 'memory' : tab === 'journal' ? 'review' : 'coach'
  window.scrollTo(0, 0)
  if (withinCoach && tab === 'memory') void loadMemory()
}
function locateReview(problemId: string) {
  if (!workspace.value?.feedback.some(f => f.problemId === problemId) && workspace.value?.problemNotes?.[problemId]) {
    openPracticeCase(problemId)
    return
  }
  journalStatus.value = ''
  journalSearch.value = problemId
  openCoach('journal')
}
function memoryChanged() {
  if (workspace.value?.proposal) stalePlan.value = true
  void loadMemory()
}
function scheduleRetest(id: string) {
  const owner = state.value?.username
  act('retest-preview', async () => {
    const choice = await api<RetestPreview>('/memory/' + id + '/retest', 'POST', {
      revision: state.value!.revision, preview: true,
    })
    if (state.value?.username !== owner) return
    retest.value = { ...choice, claimId: id }
    modal.value = 'retest'
  })
}
function confirmRetest() {
  const choice = retest.value
  if (!choice) return
  const { slot, claimId } = choice
  act('retest', async () => {
    const result = await api<AppState>('/memory/' + claimId + '/retest', 'POST', {
      revision: choice.revision, problemId: slot.problemId, day: slot.day,
      extraMinutes: slot.extraMinutes, discardDraftId: choice.draftId,
    })
    modal.value = null
    retest.value = null
    if (result.username !== state.value?.username) return
    adopt(result, false)
    const onHome = view.value === 'home'
    switchView('home')
    const added = tasks.value.find(t => t.status === 'todo' && t.reviewClaimId === claimId)
    if (added) focusedTaskId.value = added.id
    notify('已排入' + weekdays[slot.day] + ' · ' + slot.code + ' · 可在本周计划撤销')
    if (onHome) void loadMemory()
  })
}

const drawerMeta = computed(() => {
  switch (drawer.value) {
    case 'upsolving':
      return {
        title: 'CF 补题雷达',
        subtitle: '按最近提交排序的未 AC 题目，点击可直接加入本周计划或调出本地对拍。',
        wide: false,
      }
    case 'runner':
      return {
        title: '桌面样例工具与收题',
        subtitle: '桌面工具会调用本机编译器，请仅运行你信任的代码。AI 生成的代码请在单题陪练的隔离对拍中运行。',
        wide: true,
      }
    case 'templates':
      return {
        title: '精选方案库与版本历史',
        subtitle: '一键导入经典 ACM 阶梯套题，或恢复历史周计划快照。',
        wide: true,
      }
    case 'settings':
      return {
        title: '个人与模型设置',
        subtitle: '配置训练目标、每日时间预算、Codeforces Handle 及本机 AI 模型。',
        wide: false,
      }
    default:
      return { title: '', subtitle: '', wide: false }
  }
})

function openDiagnosticSettings() {
  if (state.value?.demo) {
    modal.value = 'auth'
    return
  }
  openDrawer('settings')
  void nextTick(() => document.getElementById('ai-settings-section')?.scrollIntoView({ block: 'start' }))
}
function openLearning(questionId = '') {
  location.hash = questionId ? 'learning/' + questionId : 'learning'
  window.scrollTo(0, 0)
}
function selectAbilityTab(tab: AbilityTab) {
  if (abilityTab.value === tab) return
  abilityTab.value = tab
  learningQuestion.value = ''
  // Keep a refresh on the quiz page without adding history entries for arrow-key tab changes.
  history.replaceState(history.state, '', tab === 'learning' ? '#learning' : '#ability')
}
function switchView(next: MainView) {
  if (next === 'ability') abilityTab.value = 'practice'
  view.value = next
  drawer.value = null
  location.hash = next === 'home' ? 'dashboard' : next
  window.scrollTo(0, 0)
}
function openDrawer(kind: DrawerKind, subTab?: string) {
  if (kind === 'templates') {
    templateTab.value = subTab === 'history' ? 'history' : 'templates'
  } else if (kind === 'coach') {
    openCoach(subTab === 'journal' ? 'journal' : 'workspace')
    return
  }
  drawer.value = kind
}
function openUpsolvingPage() {
  libraryTab.value = 'cf'
  switchView('library')
}
// 顶栏 CF 入口：未绑定时直接跳到设置里的 CF 绑定表单，而不是打开空白的补题雷达。
function openCfBinding() {
  if (state.value?.demo) {
    modal.value = 'auth'
    notify('请先登录个人账号后再绑定 CF Handle')
    return
  }
  if (!canAssess.value) {
    openDrawer('settings')
    void nextTick(() => {
      document.getElementById('cf-binding-section')?.scrollIntoView({ behavior: 'smooth', block: 'center' })
    })
    return
  }
  openDrawer('upsolving')
}
function openQuickCommand() {
  if (desktopMode.value && window.xunlianDesktop?.openSpotlight) {
    window.xunlianDesktop.openSpotlight()
  } else {
    commandPaletteOpen.value = true
  }
}
function drillToProblems(payload: { topic?: string; minRating?: number; maxRating?: number; completion?: string; label: string }) {
  libraryTopic.value = payload.topic || 'all'
  libraryCompletion.value = payload.completion || 'all'
  libraryMinRating.value = payload.minRating || 0
  libraryMaxRating.value = payload.maxRating || 0
  libraryDrillLabel.value = payload.label
  libraryTab.value = 'catalog'
  switchView('library')
}
function clearLibraryDrill() {
  libraryTopic.value = 'all'
  libraryCompletion.value = 'all'
  libraryMinRating.value = 0
  libraryMaxRating.value = 0
  libraryDrillLabel.value = ''
}
function toggleDesktopPet() {
  window.xunlianDesktop?.togglePet?.()
}
function minimizeWin() {
  window.xunlianDesktop?.minimize?.()
}
function toggleMaximizeWin() {
  window.xunlianDesktop?.toggleMaximize?.()
}
function closeWin() {
  window.xunlianDesktop?.close?.()
}
function handleRunnerCelebrate(msg: string) {
  celebrateKey.value++
  notify(msg)
}
function handleHash() {
  applyHash(location.hash)
}
watch(view, (value, previous) => {
  if (previous === 'library' && value !== 'library' && value !== 'practice') clearLibraryDrill()
  if (previous === 'practice' && value !== 'library' && practiceOrigin.value === 'library') clearLibraryDrill()
  if (value === 'ability' || value === 'home') void loadProfileModel()
  if (value === 'coach' || value === 'home' || value === 'ability') void loadMemory()
  if (value === 'library' || value === 'home') void loadUpsolving()
})
watch(modal, async (value, oldValue) => {
  if (oldValue === 'auth') credentials.value = { username: '', password: '', remember: false }
  if (value && !oldValue) previousFocus = document.activeElement as HTMLElement
  document.body.style.overflow = value ? 'hidden' : ''
  await nextTick()
  if (value)
    document.querySelector<HTMLElement>('.modal input, .modal textarea, .modal button')?.focus()
  else previousFocus?.focus()
})

function notify(text: string, error = false) {
  toast.value = { text, error }
  clearTimeout(toastTimer)
  toastTimer = setTimeout(
    () => {
      toast.value = null
    },
    error ? 6000 : 3500,
  )
}
function adopt(value: AppState, updateDraft = true) {
  const previous = state.value
  state.value = value
  if (previous && previous.username !== value.username) {
    window.xunlianDesktop?.notifyEvent?.({ type: 'account-changed' })
  } else if (JSON.stringify(previous?.pet) !== JSON.stringify(value.pet)) {
    window.xunlianDesktop?.notifyEvent?.({ type: 'pet-sync' })
  }
  if (updateDraft) draft.value = structuredClone(value.workspace.profile)
  syncJob.value = value.syncJob
}
async function load() {
  try {
    const value = await api<AppState>('/bootstrap')
    adopt(value)
    fatal.value = ''
  } catch (error) {
    fatal.value = error instanceof Error ? error.message : '服务连接失败'
  }
}
async function loadProfileModel() {
  if (!state.value) return
  const request = ++profileRequest
  profileLoading.value = true
  profileError.value = ''
  try {
    const model = await api<ProfileModel>('/profile/model')
    if (request === profileRequest) profileModel.value = model
  } catch {
    if (request === profileRequest) profileError.value = '能力画像加载失败，请重试'
  } finally {
    if (request === profileRequest) profileLoading.value = false
  }
}
async function loadUpsolving() {
  if (!state.value) return
  const owner = state.value.username
  upsolvingLoading.value = true
  try {
    const items = await api<UpsolvingItem[]>('/cf/upsolving')
    if (owner === state.value?.username) upsolving.value = items
  } catch {
    // non-fatal
  } finally {
    upsolvingLoading.value = false
  }
}
let memoryRequest = 0
async function loadMemory() {
  if (!state.value) return
  const request = ++memoryRequest
  memoryBusy.value = 'memory'
  try {
    const data = await api<MemoryPayload>('/memory')
    if (request !== memoryRequest) return
    memoryData.value = data
    memoryLoaded.value = true
  } catch (error) {
    if (request === memoryRequest) notify(error instanceof Error ? error.message : '记忆读取失败', true)
  } finally {
    if (request === memoryRequest) memoryBusy.value = ''
  }
}
function receiveRecall(deck: RecallDeck) {
  memoryData.value.recall = deck
}
function correctMemory(id: string, statement: string | undefined, active: boolean) {
  act('memory', async () => {
    memoryRequest++
    memoryBusy.value = ''
    stalePlan.value = !!workspace.value?.proposal
    memoryData.value = await api<MemoryPayload>(
      `/memory/${id}`,
      'PATCH',
      { statement, active },
    )
    await loadProfileModel()
    notify(active ? '观察已更新' : '已停用该观察')
  })
}
function removeMemory(id: string) {
  if (!window.confirm('删除这条教练记忆？删除后不可恢复。')) return
  act('memory', async () => {
    memoryRequest++
    memoryBusy.value = ''
    stalePlan.value = !!workspace.value?.proposal
    await api(`/memory/${id}`, 'DELETE')
    await loadMemory()
    await loadProfileModel()
    notify('已删除该观察')
  })
}
function addMemory(kind: string, statement: string) {
  act('memory', async () => {
    memoryRequest++
    memoryBusy.value = ''
    stalePlan.value = !!workspace.value?.proposal
    memoryData.value = await api<MemoryPayload>(
      '/memory',
      'POST',
      { kind, statement },
    )
    await loadProfileModel()
    notify('已加入教练记忆')
  })
}
async function act(name: string, action: () => Promise<void>) {
  if (busy.value) return
  busy.value = name
  try {
    await action()
  } catch (error) {
    notify(error instanceof Error ? error.message : '操作未完成，请重试', true)
    if (error instanceof ApiError && error.status === 409) await load()
  } finally {
    busy.value = ''
  }
}
function generate() {
  openCoach('workspace')
  if (!workspace.value?.proposal) propose()
}
function addProblemToPlan(problemId: string, reason?: string) {
  if (!state.value) return
  act('add-task', async () => {
    const params = { revision: state.value!.revision, problemId, reason }
    try {
      adopt(await api<AppState>('/plan/tasks', 'POST', params))
    } catch (error) {
      if (!(error instanceof ApiError) || !error.message.includes('剩余时间不足')) throw error
      if (!window.confirm(error.message + ' 确认今天额外加练？')) return
      adopt(await api<AppState>('/plan/tasks', 'POST', { ...params, allowOvertime: true }))
    }
    void loadUpsolving()
    notify('已加入本周计划')
  })
}
function addLibraryProblem(problem: Problem) {
  addProblemToPlan(problem.id, `题库自选：${problem.code} ${problem.title}`)
}
function removeTask(task: Task) {
  if (!state.value) return
  act('remove-task', async () => {
    adopt(
      await api<AppState>(
        `/plan/tasks/${encodeURIComponent(task.id)}?revision=${state.value!.revision}`,
        'DELETE',
      ),
    )
    void loadUpsolving()
    notify('已从计划移除')
  })
}
function openFeedback(task: Task) {
  if (taskPractices.value[task.id]) {
    enterPractice(task.resumedPracticeId ?? task.id)
    return
  }
  activeTask.value = task
  const previous = workspace.value?.feedback.find(
    (item) => item.taskId === task.id && item.problemId === task.problemId,
  )
  feedback.value = previous
    ? {
        checkedTarget: previous.checkedTarget ?? false,
        outcome: previous.outcome,
        minutes: previous.minutes,
        note: previous.note,
        editorialNotes: previous.editorialNotes ?? '',
        mistakeNote: previous.mistakeNote ?? '',
      }
    : {
        checkedTarget: false,
        outcome: '',
        minutes: task.minutes || 35,
        note: '',
        editorialNotes: '',
        mistakeNote: '',
      }
  showExtraReview.value = !!(previous?.note || previous?.editorialNotes)
  modal.value = 'feedback'
}
function toggleMistakeChip(label: string) {
  const parts = feedback.value.mistakeNote
    .split(/[；;]/)
    .map((s) => s.trim())
    .filter(Boolean)
  const idx = parts.indexOf(label)
  if (idx >= 0) parts.splice(idx, 1)
  else parts.push(label)
  feedback.value.mistakeNote = parts.join('；')
}
function hasMistakeChip(label: string) {
  return feedback.value.mistakeNote.includes(label)
}
function handlePetUpdated(nextPet: PetView) {
  if (state.value) {
    state.value = { ...state.value, pet: nextPet }
  }
}
function saveFeedback() {
  const outcome = feedback.value.outcome
  const problemTitle = activeTask.value
    ? problemMap.value[activeTask.value.problemId]?.title || activeTask.value.problemId
    : ''
  act('feedback', async () => {
    const result = await api<AppState & { utilityReceipt?: string; petReward?: number; rewards?: { snacks: number; stars: number } }>('/feedback', 'POST', {
      revision: state.value!.revision,
      taskId: activeTask.value!.id,
      ...feedback.value,
    })
    adopt(result)
    modal.value = null
    if (focusedTaskId.value === activeTask.value?.id) focusedTaskId.value = ''
    void loadProfileModel()
    if (memoryLoaded.value) void loadMemory()
    const fishEarned = Number(result.petReward || 0)
    if (outcome === 'independent' || outcome === 'editorial' || fishEarned > 0) {
      celebrateKey.value++
      const fishTip = fishEarned > 0 ? ` 获得 +${fishEarned} 条小鱼干！` : ''
      window.xunlianDesktop?.notifyEvent?.({
        type: 'celebrate',
        fishEarned,
        text: `漂亮！完成了 ${problemTitle}，毛怪为你放飞 AC 气球！${fishTip}`,
      })
    }
    const earned = [
      fishEarned ? '小鱼干 +' + fishEarned : '',
      result.rewards?.snacks ? '点心 +1' : '',
      result.rewards?.stars ? '星果 +1' : '',
    ].filter(Boolean)
    const corrected = result.workspace.feedback.find(f => f.taskId === activeTask.value?.id)
    const status = corrected?.outcome === 'assisted' && outcome === 'independent' ? '本题用过提示，已记录为有帮助通过' : '复盘已保存'
    notify([status, ...earned].join(' · '))
  })
}
async function propose() {
  let ready = false
  await act('adjust', async () => {
    adopt(
      await api<AppState>('/plan/proposal', 'POST', {
        revision: state.value!.revision,
        instruction: instruction.value,
      }),
    )
    stalePlan.value = false
    if (window.innerWidth > 940) notify('已生成草稿，原计划保持不变')
    ready = true
  })
  if (ready && window.innerWidth <= 940) {
    await nextTick()
    document.querySelector('.plan-sheet')?.scrollIntoView({ block: 'start' })
  }
}
function dismissDraft() {
  const draftId = workspace.value?.proposal?.id
  if (!draftId) return
  act('discard', async () => {
    adopt(await api<AppState>('/plan/proposal/' + draftId + '?revision=' + state.value!.revision, 'DELETE'), false)
    stalePlan.value = false
    notify('已放弃草稿，原计划未变')
  })
}
function confirmPass(id: string, help: 'none' | 'used') {
  act('confirm', async () => {
    const next = await api<AppState & { stars?: number }>('/feedback/' + id + '/confirm', 'POST', {
      revision: state.value!.revision, help, checkedTarget: !!confirmedChecks.value[id],
    })
    adopt(next, false)
    const result = next.workspace.feedback.find(f => f.id === id)
    const text = help === 'none' && result?.outcome === 'assisted'
      ? '通过前有同题提示记录，已计为有帮助通过' : '已确认 · ' + outcomeLabel(result?.outcome || '')
    notify(text + (next.stars ? ' · 星果 +1' : ''))
    void loadProfileModel()
    void loadMemory()
  })
}
function acceptProposal(updateDefaults: boolean) {
  if (stalePlan.value || !workspace.value?.proposal || workspace.value.proposal.instruction !== instruction.value.trim()) return
  act('accept', async () => {
    adopt(
      await api<AppState>('/plan/accept', 'POST', {
        revision: state.value!.revision,
        proposalId: workspace.value!.proposal!.id,
        instruction: instruction.value,
        updateDefaults,
      }),
    )
    modal.value = null
    selectedDay.value = -1
    focusedTaskId.value = ''
    void loadUpsolving()
    instruction.value = ''
    notify(updateDefaults ? '计划已应用，并已更新默认时间' : '已应用本周计划，默认时间未变')
  })
}
function undo() {
  act('undo', async () => {
    adopt(await api<AppState>('/plan/undo', 'POST', { revision: state.value!.revision }))
    selectedDay.value = -1
    void loadUpsolving()
    notify('已撤销上次修改')
  })
}
function restoreVersion(version: number) {
  if (!window.confirm(`恢复到历史版本 v${version}？`)) return
  act('restore', async () => {
    adopt(
      await api<AppState>('/plan/restore', 'POST', {
        revision: state.value!.revision,
        version,
      }),
    )
    selectedDay.value = -1
    drawer.value = null
    void loadUpsolving()
    notify(`已恢复到 v${version}`)
  })
}
function requireTemplateLogin(intent: TemplateIntent) {
  pendingTemplateIntent.value = intent
  authMode.value = 'login'
  modal.value = 'auth'
  notify('请先登录个人账号后继续')
}
function clearTemplateIntent() {
  pendingTemplateIntent.value = null
}
function useTemplate(item: PlanTemplate) {
  if (state.value?.demo) {
    requireTemplateLogin({ type: 'use', template: item })
    return
  }
  act('use-template', async () => {
    adopt(
      await api<AppState>(`/templates/${item.id}/use`, 'POST', {
        revision: state.value!.revision,
      }),
    )
    selectedDay.value = -1
    drawer.value = null
    switchView('home')
    void loadUpsolving()
    notify(`已采用「${item.title}」`)
  })
}
function saveProfile() {
  if (!draft.value) return
  const profile: Profile = { ...draft.value }
  if (!profile.manualLevel && trainingLevel.value) profile.level = trainingLevel.value
  act('profile', async () => {
    const updateModel = aiEdited.value
    adopt(
      await api<AppState>('/profile', 'PUT', {
        revision: state.value!.revision,
        profile,
      }),
    )
    if (updateModel) {
      try { await persistAiSettings() }
      catch (error) {
        notify('训练设置已保存，模型配置未更新。' + (error instanceof Error ? error.message : '请核对模型设置。'), true)
        return
      }
    }
    notify(updateModel ? '训练设置和模型配置已保存，已启用自动错因分析' : '设置已保存')
  })
}
function resetAiDraft() {
  const saved = state.value?.aiSettings
  aiDraft.value = { baseUrl: saved?.baseUrl ?? '', model: saved?.model ?? '', apiKey: '' }
}
async function persistAiSettings() {
  const payload = { ...aiDraft.value }
  aiDraft.value.apiKey = ''
  adopt(await api<AppState>('/settings/ai', 'PUT', payload), false)
  resetAiDraft()
  window.dispatchEvent(new Event(modelUpdate))
}
function saveAiSettings() {
  act('ai-save', async () => {
    await persistAiSettings()
    notify('模型配置已保存，已启用自动错因分析')
  })
}
function testAiSettings() {
  act('ai-test', async () => {
    const result = await api<{ ok: boolean; message: string }>('/settings/ai/test', 'POST')
    notify(result.message, !result.ok)
  })
}
function clearAiSettings() {
  act('ai-clear', async () => {
    adopt(await api<AppState>('/settings/ai', 'DELETE'), false)
    resetAiDraft()
    window.dispatchEvent(new Event(modelUpdate))
    notify('已清除本机配置')
  })
}
function syncCf(mode: string, handle = '') {
  if (state.value?.demo) {
    modal.value = 'auth'
    notify('请先登录个人账号后再同步 Codeforces')
    return
  }
  const saved = workspace.value?.profile.handle ?? ''
  const target = handle.trim() || saved
  if (!target) {
    openCfBinding()
    notify('填写 CF Handle 即可同步提交与补题清单')
    return
  }
  if (!/^[A-Za-z0-9_.-]{1,24}$/.test(target)) {
    notify('请填写有效的 CF Handle，仅支持字母、数字、下划线、点和短横线', true)
    return
  }
  const changed = target.toLowerCase() !== saved.toLowerCase()
  if (changed && workspace.value?.proposal && !window.confirm('更换 CF 账号会清除待确认的计划草稿，已应用的计划会保留。继续绑定并同步？')) return
  act('sync', async () => {
    if (changed) {
      // Only persist the binding. Preserve other unsaved fields in the open drawer.
      const profile = { ...workspace.value!.profile, handle: target }
      const updated = await api<AppState>('/profile', 'PUT', { revision: state.value!.revision, profile })
      adopt(updated, drawer.value !== 'settings')
      void loadProfileModel()
      void loadUpsolving()
      void loadMemory()
    }
    syncJob.value = await api<SyncJob>('/sync', 'POST', { mode })
  })
}
function connectCf(handle: string) {
  syncCf('incremental', handle)
}
function cancelCf() {
  act('cancel', async () => {
    syncJob.value = await api<SyncJob>('/sync/cancel', 'POST')
    if (syncJob.value.status === 'success') adopt(await api<AppState>('/state'))
  })
}
function setTopics(names: string[]) {
  const unique = [...new Set(names)]
  const current = workspace.value?.profile.topics || []
  const removed = current.filter((name) => !unique.includes(name))
  if (removed.length && !window.confirm(`将训练方向更新为 ${unique.length} 个专题？`)) return
  act('topics', async () => {
    const profile = { ...workspace.value!.profile, topics: unique }
    adopt(await api<AppState>('/profile', 'PUT', { revision: state.value!.revision, profile }))
    notify('训练方向已更新')
  })
}
function openPracticeCase(problemId: string) {
  profileSelection.value = problemId
  switchView('ability')
}
async function refreshProfile() {
  try { await refreshAssessmentState() } catch { notify('训练记录更新失败，请重试', true) }
  profileReload.value++
  await Promise.all([loadProfileModel(), loadMemory()])
}
function profileNoteSaved(data: AppState) {
  if (state.value?.username !== data.username) return
  if (runnerProblem.value?.source === 'practice-note') runnerProblem.value = null
  if (state.value.revision <= data.revision) adopt(data, false)
  memoryChanged()
}
function practiceTopic(topic: string) {
  const level = workspace.value?.profile.manualLevel || (canAssess.value && workspace.value?.sync.rating)
    ? trainingLevel.value : null
  const band = level ? Math.round(level / 100) * 100 : 0
  const minRating = band ? Math.max(0, band - 200) : 0
  const maxRating = band ? band + 200 : 0
  drillToProblems({
    topic: topic || 'all', completion: 'unsolved', minRating, maxRating,
    label: (topic || '未完成题目') + (band ? ' · CF ' + minRating + '–' + maxRating : ''),
  })
}
async function discussProblem(question: string) {
  openCoach('workspace')
  await nextTick()
  coachChat.value?.discussProblem(question)
}
async function inspectCode(report: boolean) {
  if (state.value?.demo && !report) { modal.value = 'auth'; return }
  openCoach('workspace')
  await nextTick()
  coachChat.value?.openCodeSection(report)
}
function revisit(problemId: string, stress = false) {
  if (!state.value) return
  if (state.value.demo) { modal.value = 'auth'; return }
  const owner = state.value.username
  const origin = view.value === 'ability' ? 'ability' : 'library'
  act('practice', async () => {
    const opened = await api<{ practice: { taskId: string } }>('/practice/revisit', 'POST', { problemId })
    const latest = await api<AppState>('/state')
    if (state.value?.username !== owner || latest.username !== owner) return
    adopt(latest, false)
    if (view.value !== origin) return
    profileSelection.value = problemId
    enterPractice(opened.practice.taskId, stress, origin)
  })
}
function openPractice(task: Task, showStress = false) {
  if (state.value?.demo) {
    modal.value = 'auth'
    notify('请登录个人账号后开启单题陪练')
    return
  }
  act('practice', async () => {
    const opened = await api<{ practice: { taskId: string } }>('/practice', 'POST', { taskId: task.id })
    adopt(await api<AppState>('/state'), false)
    enterPractice(opened.practice.taskId, showStress)
    if (opened.practice.taskId !== task.id) notify('这道题已有未完成的练习，已续练并保留原记录。')
  })
}
function openCounterexampleLab() {
  if (state.value?.demo) { modal.value = 'auth'; return }
  act('practice', async () => {
    const opened = await api<{ practice: { taskId: string } }>('/practice/lab', 'POST', {})
    adopt(await api<AppState>('/state'), false)
    enterPractice(opened.practice.taskId, true)
  })
}
function enterPractice(id: string, showStress = false, origin: 'home' | 'ability' | 'library' = 'home') {
  practiceOrigin.value = origin
  showStressOnEnter.value = showStress
  practiceTaskId.value = id
  view.value = 'practice'
  drawer.value = null
  location.hash = 'practice/' + id
  window.scrollTo(0, 0)
}
function refreshPracticeState() {
  act('practice', async () => {
    const before = state.value?.pet
    const result = await api<AppState>('/state')
    adopt(result, false)
    if (heroTask.value?.status !== 'todo') focusedTaskId.value = ''
    if (before && result.pet) {
      const rewards = [[result.pet.fish - before.fish, '小鱼干'], [result.pet.snacks - before.snacks, '点心'], [result.pet.stars - before.stars, '星果']] as const
      const text = rewards.filter(([amount]) => amount > 0).map(([amount, name]) => name + ' +' + amount).join(' · ')
      if (text) notify('获得 ' + text)
    }
    void loadMemory()
    void loadProfileModel()
  })
}
async function refreshAssessmentState() {
  const value = await api<AppState>('/state')
  if (value.username === state.value?.username && value.revision >= state.value.revision) {
    adopt(value, drawer.value !== 'settings')
  }
}
function openRunnerWithProblem(payload: CapturedProblem) {
  runnerProblem.value = { ...payload, capturedAt: new Date().toISOString() }
  openDrawer('runner')
  notify(`已载入 ${payload.code || payload.name} 到本地对拍台`)
}
function handleLearningUpdate(next: AppState) {
  adopt(next, false)
  void loadMemory()
  void loadProfileModel()
}
const showOnboarding = computed(
  () => !!state.value && !state.value.demo && !onboardingDismissed.value && (!canAssess.value || !tasks.value.length),
)
const topRecurringMistake = computed(() => {
  const item = activeMemories.value.find(o => o.status === 'recurring')
  return item ? { name: item.topic + ' · ' + item.cause, count: item.problemCount, reminder: item.reminder } : null
})
function addTopic(name: string) {
  setTopics([...workspace.value!.profile.topics, name])
}
function browseTopic(name: string) {
  clearLibraryDrill()
  libraryTopic.value = name
  libraryTab.value = 'catalog'
  switchView('library')
}
async function pollSync() {
  const username = state.value?.username
  const handle = workspace.value?.profile.handle
  if (syncJob.value.status !== 'running' || polling) return
  polling = true
  try {
    const job = await api<SyncJob>('/sync')
    if (state.value?.username !== username || workspace.value?.profile.handle !== handle) return
    syncJob.value = job
    if (job.status !== 'running') {
      const previousSync = workspace.value?.sync.syncedAt
      const value = await api<AppState>('/state')
      if (value.username === state.value?.username) {
        adopt(value, drawer.value !== 'settings')
        const sync = value.workspace.sync
        if (job.status === 'success' && sync.syncedAt !== previousSync && (sync.newAcceptedCount ?? 0) > 0) {
          celebrateKey.value++
        }
      }
      void loadProfileModel()
      void loadUpsolving()
      notify(job.message, job.status === 'error')
    }
  } catch {
    syncJob.value = { ...syncJob.value, status: 'error', message: '同步状态获取失败' }
    notify(syncJob.value.message, true)
  } finally {
    polling = false
  }
}
function submitAuth() {
  const mode = authMode.value
  act('auth', async () => {
    adopt(await api<AppState>(`/auth/${mode}`, 'POST', credentials.value))
    modal.value = null
    const resume = mode === 'login' && !!pendingTemplateIntent.value
    if (!resume) {
      clearTemplateIntent()
      if (mode === 'register') openDrawer('settings')
      else switchView('home')
    }
    notify(resume ? '登录成功' : mode === 'register' ? '账号已创建' : '欢迎回来')
  })
}
function enterDemo() {
  act('auth', async () => {
    adopt(await api<AppState>('/auth/demo', 'POST'))
    clearTemplateIntent()
    modal.value = null
    switchView('home')
    notify('已进入演示空间')
  })
}
function logout() {
  act('auth', async () => {
    adopt(await api<AppState>('/auth/logout', 'POST'))
    clearTemplateIntent()
    modal.value = null
    switchView('home')
    notify('已退出登录')
  })
}
function dayDate(day: number) {
  const date = plan.value?.weekStart ? new Date(`${plan.value.weekStart}T12:00:00`) : new Date()
  if (!plan.value) date.setDate(date.getDate() - todayIndex.value)
  date.setDate(date.getDate() + day)
  return date
}
const weekLabel = computed(
  () =>
    `${dayDate(0).getMonth() + 1}/${dayDate(0).getDate()} — ${dayDate(6).getMonth() + 1}/${dayDate(6).getDate()}`,
)
function formatDate(value: string) {
  return new Intl.DateTimeFormat('zh-CN', {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(value))
}
function exportPlan() {
  const payload = {
    exportedAt: new Date().toISOString(),
    demo: state.value?.demo,
    profile: workspace.value?.profile,
    plan: plan.value,
    feedback: workspace.value?.feedback,
    problems: tasks.value.map((task) => problemMap.value[task.problemId]),
  }
  const url = URL.createObjectURL(
    new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' }),
  )
  const link = document.createElement('a')
  link.href = url
  link.download = `循练-训练计划-${plan.value?.weekStart || '草稿'}.json`
  link.click()
  URL.revokeObjectURL(url)
}
function closeModal(event?: MouseEvent) {
  if (!busy.value && (!event || event.target === event.currentTarget)) {
    if (modal.value === 'auth') clearTemplateIntent()
    modal.value = null
  }
}
function onGlobalKeydown(event: KeyboardEvent) {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault()
    commandPaletteOpen.value = !commandPaletteOpen.value
    return
  }
  if (event.key === 'Escape') {
    if (commandPaletteOpen.value) {
      commandPaletteOpen.value = false
      return
    }
    if (modal.value) closeModal()
  }
}

onMounted(async () => {
  // The username watcher fetches memory, profile and upsolving on initial load and on account switches.
  void load()
  dayTimer = setInterval(updateTrainingDay, 60000)
  window.addEventListener('focus', updateTrainingDay)
  pollTimer = setInterval(pollSync, 1500)
  window.addEventListener('hashchange', handleHash)
  window.addEventListener('keydown', onGlobalKeydown)

  const desk = window.xunlianDesktop
  if (desk?.isDesktop) {
    isMaximized.value = !!(await desk.isMaximized?.())
    petVisible.value = !!(await desk.getPetVisible?.())
    spotlightShortcut.value = (await desk.getSpotlightShortcut?.()) || 'Alt+Space'
    toolchains.value = (await desk.getToolchains?.()) || null
    companionStatus.value = (await desk.getCompanionStatus?.()) || null

    if (desk.onMaximizedChange) desktopCleanups.push(desk.onMaximizedChange((v) => (isMaximized.value = v)))
    if (desk.onPetVisibilityChange) desktopCleanups.push(desk.onPetVisibilityChange((v) => (petVisible.value = v)))
    if (desk.onCompanionProblem) {
      desktopCleanups.push(
        desk.onCompanionProblem((problem) => {
          runnerProblem.value = problem
          openDrawer('runner')
          notify(`已捕获 Competitive Companion 推题：${problem.code || problem.name}`)
        }),
      )
    }
    if (desk.onClipboardProblem) {
      desktopCleanups.push(
        desk.onClipboardProblem((problem) => {
          notify(`检测到剪贴板题链 ${problem.code}，可在右侧对拍台或桌宠直接操作`)
        }),
      )
    }
    if (desk.onNavigateAction) {
      desktopCleanups.push(
        desk.onNavigateAction((action) => {
          if (action.type === 'diagnosis' && action.diagnosis && action.diagnosis.username === state.value?.username)
            notifyTrace(action.diagnosis)
          if (action.problem) runnerProblem.value = action.problem
          if (action.type === 'refresh-state') {
            void refreshAssessmentState().then(() => Promise.all([loadMemory(), loadProfileModel()]))
              .catch(() => notify('训练数据刷新失败，请稍后重试。', true))
          } else if (action.type === 'refresh-pet') {
            const owner = state.value?.username
            void api<PetView>('/pet/state').then((pet) => {
              if (owner === state.value?.username) handlePetUpdated(pet)
            }).catch(() => notify('毛怪背包刷新失败，请稍后重试。', true))
          }
          else if (action.type === 'drawer' && action.drawer) openDrawer(action.drawer)
          else if (action.type === 'view' && action.view) switchView(action.view)
        }),
      )
    }
  }
})

onUnmounted(() => {
  clearInterval(pollTimer)
  clearInterval(dayTimer)
  window.removeEventListener('focus', updateTrainingDay)
  clearTimeout(toastTimer)
  window.removeEventListener('hashchange', handleHash)
  window.removeEventListener('keydown', onGlobalKeydown)
  desktopCleanups.forEach((fn) => fn())
})
</script>

<template>
  <div v-if="!state" class="boot-screen">
    <div class="brand-mark"><ChevronsLeftRight :size="18" /></div>
    <h1>循练</h1>
    <p v-if="!fatal">正在连接服务…</p>
    <p v-else role="alert">{{ fatal }}</p>
    <button v-if="fatal" class="button primary" @click="load">重试</button>
  </div>

  <div v-else class="studio-shell" :class="{ 'is-desktop': desktopMode }">
    <!-- ==================== 左侧 Arc 式极窄原生毛玻璃图标导航轨 ==================== -->
    <aside class="studio-rail" aria-label="客户端侧边导航轨">
      <div class="rail-top">
        <a href="#dashboard" class="rail-brand" title="循练 · 训练主场" @click.prevent="switchView('home')">
          <span>循</span>
        </a>

        <div class="rail-divider" />

        <nav class="rail-nav" aria-label="主视角切换">
          <button
            type="button"
            class="rail-btn"
            :class="{ active: view === 'home' || view === 'practice' }"
            :aria-current="view === 'home' ? 'page' : undefined"
            title="训练主场"
            @click="switchView('home')"
          >
            <Home :size="19" />
            <span>主场</span>
          </button>

          <button type="button" class="rail-btn" :class="{ active: view === 'coach' }"
            :aria-current="view === 'coach' ? 'page' : undefined" title="教练对话与训练计划" @click="openCoach()">
            <MessageSquare :size="19" /><span>教练</span>
            <em v-if="pendingChecks.length" class="rail-dot mono">{{ pendingChecks.length }}</em>
          </button>

          <button
            type="button"
            class="rail-btn"
            :class="{ active: view === 'library' }"
            :aria-current="view === 'library' ? 'page' : undefined"
            title="题库与路线"
            @click="switchView('library')"
          >
            <Compass :size="19" />
            <span>题库</span>
            <em v-if="upsolving.length" class="rail-dot mono">{{ upsolving.length }}</em>
          </button>

          <button
            type="button"
            class="rail-btn"
            :class="{ active: view === 'ability' }"
            :aria-current="view === 'ability' ? 'page' : undefined"
            title="能力画像"
            @click="switchView('ability')"
          >
            <BarChart3 :size="19" />
            <span>画像</span>
          </button>

          <button
            type="button"
            class="rail-btn accent-bolt"
            :title="desktopMode ? `全局指令岛 (${spotlightShortcut})` : '快捷指令 (Ctrl+K)'"
            @click="openQuickCommand"
          >
            <Zap :size="19" />
            <span>指令</span>
          </button>
        </nav>
      </div>

      <div class="rail-bottom">
        <button
          v-if="desktopMode"
          type="button"
          class="rail-btn pet-toggle"
          :class="{ 'is-live': petVisible }"
          title="召唤 / 隐藏桌面毛怪桌宠"
          @click="toggleDesktopPet"
        >
          <Sparkles :size="18" />
          <span>桌宠</span>
        </button>

        <button
          type="button"
          class="rail-btn"
          :title="theme === 'dark' ? '切换浅色模式' : '切换深色模式'"
          @click="toggleTheme"
        >
          <Sun v-if="theme === 'dark'" :size="18" />
          <Moon v-else :size="18" />
          <span>{{ theme === 'dark' ? '浅色' : '深色' }}</span>
        </button>

        <button
          type="button"
          class="rail-btn"
          :class="{ active: drawer === 'settings' }"
          title="个人与模型设置"
          @click="openDrawer('settings')"
        >
          <Settings2 :size="18" />
          <span>设置</span>
        </button>

        <button
          type="button"
          class="rail-avatar"
          :title="state.demo ? '登录个人空间' : workspace!.profile.name"
          @click="modal = state.demo ? 'auth' : 'account'"
        >
          {{ workspace!.profile.name.slice(0, 1) }}
        </button>
      </div>
    </aside>

    <!-- ==================== 主工作区（无边框顶条 + 景深微缩主画布 + 右侧磁吸抽屉轨） ==================== -->
    <div class="studio-workspace">
      <!-- 极轻无边框原生窗口顶条（客户端支持整条拖拽 + 自定义窗控） -->
      <header class="studio-topbar">
        <div class="topbar-left no-drag">
          <span class="topbar-brand-pill">
            <strong>循练</strong>
            <em class="mono">{{ desktopMode ? 'Desktop' : 'Studio' }}</em>
          </span>

          <button
            v-if="state.demo"
            type="button"
            class="demo-mode-pill"
            @click="authMode = 'register'; modal = 'auth'"
          >
            <UserPlus :size="13" />
            <span>演示空间 · 创建个人账号</span>
          </button>

          <button type="button" class="topbar-chip" @click="openCfBinding">
            <span class="status-dot" :class="{ online: canAssess }" />
            <span class="mono">{{ canAssess ? workspace!.profile.handle : '绑定 CF' }}</span>
            <strong
              v-if="canAssess && workspace!.sync.rating"
              class="mono"
              :style="{ '--rating-color': cfRank(workspace!.sync.rating).color }"
            >
              {{ workspace!.sync.rating }}
            </strong>
          </button>

          <button
            type="button"
            class="topbar-chip runner-chip"
            @click="openDrawer('runner')"
          >
            <Terminal :size="13" />
            <span class="mono">
              {{ toolchains?.cpp.available ? 'g++ Ready' : desktopMode ? '本地对拍' : '对拍台' }}
            </span>
          </button>
        </div>

        <div class="topbar-right no-drag">
          <button
            type="button"
            class="topbar-cmd-btn" aria-label="搜题或问毛怪" title="搜题或问毛怪"
            @click="commandPaletteOpen = true"
          >
            <Zap :size="13" />
            <span>搜题 / 问毛怪</span>
            <kbd class="mono">{{ desktopMode ? spotlightShortcut : 'Ctrl+K' }}</kbd>
          </button>

          <button
            type="button"
            class="topbar-action-btn"
            :disabled="syncJob.status === 'running' || !!busy"
            @click="syncCf('incremental')"
          >
            <RefreshCw :size="13" :class="{ spinning: syncJob.status === 'running' }" />
            <span>{{ syncJob.status === 'running' ? '同步中' : '同步 CF' }}</span>
          </button>

          <button
            type="button"
            class="topbar-action-btn primary"
            :disabled="!!busy"
            @click="openCoach()"
          >
            <SlidersHorizontal :size="13" />
            <span>{{ plan ? '调整计划' : '生成计划' }}</span>
          </button>

          <div v-if="desktopMode" class="win-controls" aria-label="窗口控制">
            <button type="button" class="win-btn" aria-label="最小化" @click="minimizeWin">
              <Minus :size="14" />
            </button>
            <button
              type="button"
              class="win-btn"
              :aria-label="isMaximized ? '还原窗口' : '最大化'"
              @click="toggleMaximizeWin"
            >
              <Copy v-if="isMaximized" :size="12" /><Square v-else :size="12" />
            </button>
            <button type="button" class="win-btn close" aria-label="收到托盘" @click="closeWin">
              <X :size="14" />
            </button>
          </div>
        </div>
      </header>

      <!-- 主画布舞台（抽屉拉出时自动平滑景深微缩退让！） -->
      <main class="studio-canvas-stage" :class="{ receded: !!drawer }">
        <!-- ==================== 1. 训练主场 (方案二 · 跃动亮色工作室) ==================== -->
        <div v-if="view === 'home'" class="page-stage studio-home">
          <div
            v-if="syncJob.status === 'running' || syncJob.status === 'error'"
            class="notice"
            :class="{ error: syncJob.status === 'error' }"
            role="status"
          >
            <RefreshCw :size="15" :class="{ spinning: syncJob.status === 'running' }" />
            {{ syncJob.message }}
          </div>

          <section v-if="detachedPractices.length" class="notice">
            <span>未完成的单题陪练：</span>
            <button v-for="[id, session] in detachedPractices" :key="id" class="text-button" @click="enterPractice(id)">
              继续 {{ session.title || session.problemId }}
            </button>
          </section>

          <section v-if="showOnboarding" class="panel onboarding-strip" aria-label="新账号快速引导">
            <div class="onboarding-head">
              <div>
                <strong>安排第一次训练</strong>
                <button type="button" class="text-button ml-6" @click="openLearning()">试试微练习 <ArrowRight :size="13" /></button>
              </div>
              <button type="button" class="text-button" @click="onboardingDismissed = true">暂不需要</button>
            </div>
            <div class="onboarding-steps">
              <button type="button" class="onboard-step" :class="{ done: canAssess }" @click="openCfBinding">
                <span class="step-idx mono">{{ canAssess ? '✓' : '1' }}</span>
                <div>
                  <strong>绑定 CF Handle 或设起点</strong>
                  <small>{{ canAssess ? `已绑定 ${workspace!.profile.handle}` : '自动同步提交历史与段位' }}</small>
                </div>
              </button>
              <button type="button" class="onboard-step" @click="openDrawer('settings')">
                <span class="step-idx mono">2</span>
                <div>
                  <strong>选定主攻专题与每日时长</strong>
                  <small>当前：{{ workspace!.profile.topics.slice(0, 3).join(' / ') || '未选择' }}</small>
                </div>
              </button>
              <button type="button" class="onboard-step" :class="{ done: tasks.length > 0 }" :disabled="!!busy" @click="generate">
                <span class="step-idx mono">{{ tasks.length ? '✓' : '3' }}</span>
                <div>
                  <strong>预览本周训练计划</strong>
                  <small>{{ tasks.length ? `已排入 ${tasks.length} 道题` : '按你的薄弱点与时间预算排题' }}</small>
                </div>
              </button>
            </div>
          </section>

          <!-- 当前起点、目标与今日训练 -->
          <section class="studio-hero-panorama" aria-label="训练起点和目标">
            <div class="hero-heatmap-zone">
              <div class="hero-title-cluster">
                <h1>{{ workspace!.profile.name }}</h1>
                <span
                  class="rank-badge mono"
                  :style="{
                    color: rankStyle.color,
                    background: rankStyle.bg,
                    borderColor: rankStyle.border,
                  }"
                >
                  {{ trainingLevel ?? '—' }} · {{ rankStyle.label }}
                </span>
                <span v-if="competitionCountdown !== null && competitionCountdown >= 0" class="countdown-text mono">
                  <Target :size="13" />距目标赛 {{ competitionCountdown }} 天
                </span>
              </div>

              <div class="hero-metrics-strip">
                <span class="vivid-pill green mono">
                  🔥 连击 {{ profileModel?.currentStreak ?? 0 }} 天 · {{ canAssess ? workspace!.sync.solvedCount : 0 }} AC
                </span>
                <span class="vivid-pill indigo mono">
                  本周 {{ completed.length }}/{{ tasks.length }} 题
                </span>
                <span v-if="profileModel?.samples" class="vivid-pill slate mono">
                  独立率 {{ Math.round(profileModel.independentRate * 100) }}%
                </span>
              </div>

              <p class="hero-goal-line">
                {{ workspace!.profile.goal }}
                <template v-if="workspace!.profile.topics.length">
                  <span class="dot-sep">·</span>
                  <span>{{ workspace!.profile.topics.slice(0, 3).join(' / ') }}</span>
                </template>
              </p>

            </div>
            <div class="home-shortcuts">
              <button class="button outline" @click="openCoach()"><MessageSquare :size="15" />和教练聊聊</button>
              <button class="text-button" @click="quietPet = !quietPet">{{ quietPet ? '显示毛怪' : '收起毛怪' }}</button>
            </div>
          </section>

          <section class="today-grid" :class="{ quiet: quietPet }" aria-label="今天的训练">
            <!-- Left 6 Cols: High-Contrast Dark Focus Stage -->
            <article class="focus-pillar-card kinetic-tile">
              <div class="focus-pillar-top">
                <span class="focus-kicker">{{ focusLabel }} · {{ currentPlanWeek ? '本周' : '本期' }} {{ completed.length }}/{{ tasks.length }}</span>
                <div v-if="tasks.length" class="week-beads" role="group" aria-label="切换本周聚焦题">
                  <button
                    v-for="(t, i) in tasks"
                    :key="t.id"
                    type="button"
                    class="week-bead"
                    :class="{
                      active: heroTask?.id === t.id,
                      done: ['independent', 'editorial', 'synced', 'assisted', 'unverified'].includes(t.status),
                    }"
                    :title="`第 ${i + 1} 题：${problemMap[t.problemId]?.title || t.problemId}`"
                    :aria-label="(problemMap[t.problemId]?.code || t.problemId) + ' 切换聚焦题'"
                    :aria-pressed="heroTask?.id === t.id"
                    @click="focusedTaskId = t.id"
                  />
                </div>
                <span v-if="heroProblem?.rating" class="focus-rating mono">CF {{ heroProblem.rating }}</span>
              </div>

              <div v-if="heroTask && heroProblem" class="focus-pillar-body">
                <div class="focus-prob-code mono">{{ heroProblem.code }} · {{ weekdays[heroTask.day] }} · 估 {{ heroTask.minutes }}m</div>
                <h2>{{ heroProblem.title }}</h2>
                <p class="focus-rationale">
                  {{ heroTask.reason || `聚焦 ${(heroProblem.tags || []).slice(0, 2).join(' / ') || '核心算法'} 训练。` }}
                </p>
                <div class="focus-tags">
                  <span v-for="tag in (heroProblem.tags || []).slice(0, 3)" :key="tag">{{ tag }}</span>
                </div>
              </div>
              <div v-else class="focus-pillar-body">
                <h2>{{ plan ? '当前没有待做题' : '开始第一道练习' }}</h2>
                <p class="focus-rationale">直接选一道题开始写代码，或让教练按你的时间和目标排题。</p>
                <div class="focus-pillar-actions">
                  <button class="focus-cta" @click="practiceTopic('')">去题库练习</button>
                  <button class="focus-ghost" @click="generate">生成计划草稿</button>
                </div>
              </div>

              <div v-if="heroTask && heroProblem" class="focus-pillar-actions">
                <button v-if="taskPractices[heroTask.id] || !reviewedTaskIds.includes(heroTask.id)"
                  type="button" class="focus-cta shine-btn" @click="openPractice(heroTask)">
                  <Play :size="14" />{{ taskPractices[heroTask.id]?.finishedAt ? '查看练习' : taskPractices[heroTask.id] ? '继续陪练' : '立即陪练' }}
                </button>
                <button v-if="!reviewedTaskIds.includes(heroTask.id)" type="button" class="focus-ghost" @click="openPractice(heroTask, true)">
                  <Terminal :size="14" />自动对拍
                </button>
                <a :href="heroProblem.url" target="_blank" rel="noopener noreferrer" class="focus-ghost">
                  原题<ArrowUpRight :size="14" />
                </a>
                <button v-if="!taskPractices[heroTask.id]?.finishedAt" type="button" class="focus-ghost" @click="openFeedback(heroTask)">
                  <MessageSquare :size="14" />{{ reviewedTaskIds.includes(heroTask.id) ? '查看复盘' : '复盘' }}
                </button>
              </div>
            </article>

            <MaoGuaiCompanionCard
              v-if="!quietPet"
              :key="state.username"
              :streak="profileModel?.currentStreak ?? 0"
              :today-ac="todayAcCount"
              :solved-count="canAssess ? workspace!.sync.solvedCount : 0"
              :feedback="workspace!.feedback"
              :profile-model="profileModel"
              :upsolving="upsolving"
              :next-task="heroTask?.status === 'todo' ? heroTask : nextTask"
              :next-problem="heroTask?.status === 'todo' ? heroProblem : nextProblem"
              :celebrate-key="celebrateKey"
              :desktop-mode="desktopMode"
              :pet="state.pet || null"
              @toggle-pet="toggleDesktopPet"
              @pet-updated="handlePetUpdated"
              @start-task="openPractice"
              @add-upsolving="addProblemToPlan"
            />
          </section>

          <section class="memory-ribbon" aria-label="教练提醒">
            <div><Sparkles :size="17" /><strong>{{ nextCheck ? '换题复测' : '教练记忆' }}</strong>
              <span v-if="nextCheck">{{ nextCheck.topic }} · {{ nextCheck.cause }}，已在 {{ nextCheck.problemCount }} 道题中出现</span>
              <span v-else-if="memoryData.recall?.cards.length">{{ memoryData.recall.cards[0].reason }} · {{ memoryData.recall.cards[0].skill }}</span>
              <span v-else-if="topRecurringMistake">{{ topRecurringMistake.reminder }}</span>
              <span v-else>{{ activeMemories.length }} 条有效记录 · 完成复盘后，可以更正教练的判断。</span>
            </div>
            <div>
              <button v-if="nextCheck" class="text-button" :disabled="!!busy" @click="scheduleRetest(nextCheck.id)">安排复测</button>
              <button class="text-button" @click="switchView('ability')">实战复盘</button>
              <button class="text-button" @click="openCoach('memory')">
                {{ memoryData.recall?.cards.length ? '今日回想 · ' + memoryData.recall.cards.length + ' 张' : '查看记忆' }} <ArrowRight :size="13" />
              </button>
            </div>
          </section>

          <section class="studio-pillars-grid" aria-label="训练工具与记录">
            <details class="panel heatmap-disclosure">
              <summary>训练日历 · 近 90 天活跃 {{ profileModel?.activeDays90 || 0 }} 天</summary>
              <ActivityHeatmap
                borderless
                :days="profileModel?.activityHeatmap || []"
                :streak="profileModel?.currentStreak"
                :active-days="profileModel?.activeDays90"
              />
            </details>

            <div class="launch-tiles-grid">
              <!-- Widget 1: CF Upsolving Live Queue -->
              <div class="launch-tile tile-amber kinetic-tile widget-tile">
                <div class="tile-top clickable-head" @click="openDrawer('upsolving')">
                  <div class="widget-title-pair">
                    <span class="tile-icon amber"><Flame :size="17" /></span>
                    <h3>CF 补题清单</h3>
                  </div>
                  <span class="tile-pill amber mono">{{ upsolving.length }} 题</span>
                </div>
                <div v-if="upsolving.length" class="upsolve-mini-list">
                  <div v-for="item in upsolving.slice(0, 2)" :key="item.problemId" class="upsolve-mini-row">
                    <span class="upsolve-mini-name">
                      <strong class="mono">{{ item.problem?.code || item.problemId }}</strong>
                      {{ item.problem?.title || '' }}
                    </span>
                    <button
                      type="button"
                      class="mini-add-btn"
                      :disabled="item.inPlan || !!busy"
                      @click.stop="addProblemToPlan(item.problemId)"
                    >
                      {{ item.inPlan ? '已排' : '+计划' }}
                    </button>
                  </div>
                </div>
                <p v-else class="widget-empty-note" @click="openDrawer('upsolving')">
                  暂无遗留 WA / TLE，保持清零节奏 ✨
                </p>
              </div>

              <!-- Widget 2: Unified Runner & Stress Hub -->
              <div class="launch-tile tile-cyan kinetic-tile widget-tile">
                <div class="tile-top clickable-head" @click="openDrawer('runner')">
                  <div class="widget-title-pair">
                    <span class="tile-icon cyan"><Terminal :size="17" /></span>
                    <h3>对拍与评测台</h3>
                  </div>
                  <span class="tile-pill cyan mono">{{ toolchains?.cpp.available ? 'g++ 就绪' : desktopMode ? '桌面引擎' : '对拍台' }}</span>
                </div>
                <p class="widget-sub-note">
                  {{ companionStatus?.listening ? `Companion :${companionStatus.port} 监听中 · 秒级跑样例` : '本机样例秒测 · 支持三程序对拍与 Docker 隔离压测' }}
                </p>
                <div class="widget-quick-row">
                  <button
                    v-if="heroProblem"
                    type="button"
                    class="widget-chip-btn"
                    @click="openRunnerWithProblem({ id: heroProblem.id, code: heroProblem.code, name: heroProblem.title, url: heroProblem.url, tests: [] })"
                  >
                    载入 {{ heroProblem.code }}
                  </button>
                  <button type="button" class="widget-chip-btn" :disabled="!!busy" @click="openCounterexampleLab">
                    反例体验 706B
                  </button>
                </div>
              </div>

              <!-- Widget 3: Weekly Growth Receipt & Recurring Mistake Insight -->
              <div class="launch-tile tile-indigo tile-wide kinetic-tile widget-tile">
                <div class="tile-wide-left">
                  <div class="tile-wide-title">
                    <span class="tile-icon indigo"><TrendingUp v-if="(profileModel?.utility?.slope ?? 0) >= 0" :size="17" /><TrendingDown v-else :size="17" /></span>
                    <h3>本周成长回执</h3>
                    <span v-if="profileModel?.utility && profileModel.utility.samples >= 2" class="tile-pill indigo mono">
                      效用 {{ profileModel.utility.avgUtility >= 0 ? '+' : '' }}{{ profileModel.utility.avgUtility.toFixed(2) }}
                    </span>
                  </div>
                  <p>
                    {{ profileModel?.utility?.receipt || `已积累 ${recentFeedback.length} 条复盘与 ${workspace!.history.length} 个计划版本，持续复盘将生成个性化效用曲线。` }}
                  </p>
                  <p v-if="topRecurringMistake" class="mistake-alert-line">
                    <AlertTriangle :size="13" />
                    高频错因「{{ topRecurringMistake.name }}」({{ topRecurringMistake.count }} 题)：{{ topRecurringMistake.reminder }}
                  </p>
                </div>
                <div class="widget-wide-actions">
                  <button type="button" class="tile-action-badge" @click="openDrawer('coach', 'journal')">查看复盘</button>
                  <button type="button" class="tile-action-badge ghost" @click="openDrawer('templates', 'history')">
                    计划历史 ({{ workspace!.history.length }})
                  </button>
                </div>
              </div>
            </div>
          </section>

          <!-- 本周计划 -->
          <section class="studio-schedule-section">
            <div class="schedule-rhythm-head">
              <div class="schedule-rhythm-left">
                <h2>
                  本周训练节奏
                  <span class="count-label mono">{{ completed.length }}/{{ tasks.length }}</span>
                </h2>
                <span class="mono muted small-text">{{ weekLabel }} · {{ scheduledMinutes }}/{{ budget }} 分钟</span>
              </div>

              <div class="schedule-rhythm-actions">
                <button v-if="workspace!.history.length" class="text-button" :disabled="!!busy" @click="undo">
                  <Undo2 :size="14" />撤销
                </button>
                <button class="text-button" :disabled="!plan" @click="exportPlan">
                  <Download :size="14" />导出
                </button>
                <button class="button outline compact-btn" :disabled="!!busy" @click="generate">
                  <Plus :size="14" />预览新计划
                </button>
                <button
                  type="button"
                  class="expand-schedule-btn"
                  @click="scheduleExpanded = !scheduleExpanded"
                >
                  <span>{{ scheduleExpanded ? '收起完整排期' : '展开清单 / 周历' }}</span>
                  <ChevronUp v-if="scheduleExpanded" :size="15" />
                  <ChevronDown v-else :size="15" />
                </button>
              </div>
            </div>

            <!-- Compact Interactive Rhythm Strip (Always visible, crisp, non-cluttered) -->
            <div v-if="!scheduleExpanded && tasks.length" class="rhythm-chip-strip">
              <button
                v-for="task in tasks"
                :key="task.id"
                type="button"
                class="rhythm-task-chip"
                :class="{
                  focused: heroTask?.id === task.id,
                  done: ['independent', 'editorial', 'synced', 'assisted', 'unverified'].includes(task.status),
                }"
                @click="focusedTaskId = task.id"
              >
                <span class="rhythm-status-dot" />
                <span class="mono rhythm-day">{{ weekdays[task.day] }}</span>
                <strong>{{ problemMap[task.problemId]?.code || task.problemId }}</strong>
                <span class="rhythm-name">{{ problemMap[task.problemId]?.title || '' }}</span>
              </button>
            </div>

            <!-- Expanded Full Weekly List / Calendar + Preflight + Explanation -->
            <div v-if="scheduleExpanded" class="expanded-schedule-body">
              <div class="expanded-tools-row">
                <div class="subtab-bar compact-tabs" role="tablist">
                  <button
                    type="button"
                    role="tab"
                    :aria-selected="scheduleMode === 'list'"
                    :class="{ active: scheduleMode === 'list' }"
                    @click="scheduleMode = 'list'"
                  >
                    <ListChecks :size="13" />清单
                  </button>
                  <button
                    type="button"
                    role="tab"
                    :aria-selected="scheduleMode === 'week'"
                    :class="{ active: scheduleMode === 'week' }"
                    @click="scheduleMode = 'week'"
                  >
                    <CalendarDays :size="13" />周历
                  </button>
                </div>

                <div v-if="scheduleMode === 'list'" class="day-filter-pills">
                  <button type="button" :class="{ active: selectedDay === -1 }" @click="selectedDay = -1">
                    全部
                  </button>
                  <button
                    v-for="(day, index) in weekdays"
                    :key="day"
                    type="button"
                    :class="{ active: selectedDay === index, today: index === todayIndex && currentPlanWeek }"
                    @click="selectedDay = selectedDay === index ? -1 : index"
                  >
                    {{ index === todayIndex && currentPlanWeek ? '今' : day.slice(1) }}
                  </button>
                </div>
              </div>

              <div v-if="preflightChecks.length" class="preflight-box">
                <strong>训练前自检</strong>
                <ul>
                  <li v-for="item in preflightChecks" :key="item">{{ item }}</li>
                </ul>
              </div>
              <div v-if="plan?.explanation" class="plan-inline-note">
                <span class="quiet-badge">{{ plan.engine === 'model' ? 'AI 模型' : '规则引擎' }}</span>
                <span>{{ plan.explanation }}</span>
                <span v-if="plan.modelMessage" class="muted">（{{ plan.modelMessage }}）</span>
              </div>

              <template v-if="scheduleMode === 'list'">
                <TaskList
                  :tasks="visibleTasks"
                  :problems="problemMap"
                  :show-day="selectedDay < 0"
                  :practices="taskPractices"
                  :reviewed="reviewedTaskIds"
                  :can-remove="true"
                  @practice="openPractice"
                  @feedback="openFeedback"
                  @remove="removeTask"
                />
              </template>

              <template v-else>
                <div v-if="restPlanDays.length" class="rest-days-inline">
                  <span class="rest-label">空档 / 休：</span>
                  <span v-for="d in restPlanDays" :key="d.index" class="rest-pill mono">
                    {{ d.label }} {{ dayDate(d.index).getMonth() + 1 }}.{{ String(dayDate(d.index).getDate()).padStart(2, '0') }}
                    <em>{{ d.budget > 0 ? `余 ${d.budget}m` : '休' }}</em>
                  </span>
                </div>
                <div class="plan-week-stack">
                  <section
                    v-for="day in activePlanDays"
                    :key="day.index"
                    class="plan-day-card"
                    :class="{ 'is-today': day.index === todayIndex && currentPlanWeek }"
                  >
                    <div class="plan-day-heading">
                      <div>
                        <span class="day-name">{{ day.label }}</span>
                        <h3 class="mono">
                          {{ dayDate(day.index).getMonth() + 1 }}.{{ String(dayDate(day.index).getDate()).padStart(2, '0') }}
                          <small v-if="day.index === todayIndex && currentPlanWeek">今天</small>
                        </h3>
                      </div>
                      <span class="day-budget mono">
                        {{ day.dayTasks.reduce((sum, task) => sum + task.minutes, 0) }} / {{ day.budget }}m
                      </span>
                    </div>
                    <TaskList
                      :tasks="day.dayTasks"
                      :problems="problemMap"
                      :practices="taskPractices"
                      :reviewed="reviewedTaskIds"
                      :can-remove="true"
                      @practice="openPractice"
                      @feedback="openFeedback"
                      @remove="removeTask"
                    />
                  </section>
                </div>
              </template>
            </div>
          </section>
        </div>

        <!-- ==================== 2. 题库与路线 ==================== -->
        <div v-if="view === 'library'" class="page-stage">
          <div class="page-heading">
            <div>
              <h1>题库与路线</h1>
              <p class="mono">
                {{ state.catalogTotal.toLocaleString() }} 题 · {{ topics.length }} 专题 · 任意题支持一键加入本周排期
              </p>
            </div>
            <div class="subtab-bar" role="tablist">
              <button
                type="button"
                role="tab"
                :aria-selected="libraryTab === 'catalog'"
                :class="{ active: libraryTab === 'catalog' }"
                @click="libraryTab = 'catalog'"
              >
                全量题库
              </button>
              <button
                type="button"
                role="tab"
                :aria-selected="libraryTab === 'cf'"
                :class="{ active: libraryTab === 'cf' }"
                @click="libraryTab = 'cf'"
              >
                CF 补题与同步
                <span v-if="upsolving.length" class="tab-badge mono">{{ upsolving.length }}</span>
              </button>
              <button
                type="button"
                role="tab"
                :aria-selected="libraryTab === 'topics'"
                :class="{ active: libraryTab === 'topics' }"
                @click="libraryTab = 'topics'"
              >
                专题路线
              </button>
            </div>
          </div>

          <ProblemLibrary
            v-if="libraryTab === 'catalog'"
            :topics="topics"
            :revision="state.revision"
            :initial-topic="libraryTopic"
            :initial-completion="libraryCompletion"
            :initial-min-rating="libraryMinRating"
            :initial-max-rating="libraryMaxRating"
            :drill-label="libraryDrillLabel"
            :plan-problem-ids="planProblemIds"
            :busy="busy"
            @add-to-plan="addLibraryProblem"
            @practice="revisit"
            @clear-drill="clearLibraryDrill"
          />

          <CfSyncPage
            v-else-if="libraryTab === 'cf'"
            embedded
            :state="state"
            :job="syncJob"
            :busy="busy"
            :upsolving="upsolving"
            :upsolving-loading="upsolvingLoading"
            @connect="connectCf"
            @sync="syncCf"
            @cancel="cancelCf"
            @add-to-plan="addProblemToPlan"
            @refresh-upsolving="loadUpsolving"
          />

          <TopicsPage
            v-else
            embedded
            :state="state"
            :busy="busy"
            :plan-problem-ids="planProblemIds"
            @add="addTopic"
            @route="setTopics"
            @browse="browseTopic"
            @add-to-plan="addLibraryProblem"
          />
        </div>

        <!-- ==================== 3. 能力画像 ==================== -->
        <div v-if="view === 'ability'" class="page-stage">
          <AbilityAssessment
            :model="profileModel"
            :loading="profileLoading"
            :error="profileError"
            :demo="state.demo"
            :active-tab="abilityTab"
            @update:active-tab="selectAbilityTab"
            @refresh="refreshProfile"
            @locate="openPracticeCase"
            @open-plan="switchView('home')"
            @open-settings="openCfBinding"
            @drill-problems="drillToProblems"
          >
            <template #practice>
              <PracticeProfile :key="state.username" v-model:selection="profileSelection"
                :state="state" :problems="problemMap" :memory="memoryData" :busy="!!busy || !!memoryBusy"
                :planned="currentPlanWeek ? tasks.filter(t => t.status === 'todo') : []" :refresh-key="profileReload"
                @login="modal = 'auth'" @journal="locateReview" @discuss="discussProblem" @code="inspectCode"
                @settings="openCfBinding" @browse="practiceTopic" @practice="revisit" @replay="openRunnerWithProblem"
                @memory="openCoach('memory')" @retest="scheduleRetest" @update="profileNoteSaved" @refresh="refreshProfile" @diagnosed="memoryChanged" />
            </template>
            <template #learning>
              <LearningPage :key="state.username" :state="state" :initial-question="learningQuestion"
                @update="handleLearningUpdate" @settings="openDiagnosticSettings" @memory="openCoach('memory')" @route="setTopics" />
            </template>
            <TimedAssessment
              :key="state.username"
              :problems="problemMap"
              :sync-job="syncJob"
              :ready="canAssess"
              :demo="state.demo"
              :refresh-workspace="refreshAssessmentState"
              @sync="syncCf('incremental')"
            />
          </AbilityAssessment>
        </div>

        <div v-if="view === 'coach'" class="page-stage coach-page">
          <div class="coach-top">
            <div><h1>训练教练</h1><p>{{ workspace!.profile.goal }}</p></div>
            <nav class="coach-tabs" aria-label="教练工作区">
              <button v-for="t in coachTabs" :key="t.key" type="button" :class="{ active: coachTab === t.key }"
                :aria-pressed="coachTab === t.key" @click="openCoach(t.key)">
                {{ t.name }}<b v-if="t.key === 'memory' && pendingChecks.length" title="待复测">{{ pendingChecks.length }} 待测</b>
              </button>
            </nav>
          </div>
          <div v-show="coachTab === 'workspace'" class="coach-columns">
            <CodeWorkspace ref="coachChat" :key="state.username" v-model:instruction="instruction"
              :ai-configured="!state.demo && state.aiConfigured" :demo="state.demo" :level="trainingLevel ?? 0"
              :review-count="recentFeedback.length" :memory-count="activeMemories.length"
              :focus-id="heroProblem?.id" :focus-code="heroProblem?.code"
              :previewing="busy === 'adjust'" :plan-reply="workspace!.proposal?.reason || ''"
              @notify="notify" @refresh="memoryChanged" @settings="openDrawer('settings')"
              @memory="openCoach('memory')" @preview="propose" />
            <CoachSchedule :key="state.username" :plan="plan" :proposal="workspace!.proposal" :problems="problemMap"
              :instruction="instruction" :busy="busy" :stale="stalePlan" :level="trainingLevel ?? 0"
              :topics="workspace!.profile.topics" :can-undo="!!workspace!.history.length"
              @preview="propose" @discard="dismissDraft" @accept="acceptProposal" @undo="undo" @practice="openPractice"
              @settings="openDrawer('settings')" />
          </div>
          <RecallPanel v-if="coachTab === 'memory' && memoryData.recall" :key="'recall-' + state.username"
            :feedback="workspace!.feedback" @ask="discussRecall"
            :deck="memoryData.recall" :demo="state.demo" :scheduled="scheduledChecks" :observations="memoryData.observations"
            :busy="!!memoryBusy || !!busy" @updated="receiveRecall" @refresh="loadMemory" @locate="locateReview"
            @retest="scheduleRetest" @learn="openLearning" @practice="switchView('ability')" />
          <MemoryPanel v-if="coachTab === 'memory'" :key="state.username"
            :observations="memoryData.observations" :events="memoryData.events" :tracks="memoryData.recall?.tracks"
            :scheduled="scheduledChecks" :busy="memoryBusy || busy"
            @correct="correctMemory" @remove="removeMemory" @add="addMemory" @refresh="loadMemory"
            @retest="scheduleRetest" @locate="locateReview" />
          <template v-if="coachTab === 'journal'">
          <section class="panel review-panel">
            <div class="panel-heading">
              <h2>复盘记录 <span class="count-label mono">{{ filteredReviews.length }}</span></h2>
              <span class="muted small-text">共训练 {{ trainedMinutes }} 分钟 · 待确认记录优先</span>
            </div>
            <div class="review-filters">
              <button :class="{chosen: !journalStatus}" @click="journalStatus = ''">全部 · {{ recentFeedback.length }}</button>
              <button v-for="outcome in ['independent','assisted','editorial','unverified','stuck']" :key="outcome"
                :class="{ chosen: journalStatus === outcome }" :aria-pressed="journalStatus === outcome"
                @click="journalStatus = journalStatus === outcome ? '' : outcome">
                {{ outcomeLabel(outcome) }} · {{ recentFeedback.filter(f => f.outcome === outcome).length }}
              </button>
            </div>
            <input v-model.trim="journalSearch" type="search" aria-label="搜索复盘" placeholder="搜索题号、错因、心得或日期" />
            <article v-for="item in filteredReviews" :key="item.id" class="review-entry">
              <div class="review-status" :class="item.outcome">
                <CheckCircle2 v-if="item.outcome === 'independent'" :size="15" />
                <BookOpen v-else-if="item.outcome === 'editorial'" :size="15" />
                <CircleHelp v-else :size="15" />
              </div>
              <div class="review-body">
                <div class="review-title">
                  <h3>{{ problemMap[item.problemId]?.title || item.problemId }}</h3>
                  <span class="status-label" :class="item.outcome">
                    {{ outcomeLabel(item.outcome) }}
                  </span>
                </div>
                <div v-if="item.outcome === 'unverified'" class="pending-review">
                  <p>这道题已经通过。补充通过前的求助情况后，教练才会把它计入独立率。</p>
                  <label v-if="item.reviewClaimId && !item.checkedTarget" class="confirm-retest">
                    <input v-model="confirmedChecks[item.id]" type="checkbox" />我独立检查过这次复测的目标
                  </label>
                  <button class="button outline" :disabled="!!busy" @click="confirmPass(item.id,'none')">我独立完成了</button>
                  <button class="button outline" :disabled="!!busy" @click="confirmPass(item.id,'used')">我用过提示或题解</button>
                </div>
                <p v-if="item.confirmedCause">已确认错因{{ item.confirmedTopic ? ' · ' + item.confirmedTopic : '' }} · {{ item.confirmedCause }}</p>
                <p v-if="item.mistakeNote">{{ item.confirmedCause != null ? '待核对' : '卡点' }} · {{ item.mistakeNote }}</p>
                <button type="button" class="text-button" @click="openPracticeCase(item.problemId)">回看实战记录 ↗</button>
                <p v-if="item.note">{{ item.note }}</p>
                <p v-if="item.editorialNotes">题解 · {{ item.editorialNotes }}</p>
                <p v-if="item.firstHelpAt" class="muted small-text">本次有教练或毛怪的同题提示记录</p>
                <div v-if="item.causes && item.causes.length" class="cause-tags">
                  <span v-for="cause in item.causes" :key="cause">{{ cause }}</span>
                </div>
                <div class="task-meta mono">
                  <span>{{ problemMap[item.problemId]?.code }}</span>
                  <span class="icon-text"><Clock3 :size="12" />{{ item.minutes }}m</span>
                  <time>{{ formatDate(item.createdAt) }}</time>
                </div>
              </div>
            </article>
            <div v-if="!filteredReviews.length" class="empty-state">暂无符合条件的复盘。</div>
          </section>
          </template>
        </div>

        <!-- ==================== 单题陪练 ==================== -->
        <PracticeSession
          v-if="view === 'practice' && practiceTaskId"
          :key="state.username + ':' + practiceTaskId"
          :username="state.username"
          :task-id="practiceTaskId"
          :demo="state.demo"
          :ai-configured="state.aiConfigured"
          :sync-status="syncJob.status"
          :open-stress="showStressOnEnter"
          :origin="practiceOrigin"
          @back="switchView(practiceOrigin)"
          @profile="openPracticeCase"
          @sync="syncCf('incremental')"
          @saved="refreshPracticeState"
          @memory="openCoach('memory')"
          @practice="enterPractice"
          @send-to-runner="openRunnerWithProblem"
        />
      </main>

      <!-- ==================== 实体可见的右侧边缘磁吸抽屉拉轨 ==================== -->
      <nav class="magnetic-edge-rail" aria-label="右侧工作抽屉快捷拉轨">
        <button
          type="button"
          class="edge-tab edge-amber"
          :class="{ active: drawer === 'upsolving' }"
          @click="openDrawer('upsolving')"
        >
          <span>补</span><span>题</span>
          <em v-if="upsolving.length" class="edge-badge mono">{{ upsolving.length }}</em>
        </button>

        <button
          type="button"
          class="edge-tab edge-cyan"
          :class="{ active: drawer === 'runner' }"
          @click="openDrawer('runner')"
        >
          <span>对</span><span>拍</span>
        </button>

        <button
          type="button"
          class="edge-tab edge-indigo"
          :class="{ active: view === 'coach' }"
          @click="openDrawer('coach', 'journal')"
        >
          <span>复</span><span>盘</span>
        </button>

        <button
          type="button"
          class="edge-tab edge-slate"
          :class="{ active: drawer === 'templates' }"
          @click="openDrawer('templates', 'templates')"
        >
          <span>方</span><span>案</span>
        </button>
      </nav>
    </div>

    <!-- ==================== 统一右侧景深滑出工作台抽屉 ==================== -->
    <SlideDrawer
      :open="!!drawer"
      :wide="drawerMeta.wide"
      :title="drawerMeta.title"
      :subtitle="drawerMeta.subtitle"
      @close="drawer = null"
    >
      <template #actions>
        <button
          v-if="drawer === 'settings' && draft"
          class="button primary compact-btn"
          :disabled="!!busy"
          form="profile-form"
          type="submit"
        >
          <Check :size="14" />{{ busy === 'profile' ? '保存中' : '保存设置' }}
        </button>
      </template>

      <template #tabs>
        <div class="drawer-hub-switcher" role="tablist">
          <button type="button" :class="{ active: drawer === 'upsolving' }" @click="openDrawer('upsolving')">
            <Flame :size="13" />补题 ({{ upsolving.length }})
          </button>
          <button type="button" :class="{ active: drawer === 'runner' }" @click="openDrawer('runner')">
            <Terminal :size="13" />本地对拍
          </button>
          <button type="button" :class="{ active: view === 'coach' }" @click="openDrawer('coach', coachTab)">
            <Code2 :size="13" />教练与代码
          </button>
          <button type="button" :class="{ active: drawer === 'templates' }" @click="openDrawer('templates', templateTab)">
            <Bookmark :size="13" />方案库
          </button>
          <button type="button" :class="{ active: drawer === 'settings' }" @click="openDrawer('settings')">
            <Settings2 :size="13" />设置
          </button>
        </div>

        <div v-if="drawer === 'templates'" class="subtab-bar compact-tabs" role="tablist">
          <button type="button" :class="{ active: templateTab === 'templates' }" @click="templateTab = 'templates'">
            精选方案库
          </button>
          <button type="button" :class="{ active: templateTab === 'history' }" @click="templateTab = 'history'">
            版本历史 ({{ workspace!.history.length }})
          </button>
        </div>
      </template>

      <!-- Drawer 1: CF Upsolving -->
      <template v-if="drawer === 'upsolving'">
        <UpsolvingPanel
          :items="upsolving"
          :loading="upsolvingLoading"
          :busy="busy"
          @add-to-plan="addProblemToPlan"
          @refresh="loadUpsolving"
          @view-all="drawer = null; openUpsolvingPage()"
        />
      </template>

      <!-- Drawer 2: Local g++ / Python Sample Runner & Competitive Companion -->
      <template v-else-if="drawer === 'runner'">
        <LocalRunnerPanel
          :active-problem="runnerProblem"
          :username="state.demo ? '' : state.username"
          :ai-configured="state.aiConfigured"
          @diagnosed="memoryChanged"
          :desktop-mode="desktopMode"
          @celebrate="handleRunnerCelebrate"
          @notify="notify"
          @open-docker-demo="drawer = null; openCounterexampleLab()"
        />
      </template>

      <!-- Drawer 3: Plan Templates & Version History -->
      <template v-else-if="drawer === 'templates'">
        <PlanTemplates
          v-if="templateTab === 'templates'"
          embedded
          :demo="state.demo"
          :has-plan="!!plan"
          :revision="state.revision"
          :username="state.username"
          :problems="problemMap"
          :pending-intent="busy ? null : pendingTemplateIntent"
          @use="useTemplate"
          @notify="notify"
          @login-required="requireTemplateLogin"
          @intent-consumed="clearTemplateIntent"
        />

        <section v-else class="panel plan-history">
          <div class="panel-heading">
            <h2>历史版本（最近 {{ workspace!.history.length }} 版）</h2>
            <span class="muted small-text">恢复任意版本均保留复盘，恢复本身可撤销</span>
          </div>
          <div v-if="!workspace!.history.length" class="empty-state">暂无历史版本快照。</div>
          <div v-else class="history-list">
            <article
              v-for="item in [...workspace!.history].reverse()"
              :key="item.version + ':' + (item.createdAt || item.weekStart)"
              class="history-item"
            >
              <div>
                <strong class="mono">v{{ item.version }}</strong>
                <small class="mono">
                  {{ item.createdAt ? formatDate(item.createdAt) : '早期' }} · {{ item.weekStart }} · {{ item.tasks.length }} 题
                </small>
                <p>{{ item.explanation }}</p>
              </div>
              <button class="button outline" :disabled="!!busy" @click="restoreVersion(item.version)">
                恢复此版
              </button>
            </article>
          </div>
        </section>
      </template>

      <!-- Drawer 5: Profile & Model Settings -->
      <template v-else-if="drawer === 'settings' && draft">
        <form id="profile-form" class="drawer-settings-stack" @submit.prevent="saveProfile">
          <section class="panel form-panel">
            <h2>训练目标</h2>
            <label>昵称<input v-model="draft.name" required maxlength="30" /></label>
            <label>
              阶段目标
              <textarea v-model="draft.goal" maxlength="300" rows="2" />
            </label>
            <div class="two-col-fields">
              <label>
                难度基准来源
                <select v-model="draft.manualLevel">
                  <option :value="false">跟随已同步 CF Rating</option>
                  <option :value="true">手动设定目标分</option>
                </select>
              </label>
              <label>
                训练起点 (CF Rating)
                <input
                  v-if="draft.manualLevel"
                  v-model.number="draft.level"
                  type="number"
                  min="1"
                  max="3500"
                  step="1"
                  required
                />
                <input v-else :value="trainingLevel ?? ''" type="number" disabled />
              </label>
            </div>
            <div class="field-label">重点专题</div>
            <TopicPicker v-model="draft.topics" :topics="topics" />
            <div class="two-col-fields">
              <label>目标比赛日期<input v-model="draft.competitionDate" type="date" /></label>
              <label>荣誉与参赛经历<input v-model="draft.achievements" maxlength="800" /></label>
            </div>
          </section>

          <section class="panel form-panel">
            <h2>每周可用时间（分钟）</h2>
            <div class="time-inputs">
              <label v-for="(day, index) in weekdays" :key="day">
                {{ day }}
                <input v-model.number="draft.dailyMinutes[index]" type="number" min="0" max="480" required />
                <span class="mono">m</span>
              </label>
            </div>
          </section>

          <section id="cf-binding-section" class="panel form-panel">
            <div class="panel-heading">
              <h2>Codeforces 绑定</h2>
              <Link2 :size="15" />
            </div>
            <label>
              CF Handle
              <input v-model.trim="draft.handle" maxlength="24" placeholder="填写公开用户名" autocomplete="off" />
            </label>
            <button
              class="button outline full-width"
              type="button"
              :disabled="!!busy || syncJob.status === 'running' || !typedHandle"
              @click="connectCf(typedHandle)"
            >
              <RefreshCw :size="14" :class="{ spinning: syncJob.status === 'running' }" />
              {{ syncJob.status === 'running' ? '同步中' : handleChanged ? '绑定并同步' : '同步提交记录' }}
            </button>
            <p v-if="typedHandle && handleChanged" class="panel-note">仅保存新的 Handle，其他设置可稍后保存。首次同步用于建立历史记录。</p>
            <p v-if="syncJob.status !== 'idle'" class="sync-message" role="status">{{ syncJob.message }}</p>
            <div v-if="workspace!.sync.syncedAt" class="sync-details mono">
              <span>{{ workspace!.sync.handle }}<template v-if="workspace!.sync.rating != null"> · CF {{ workspace!.sync.rating }}</template></span>
              <strong>{{ workspace!.sync.submissionCount }} 提交 / {{ workspace!.sync.solvedCount }} AC</strong>
              <small>{{ formatDate(workspace!.sync.syncedAt) }}</small>
            </div>
          </section>

          <section id="ai-settings-section" class="panel form-panel">
            <h2>大模型教练配置</h2>
            <div class="engine-status">
              <span class="status-dot" :class="{ online: state.aiConfigured }" />
              {{ state.aiSettings.unreadable ? '本机模型配置无法读取，请重新保存'
                : state.aiConfigured ? '已启用 AI 自动错因分析' : '当前账号未配置模型，使用本机分析' }}
            </div>
            <p v-if="state.demo" class="panel-note">登录个人账号后可配置自己的 Chat Completions 模型 API。</p>
            <template v-else>
              <p class="panel-note">配置按本机账号加密保存。自动分析只发送公开题号、题目标签和调试摘要，可能产生 API 费用。源码、文件路径和样例原文不会随摘要发送。错因经你确认后才加入长期记忆。</p>
              <p v-if="usesLegacyDeepSeek" class="panel-note">DeepSeek 官方旧名称 {{ state.aiSettings.model }} 已兼容为 deepseek-flash。已保存的设置保持原样。</p>
              <button v-if="!aiDraft.baseUrl && !aiDraft.model && !aiDraft.apiKey" type="button" class="button outline"
                :disabled="!!busy" @click="aiDraft = {baseUrl:'https://api.deepseek.com', model:'deepseek-flash', apiKey:''}">
                填入 DeepSeek 官方地址和模型
              </button>
              <p v-if="aiEdited" class="panel-note" role="status">有未保存的模型设置，可点上方「保存设置」或下方「保存配置」。</p>
              <label>
                Base URL
                <input
                  v-model.trim="aiDraft.baseUrl"
                  maxlength="500"
                  placeholder="https://api.example.com/v1"
                  autocomplete="off"
                  spellcheck="false"
                  @keydown.enter.prevent="saveAiSettings"
                />
              </label>
              <label>
                Model ID
                <input
                  v-model.trim="aiDraft.model"
                  maxlength="160"
                  placeholder="deepseek-flash / gpt-4o-mini"
                  autocomplete="off"
                  spellcheck="false"
                  @keydown.enter.prevent="saveAiSettings"
                />
              </label>
              <label>
                API Key
                <input
                  v-model.trim="aiDraft.apiKey"
                  type="password"
                  maxlength="1024"
                  :placeholder="state.aiSettings.hasLocalKey ? '已加密保存，留空保留原 Key' : '输入 API Key'"
                  autocomplete="new-password"
                  spellcheck="false"
                  @keydown.enter.prevent="saveAiSettings"
                />
              </label>
              <div class="ai-settings-actions">
                <button class="button primary" type="button" :disabled="!!busy" @click="saveAiSettings">保存配置</button>
                <button v-if="state.aiConfigured" class="button outline" type="button" :disabled="!!busy || aiEdited" @click="testAiSettings">测试连接</button>
                <button
                  v-if="state.aiSettings.hasLocalKey || state.aiSettings.unreadable"
                  class="button outline"
                  type="button"
                  :disabled="!!busy"
                  @click="clearAiSettings"
                >
                  清除
                </button>
              </div>
            </template>
          </section>
        </form>
      </template>
    </SlideDrawer>

    <!-- ==================== 站内 Ctrl+K 快捷指令面板 ==================== -->
    <CommandPaletteModal
      :open="commandPaletteOpen"
      :problems="state.problems"
      :upsolving="upsolving"
      :plan-problem-ids="planProblemIds"
      :desktop-mode="desktopMode"
      :shortcut-label="spotlightShortcut"
      @close="commandPaletteOpen = false"
      @open-drawer="(k) => openDrawer(k)"
      @switch-view="(v) => switchView(v)"
      @toggle-pet="toggleDesktopPet"
      @add-to-plan="addLibraryProblem"
      @send-to-runner="openRunnerWithProblem"
    />

    <!-- ==================== 弹窗系统 ==================== -->
    <div v-if="modal" class="modal-backdrop" @click="closeModal">
      <section class="modal" role="dialog" aria-modal="true">
        <button class="modal-close icon-button" :disabled="!!busy" aria-label="关闭弹窗" @click="closeModal()">
          <X :size="16" />
        </button>

        <template v-if="modal === 'retest' && retest">
          <h2>确认换题复测</h2>
          <p class="modal-subtitle">{{ retest.slot.topic }} · {{ retest.slot.cause }}　选一道没做过的题验证。</p>
          <div class="retest-choice">
            <strong>{{ retest.slot.code }} · {{ retest.slot.title }}</strong>
            <span>{{ weekdays[retest.slot.day] }} {{ retest.slot.date }} · 预计 {{ retest.slot.minutes }} 分钟
              <template v-if="retest.slot.rating"> · CF {{ retest.slot.rating }}</template>
            </span>
            <p v-if="retest.slot.extraMinutes">
              当天还剩 {{ retest.slot.available }} 分钟。需要增加 {{ retest.slot.extraMinutes }} 分钟，仅调整本周这一天，保留其他任务。
            </p>
            <p v-else>当天还剩 {{ retest.slot.available }} 分钟，现有时间够用，其他任务保持原样。</p>
          </div>
          <p class="modal-subtitle">独立完成后，在复盘中确认已检查「{{ retest.slot.cause }}」，可获得一枚星果。</p>
          <p v-if="retest.draftId" class="draft-warning">加入复测将放弃尚未应用的计划草稿。</p>
          <div class="retest-buttons">
            <button class="button outline" :disabled="!!busy" @click="closeModal()">取消</button>
            <button class="button primary" :disabled="!!busy" @click="confirmRetest">
              {{ busy === 'retest' ? '正在安排…' : retest.slot.extraMinutes ? '确认加练 ' + retest.slot.extraMinutes + ' 分钟' : '加入本周计划' }}
            </button>
          </div>
        </template>

        <template v-if="modal === 'feedback' && activeTask">
          <h2>记录复盘</h2>
          <p class="modal-subtitle">
            <span class="mono">{{ problemMap[activeTask.problemId]?.code }}</span> ·
            {{ problemMap[activeTask.problemId]?.title }}
          </p>
          <form @submit.prevent="saveFeedback">
            <div class="field-label">完成状态</div>
            <div class="outcome-options">
              <label
                v-for="option in [
                  { id: 'independent', label: '独立 AC' },
                  { id: 'editorial', label: '参考题解' },
                  { id: 'assisted', label: '有帮助通过' },
                  { id: 'stuck', label: '仍在卡题' },
                ]"
                :key="option.id"
                :class="{ chosen: feedback.outcome === option.id }"
              >
                <input v-model="feedback.outcome" type="radio" :value="option.id" name="outcome" required />
                {{ option.label }}
              </label>
            </div>

            <label v-if="activeTask.reviewClaimId" class="confirm-retest">
              <input v-model="feedback.checkedTarget" type="checkbox" />
              已核对上次的易错点，本题没有再犯。到期后独立通过可获星果。
            </label>
            <label>
              实际用时（分钟）
              <input v-model.number="feedback.minutes" type="number" min="1" max="600" required />
            </label>

            <label>
              失误备注（选填）
              <input v-model="feedback.mistakeNote" maxlength="400" placeholder="哪组数据错了？你改了哪一行？" />
            </label>
            <details class="optional-causes">
              <summary>常用错因标签（可选）</summary>
              <div class="quick-mistake-chips">
                <button v-for="chip in quickMistakes" :key="chip" type="button" class="mistake-chip"
                  :class="{ selected: hasMistakeChip(chip) }" @click="toggleMistakeChip(chip)">
                  <Check v-if="hasMistakeChip(chip)" :size="12" />{{ chip }}
                </button>
              </div>
            </details>

            <button type="button" class="text-button" @click="showExtraReview = !showExtraReview">
              {{ showExtraReview ? '收起详细笔记' : '+ 补充思路与题解要点（选填）' }}
            </button>

            <template v-if="showExtraReview">
              <label>
                思路与下次注意点
                <textarea v-model="feedback.note" rows="3" maxlength="1500" />
              </label>
              <label>
                题解核心技巧
                <textarea v-model="feedback.editorialNotes" rows="2" maxlength="1200" />
              </label>
            </template>

            <button class="button primary full-width" :disabled="!!busy || !feedback.outcome" type="submit">
              {{ busy === 'feedback' ? '保存中' : '保存复盘' }}
            </button>
          </form>
        </template>

        <template v-if="modal === 'auth'">
          <h2>登录个人训练空间</h2>
          <p class="modal-subtitle">独立保存你的 CF 记录、周计划与复盘档案。</p>
          <div class="auth-tabs">
            <button :class="{ active: authMode === 'register' }" @click="authMode = 'register'">注册</button>
            <button :class="{ active: authMode === 'login' }" @click="authMode = 'login'">登录</button>
          </div>
          <form @submit.prevent="submitAuth">
            <label>
              用户名
              <input v-model.trim="credentials.username" required pattern="[A-Za-z0-9_]{3,24}" placeholder="3～24 位字母、数字或下划线" autocomplete="username" />
            </label>
            <label>
              密码
              <input v-model="credentials.password" required minlength="8" maxlength="72" type="password" placeholder="至少 8 位" :autocomplete="authMode === 'register' ? 'new-password' : 'current-password'" />
            </label>
            <label class="remember-device">
              <input v-model="credentials.remember" type="checkbox" />
              <span>在此设备保持登录 30 天<small>共用电脑请勿勾选，退出账号后立即失效。</small></span>
            </label>
            <button class="button primary full-width" :disabled="!!busy" type="submit">
              {{ authMode === 'register' ? '创建账号' : '登录' }}
            </button>
          </form>
          <button class="text-button demo-entry" :disabled="!!busy" @click="enterDemo">
            进入演示空间<ArrowUpRight :size="13" />
          </button>
        </template>

        <template v-if="modal === 'account'">
          <h2>账户</h2>
          <div class="account-info">
            <div class="account-avatar-large">{{ workspace!.profile.name.slice(0, 1) }}</div>
            <div>
              <strong>{{ workspace!.profile.name }}</strong>
              <span class="account-username mono">@{{ state.username }}</span>
            </div>
          </div>
          <div class="account-actions">
            <button class="button outline full-width" type="button" :disabled="!!busy" @click="modal = null; openDrawer('settings')">
              个人与模型设置
            </button>
            <button class="button outline full-width" type="button" :disabled="!!busy" @click="logout">
              退出登录
            </button>
          </div>
        </template>
      </section>
    </div>

    <div v-if="toast" class="toast" :class="{ 'toast-error': toast.error }" role="status">
      <span>{{ toast.text }}</span>
      <button aria-label="关闭提示" @click="toast = null"><X :size="14" /></button>
    </div>
  </div>
</template>

<style scoped>
.optional-causes summary { cursor: pointer; color: var(--ink-soft); font-size: 13px; }
.optional-causes[open] summary { margin-bottom: 8px; }
</style>

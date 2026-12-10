import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { api, ApiError } from '../api'
import type {
  AppState,
  MemoryEvent,
  Observation,
  Problem,
  Profile,
  ProfileModel,
  ReviewDue,
  SyncJob,
  Task,
} from '../types'

export const WEEKDAYS = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

export const useCoachStore = defineStore('coach', () => {
  const state = ref<AppState | null>(null)
  const fatal = ref('')
  const busy = ref('')
  const toast = ref<{ text: string; error: boolean } | null>(null)
  let toastTimer: ReturnType<typeof setTimeout> | undefined

  const modal = ref<'feedback' | 'adjust' | 'auth' | 'account' | null>(null)
  const activeTask = ref<Task | null>(null)
  const feedbackForm = ref({
    outcome: 'independent',
    minutes: 40,
    note: '',
    editorialNotes: '',
    mistakeNote: '',
  })
  const instruction = ref('针对最近参考题解才完成的题，再安排一次独立练习。')
  const authMode = ref<'login' | 'register'>('register')
  const credentials = ref({ username: '', password: '' })
  const draft = ref<Profile | null>(null)
  const aiDraft = ref({ baseUrl: '', model: '', apiKey: '' })

  const syncJob = ref<SyncJob>({
    status: 'idle',
    message: '尚未同步',
    handle: '',
    mode: 'full',
    pages: 0,
    readCount: 0,
  })
  let polling = false

  const profileModel = ref<ProfileModel | null>(null)
  const profileLoading = ref(false)
  const profileError = ref('')
  let profileRequest = 0

  const memoryData = ref<{ observations: Observation[]; events: MemoryEvent[] }>({
    observations: [],
    events: [],
  })
  const memoryBusy = ref('')
  const memoryLoaded = ref(false)

  const dueReviews = ref<ReviewDue | null>(null)
  const dueLoading = ref(false)

  const socraticTarget = ref<{ problemId: string; title: string; taskId?: string } | null>(null)
  const agentOpen = ref(false)
  const agentSeedPrompt = ref('')

  const workspace = computed(() => state.value?.workspace ?? null)
  const topics = computed(() => state.value?.topics || [])
  const plan = computed(() => workspace.value?.plan ?? null)
  const tasks = computed(() => plan.value?.tasks || [])
  const pendingTasks = computed(() => tasks.value.filter((task) => task.status === 'todo').length)
  const completed = computed(() =>
    tasks.value.filter((task) => ['independent', 'editorial', 'synced'].includes(task.status)),
  )
  const progress = computed(() =>
    tasks.value.length ? Math.round((completed.value.length / tasks.value.length) * 100) : 0,
  )
  const problemMap = computed(
    () =>
      Object.fromEntries(
        (state.value?.problems || []).map((problem) => [problem.id, problem]),
      ) as Record<string, Problem>,
  )
  const trainingLevel = computed(() => {
    const current = workspace.value
    if (!current) return null
    return !current.profile.manualLevel &&
      current.profile.handle &&
      current.profile.handle.toLowerCase() === current.sync.handle?.toLowerCase()
      ? (current.sync.rating ?? current.profile.level)
      : current.profile.level
  })
  const canAssess = computed(() => {
    const current = workspace.value
    if (!current) return false
    return (
      !!current.profile.handle &&
      !!current.sync.syncedAt &&
      current.sync.handle.toLowerCase() === current.profile.handle.toLowerCase()
    )
  })
  const todayIndex = (new Date().getDay() + 6) % 7
  const currentPlanWeek = computed(() => {
    if (!plan.value) return true
    const monday = new Date()
    monday.setDate(monday.getDate() - todayIndex)
    return (
      plan.value.weekStart ===
      [
        monday.getFullYear(),
        String(monday.getMonth() + 1).padStart(2, '0'),
        String(monday.getDate()).padStart(2, '0'),
      ].join('-')
    )
  })
  const nextTask = computed(
    () =>
      tasks.value.find((task) => task.status === 'todo' && task.day >= todayIndex) ||
      tasks.value.find((task) => task.status === 'todo'),
  )
  const nextProblem = computed(() =>
    nextTask.value ? (problemMap.value[nextTask.value.problemId] ?? null) : null,
  )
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
  const recentFeedback = computed(() => [...(workspace.value?.feedback || [])].reverse())
  const topicStats = computed(() =>
    (workspace.value?.profile.topics || []).map((name) => {
      const records = (workspace.value?.feedback || []).filter((item) =>
        problemMap.value[item.problemId]?.tags.includes(name),
      )
      return {
        name,
        attempted: records.length,
        independent: records.filter((item) => item.outcome === 'independent').length,
      }
    }),
  )

  function dayDate(day: number) {
    const date = plan.value?.weekStart ? new Date(`${plan.value.weekStart}T12:00:00`) : new Date()
    if (!plan.value) date.setDate(date.getDate() - todayIndex)
    date.setDate(date.getDate() + day)
    return date
  }

  const weekLabel = computed(
    () =>
      `${dayDate(0).getMonth() + 1} 月 ${dayDate(0).getDate()} 日 — ${dayDate(6).getMonth() + 1} 月 ${dayDate(6).getDate()} 日`,
  )

  function formatDate(value: string) {
    return new Intl.DateTimeFormat('zh-CN', {
      month: 'short',
      day: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    }).format(new Date(value))
  }

  function notify(text: string, error = false) {
    toast.value = { text, error }
    if (toastTimer) clearTimeout(toastTimer)
    toastTimer = setTimeout(
      () => {
        toast.value = null
      },
      error ? 6500 : 3800,
    )
  }

  function resetAiDraft() {
    const saved = state.value?.aiSettings
    aiDraft.value = { baseUrl: saved?.baseUrl ?? '', model: saved?.model ?? '', apiKey: '' }
  }

  function adopt(value: AppState, updateDraft = true) {
    const prevUser = state.value?.username
    state.value = value
    if (updateDraft) draft.value = structuredClone(value.workspace.profile)
    syncJob.value = value.syncJob
    if (prevUser !== value.username) {
      resetAiDraft()
      profileRequest++
      profileModel.value = null
      profileError.value = ''
      memoryLoaded.value = false
      dueReviews.value = null
    }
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

  async function refreshState(updateDraft = true) {
    const value = await api<AppState>('/state')
    adopt(value, updateDraft)
    return value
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
      if (request === profileRequest) profileError.value = '能力评估加载失败，请重试'
    } finally {
      if (request === profileRequest) profileLoading.value = false
    }
  }

  async function loadMemory() {
    if (memoryBusy.value === 'memory') return
    memoryBusy.value = 'memory'
    try {
      memoryData.value = await api<{ observations: Observation[]; events: MemoryEvent[] }>('/memory')
      memoryLoaded.value = true
    } catch (error) {
      notify(error instanceof Error ? error.message : '记忆读取失败', true)
    } finally {
      memoryBusy.value = ''
    }
  }

  async function loadDueReviews() {
    if (!state.value) return
    dueLoading.value = true
    try {
      dueReviews.value = await api<ReviewDue>('/reviews/due')
    } catch {
      // non-fatal background load
    } finally {
      dueLoading.value = false
    }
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
    if (!state.value) return
    if (
      tasks.value.some((task) => task.status === 'todo') &&
      !window.confirm('根据当前设置重新安排待做任务？已有训练反馈会保留，也可以撤销这次修改。')
    )
      return
    return act('generate', async () => {
      adopt(await api<AppState>('/plan/generate', 'POST', { revision: state.value!.revision }))
      const count = tasks.value.length
      notify(
        plan.value?.engine === 'model'
          ? `AI 已生成本周计划，共 ${count} 个任务`
          : `本周计划已生成，共 ${count} 个任务`,
      )
    })
  }

  function openFeedback(task: Task) {
    activeTask.value = task
    const previous = workspace.value?.feedback.find(
      (item) => item.taskId === task.id && item.problemId === task.problemId,
    )
    feedbackForm.value = previous
      ? {
          outcome: previous.outcome,
          minutes: previous.minutes,
          note: previous.note,
          editorialNotes: previous.editorialNotes ?? '',
          mistakeNote: previous.mistakeNote ?? '',
        }
      : { outcome: 'independent', minutes: task.minutes, note: '', editorialNotes: '', mistakeNote: '' }
    modal.value = 'feedback'
  }

  function saveFeedback() {
    if (!activeTask.value || !state.value) return
    return act('feedback', async () => {
      const result = await api<AppState & { utilityReceipt?: string }>('/feedback', 'POST', {
        revision: state.value!.revision,
        taskId: activeTask.value!.id,
        ...feedbackForm.value,
      })
      adopt(result)
      modal.value = null
      void loadDueReviews()
      void loadProfileModel()
      notify(result.utilityReceipt || '复盘已保存，下次调整会参考这次反馈')
    })
  }

  function propose() {
    if (!state.value) return
    return act('adjust', async () => {
      adopt(
        await api<AppState>('/plan/proposal', 'POST', {
          revision: state.value!.revision,
          instruction: instruction.value,
        }),
      )
      notify('调整方案已生成，确认后会应用到周计划')
    })
  }

  function acceptProposal() {
    if (!state.value || !workspace.value?.proposal) return
    return act('accept', async () => {
      adopt(
        await api<AppState>('/plan/accept', 'POST', {
          revision: state.value!.revision,
          proposalId: workspace.value!.proposal!.id,
        }),
      )
      modal.value = null
      notify('已应用调整，可以撤销这次修改')
    })
  }

  function undo() {
    if (!state.value) return
    return act('undo', async () => {
      adopt(await api<AppState>('/plan/undo', 'POST', { revision: state.value!.revision }))
      notify('已撤销上次修改，训练反馈已保留')
    })
  }

  function saveProfile() {
    if (!draft.value || !state.value) return
    const profile: Profile = {
      ...draft.value,
      topics: [...draft.value.topics],
      dailyMinutes: [...draft.value.dailyMinutes],
    }
    if (!profile.manualLevel && trainingLevel.value) profile.level = trainingLevel.value
    return act('profile', async () => {
      adopt(await api<AppState>('/profile', 'PUT', { revision: state.value!.revision, profile }))
      notify('个人设置已保存，可重新生成计划')
    })
  }

  function saveAiSettings() {
    return act('ai-save', async () => {
      const payload = { ...aiDraft.value }
      aiDraft.value.apiKey = ''
      adopt(await api<AppState>('/settings/ai', 'PUT', payload), false)
      resetAiDraft()
      notify('模型配置已保存在本机')
    })
  }

  function testAiSettings() {
    return act('ai-test', async () => {
      const result = await api<{ ok: boolean; message: string }>('/settings/ai/test', 'POST')
      notify(result.message, !result.ok)
    })
  }

  function clearAiSettings() {
    return act('ai-clear', async () => {
      adopt(await api<AppState>('/settings/ai', 'DELETE'), false)
      resetAiDraft()
      notify('已清除本机保存的模型配置')
    })
  }

  function syncCf(mode: string, onMissingHandle?: () => void) {
    if (state.value?.demo) {
      modal.value = 'auth'
      notify('请先登录训练平台账号，再关联并同步 Codeforces 账号')
      return
    }
    if (!workspace.value?.profile.handle) {
      onMissingHandle?.()
      notify('填写 CF handle 后即可同步已通过题目')
      return
    }
    return act('sync', async () => {
      syncJob.value = await api<SyncJob>('/sync', 'POST', { mode })
    })
  }

  function connectCf(handle: string) {
    if (state.value?.demo) {
      modal.value = 'auth'
      notify('请先登录训练平台账号，再关联 Codeforces 账号')
      return
    }
    return act('sync', async () => {
      const profile = { ...workspace.value!.profile, handle }
      adopt(await api<AppState>('/profile', 'PUT', { revision: state.value!.revision, profile }))
      syncJob.value = await api<SyncJob>('/sync', 'POST', { mode: 'incremental' })
    })
  }

  function cancelCf() {
    return act('cancel', async () => {
      syncJob.value = await api<SyncJob>('/sync/cancel', 'POST')
      if (syncJob.value.status === 'success') adopt(await api<AppState>('/state'))
    })
  }

  async function pollSync(skipDraftOverwrite = false) {
    const username = state.value?.username
    const handle = workspace.value?.profile.handle
    if (syncJob.value.status !== 'running' || polling) return
    polling = true
    try {
      const job = await api<SyncJob>('/sync')
      if (state.value?.username !== username || workspace.value?.profile.handle !== handle) return
      syncJob.value = job
      if (job.status !== 'running') {
        const value = await api<AppState>('/state')
        if (value.username === state.value?.username) adopt(value, !skipDraftOverwrite)
        notify(job.message, job.status === 'error')
      }
    } catch {
      syncJob.value = { ...syncJob.value, status: 'error', message: '同步状态获取失败，请刷新后重试' }
      notify(syncJob.value.message, true)
    } finally {
      polling = false
    }
  }

  function setTopics(names: string[]) {
    if (!state.value || !workspace.value) return
    const unique = [...new Set(names)]
    const current = workspace.value.profile.topics || []
    const removed = current.filter((name) => !unique.includes(name))
    if (
      removed.length &&
      !window.confirm(
        `将训练方向改为 ${unique.length} 个专题，移除 ${removed.length} 个当前专题（${removed.slice(0, 3).join('、')}${removed.length > 3 ? ' 等' : ''}）？已有训练记录不会删除。`,
      )
    )
      return
    return act('topics', async () => {
      const profile = { ...workspace.value!.profile, topics: unique }
      adopt(await api<AppState>('/profile', 'PUT', { revision: state.value!.revision, profile }))
      notify('训练方向已保存，可在周计划中生成新的安排')
    })
  }

  function addTopic(name: string) {
    if (!workspace.value) return
    return setTopics([...workspace.value.profile.topics, name])
  }

  function correctMemory(id: string, statement: string, active: boolean) {
    return act('memory', async () => {
      memoryData.value = await api<{ observations: Observation[]; events: MemoryEvent[] }>(
        `/memory/${id}`,
        'PATCH',
        { statement, active },
      )
      await loadProfileModel()
      notify(active ? '这条观察已更新' : '已停用这条观察，不再作为依据')
    })
  }

  function removeMemory(id: string) {
    if (!window.confirm('删除这条教练记忆？删除后不会再作为排计划的依据，且无法恢复。')) return
    return act('memory', async () => {
      await api(`/memory/${id}`, 'DELETE')
      await loadMemory()
      await loadProfileModel()
      notify('已删除这条观察')
    })
  }

  function addMemory(kind: string, statement: string) {
    return act('memory', async () => {
      memoryData.value = await api<{ observations: Observation[]; events: MemoryEvent[] }>(
        '/memory',
        'POST',
        { kind, statement },
      )
      await loadProfileModel()
      notify('观察已记录，下次生成计划会引用')
    })
  }

  async function submitAuth(onDone?: (mode: 'login' | 'register') => void) {
    const mode = authMode.value
    await act('auth', async () => {
      adopt(await api<AppState>(`/auth/${mode}`, 'POST', credentials.value))
      credentials.value.password = ''
      modal.value = null
      onDone?.(mode)
      void loadProfileModel()
      void loadDueReviews()
      notify(mode === 'register' ? '账号已创建，先设置你的训练目标吧' : '已进入你的训练空间')
    })
  }

  async function enterDemo(onDone?: () => void) {
    await act('auth', async () => {
      adopt(await api<AppState>('/auth/demo', 'POST'))
      modal.value = null
      onDone?.()
      void loadProfileModel()
      void loadDueReviews()
      notify('已开启独立演示沙箱，操作不会影响他人')
    })
  }

  async function logout(onDone?: () => void) {
    await act('auth', async () => {
      adopt(await api<AppState>('/auth/logout', 'POST'))
      modal.value = null
      onDone?.()
      void loadProfileModel()
      void loadDueReviews()
      notify('已退出登录，回到独立演示空间')
    })
  }

  function openHints(problemId: string, title?: string, taskId?: string) {
    const p = problemMap.value[problemId]
    socraticTarget.value = {
      problemId,
      title: title || p?.title || problemId,
      taskId,
    }
  }

  function openAgent(prompt = '') {
    agentSeedPrompt.value = prompt
    agentOpen.value = true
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

  return {
    state,
    fatal,
    busy,
    toast,
    modal,
    activeTask,
    feedbackForm,
    instruction,
    authMode,
    credentials,
    draft,
    aiDraft,
    syncJob,
    profileModel,
    profileLoading,
    profileError,
    memoryData,
    memoryBusy,
    memoryLoaded,
    dueReviews,
    dueLoading,
    socraticTarget,
    agentOpen,
    agentSeedPrompt,
    workspace,
    topics,
    plan,
    tasks,
    pendingTasks,
    completed,
    progress,
    problemMap,
    trainingLevel,
    canAssess,
    todayIndex,
    currentPlanWeek,
    nextTask,
    nextProblem,
    trainedMinutes,
    scheduledMinutes,
    budget,
    recentFeedback,
    topicStats,
    weekLabel,
    dayDate,
    formatDate,
    notify,
    adopt,
    load,
    refreshState,
    loadProfileModel,
    loadMemory,
    loadDueReviews,
    act,
    generate,
    openFeedback,
    saveFeedback,
    propose,
    acceptProposal,
    undo,
    saveProfile,
    saveAiSettings,
    testAiSettings,
    clearAiSettings,
    syncCf,
    connectCf,
    cancelCf,
    pollSync,
    setTopics,
    addTopic,
    correctMemory,
    removeMemory,
    addMemory,
    submitAuth,
    enterDemo,
    logout,
    openHints,
    openAgent,
    exportPlan,
  }
})

import { describe, it, expect, beforeEach } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { mount } from '@vue/test-utils'
import { createAppRouter, routes } from '../router'
import { useCoachStore } from '../stores/coach'
import TaskList from '../components/TaskList.vue'
import KnowledgeGraph from '../components/KnowledgeGraph.vue'
import type { AppState, Problem, Task, Topic } from '../types'

function mockState(username = 'demo', demo = true): AppState {
  return {
    revision: 3,
    username,
    demo,
    demoIsolated: true,
    handleVerified: false,
    aiConfigured: false,
    aiSettings: { baseUrl: '', model: '', hasLocalKey: false, unreadable: false },
    syncJob: { status: 'idle', message: '', handle: '', mode: 'full', pages: 0, readCount: 0 },
    catalogTotal: 11582,
    cfSolvedIds: [],
    solvedIds: [],
    topics: [],
    problems: [
      {
        id: 'CF-706-B',
        platform: 'CF',
        code: '706B',
        title: 'Interesting drink',
        url: 'https://codeforces.com/problemset/problem/706/B',
        tags: ['二分'],
        rating: 1100,
        difficulty: 'CF 1100',
        minutes: 30,
        provenance: 'CF',
        sourceTags: ['binary search'],
        minLevel: 900,
        maxLevel: 1300,
      },
    ],
    workspace: {
      profile: {
        name: '演示学员',
        handle: 'demo_cf',
        competitionDate: '',
        achievements: '',
        goal: '巩固二分',
        topics: ['二分'],
        level: 1200,
        manualLevel: false,
        dailyMinutes: [60, 60, 60, 60, 60, 90, 0],
      },
      plan: {
        weekStart: '2026-12-07',
        dailyMinutes: [60, 60, 60, 60, 60, 90, 0],
        version: 1,
        engine: 'rules',
        explanation: '测试计划',
        tasks: [
          { id: 't1', problemId: 'CF-706-B', day: 0, minutes: 30, status: 'independent', reason: 'r1' },
          { id: 't2', problemId: 'CF-706-B', day: 1, minutes: 30, status: 'todo', reason: 'r2' },
        ],
      },
      feedback: [],
      history: [],
      proposal: null,
      sync: {
        handle: 'demo_cf',
        syncedAt: '2026-12-10T00:00:00Z',
        submissionCount: 10,
        solvedCount: 5,
        truncated: false,
        rating: 1450,
        fullHistory: true,
        lastFullSyncAt: '2026-12-10T00:00:00Z',
        lastSubmissionId: 100,
      },
      learningHints: {},
      assessments: [],
      challenges: [],
    },
  }
}

describe('Router configuration', () => {
  it('registers all core and new feature routes', () => {
    const names = routes.map((r) => r.name).filter(Boolean)
    expect(names).toEqual(
      expect.arrayContaining([
        'dashboard',
        'plan',
        'judge',
        'contests',
        'review',
        'topics',
        'library',
        'cf',
        'ability',
        'reports',
        'teams',
        'code',
        'settings',
      ]),
    )
  })

  it('redirects unknown paths to /dashboard', async () => {
    const router = createAppRouter()
    await router.push('/nonexistent-page')
    await router.isReady()
    expect(router.currentRoute.value.path).toBe('/dashboard')
  })
})

describe('Coach Pinia store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
  })

  it('computes progress, pending tasks, and CF-synced training level', () => {
    const store = useCoachStore()
    store.adopt(mockState())
    expect(store.pendingTasks).toBe(1)
    expect(store.completed.length).toBe(1)
    expect(store.progress).toBe(50)
    expect(store.trainingLevel).toBe(1450)

    store.openHints('CF-706-B')
    expect(store.socraticTarget).toEqual({
      problemId: 'CF-706-B',
      title: 'Interesting drink',
      taskId: undefined,
    })

    store.openAgent('帮我分析错题')
    expect(store.agentOpen).toBe(true)
    expect(store.agentSeedPrompt).toBe('帮我分析错题')
  })
})

describe('TaskList component', () => {
  it('emits hint, judge, and feedback actions for a task', async () => {
    const problem: Problem = mockState().problems[0]
    const task: Task = { id: 't1', problemId: problem.id, day: 2, minutes: 30, status: 'todo', reason: '练习二分' }
    const wrapper = mount(TaskList, {
      props: { tasks: [task], problems: { [problem.id]: problem }, showDay: true },
    })

    const buttons = wrapper.findAll('button')
    expect(buttons.length).toBe(3)
    await buttons[0].trigger('click')
    await buttons[1].trigger('click')
    await buttons[2].trigger('click')

    expect(wrapper.emitted('hint')?.[0]).toEqual([task])
    expect(wrapper.emitted('judge')?.[0]).toEqual([task])
    expect(wrapper.emitted('feedback')?.[0]).toEqual([task])
  })
})

describe('KnowledgeGraph component', () => {
  it('renders prerequisite nodes and edges and filters by category', async () => {
    const topics: Topic[] = [
      { name: '排序', category: '基础', summary: '排序算法', prerequisites: [], steps: ['写清比较器'], examples: [] },
      { name: '二分', category: '基础', summary: '单调性查找', prerequisites: ['排序'], steps: ['检查区间闭开'], examples: [] },
      { name: 'Dijkstra', category: '图论', summary: '非负权最短路', prerequisites: [], steps: ['堆优化'], examples: [] },
    ]
    const wrapper = mount(KnowledgeGraph, {
      props: { topics, selectedTopics: ['二分'], profileModel: null, busy: '' },
    })
    expect(wrapper.findAll('g.graph-node').length).toBe(3)
    expect(wrapper.findAll('svg[role="img"] > path').length).toBe(1)

    const graphBtn = wrapper.findAll('.cat-pills button').find((b) => b.text() === '图论')
    expect(graphBtn).toBeDefined()
    await graphBtn!.trigger('click')
    expect(wrapper.findAll('g.graph-node').length).toBe(1)
  })
})

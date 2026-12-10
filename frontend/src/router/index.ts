import { createRouter, createWebHashHistory, type RouteRecordRaw } from 'vue-router'

export const routes: RouteRecordRaw[] = [
  { path: '/', redirect: '/dashboard' },
  {
    path: '/dashboard',
    name: 'dashboard',
    component: () => import('../views/DashboardView.vue'),
    meta: { title: '训练概览' },
  },
  {
    path: '/plan',
    name: 'plan',
    component: () => import('../views/PlanView.vue'),
    meta: { title: '周训练计划' },
  },
  {
    path: '/judge',
    name: 'judge',
    component: () => import('../views/JudgeView.vue'),
    meta: { title: '本地判题与对拍' },
  },
  {
    path: '/contests',
    name: 'contests',
    component: () => import('../views/ContestView.vue'),
    meta: { title: '虚拟赛场' },
  },
  {
    path: '/review',
    name: 'review',
    component: () => import('../views/ReviewView.vue'),
    meta: { title: '错题本与复盘' },
  },
  {
    path: '/learn',
    name: 'learn',
    component: () => import('../views/LearnView.vue'),
    meta: { title: '诊断与验证' },
  },
  {
    path: '/topics',
    name: 'topics',
    component: () => import('../views/TopicsView.vue'),
    meta: { title: '知识图谱与路线' },
  },
  {
    path: '/library',
    name: 'library',
    component: () => import('../views/LibraryView.vue'),
    meta: { title: '训练题库' },
  },
  {
    path: '/cf',
    name: 'cf',
    component: () => import('../views/SyncView.vue'),
    meta: { title: '多平台同步' },
  },
  {
    path: '/ability',
    name: 'ability',
    component: () => import('../views/AbilityView.vue'),
    meta: { title: '能力评估' },
  },
  {
    path: '/reports',
    name: 'reports',
    component: () => import('../views/ReportView.vue'),
    meta: { title: '成长报告' },
  },
  {
    path: '/teams',
    name: 'teams',
    component: () => import('../views/TeamView.vue'),
    meta: { title: '集训队空间' },
  },
  {
    path: '/code',
    name: 'code',
    component: () => import('../views/CodeView.vue'),
    meta: { title: '代码工作区' },
  },
  {
    path: '/settings',
    name: 'settings',
    component: () => import('../views/SettingsView.vue'),
    meta: { title: '个人设置' },
  },
  { path: '/:pathMatch(.*)*', redirect: '/dashboard' },
]

export function createAppRouter() {
  const router = createRouter({
    history: createWebHashHistory(),
    routes,
    scrollBehavior() {
      return { top: 0 }
    },
  })
  return router
}

export const router = createAppRouter()

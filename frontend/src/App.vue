<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ArrowUpRight,
  BookOpen,
  Bot,
  CalendarDays,
  ChartNoAxesColumnIncreasing,
  CheckCircle2,
  ChevronRight,
  ChevronsLeftRight,
  CircleHelp,
  Code2,
  FileBarChart2,
  LayoutDashboard,
  Library,
  Link2,
  Menu,
  NotebookPen,
  RotateCcw,
  Settings2,
  ShieldCheck,
  Sparkles,
  Target,
  Terminal,
  Trophy,
  Users,
  X,
} from 'lucide-vue-next'
import AppModals from './components/AppModals.vue'
import SocraticHintDrawer from './components/SocraticHintDrawer.vue'
import CoachAgentDrawer from './components/CoachAgentDrawer.vue'
import { useCoachStore } from './stores/coach'

const store = useCoachStore()
const route = useRoute()
const router = useRouter()
const sidebarOpen = ref(false)
let pollTimer: ReturnType<typeof setInterval> | undefined

const navGroups = [
  {
    title: '日常训练',
    items: [
      { to: '/dashboard', name: 'dashboard', label: '训练概览', icon: LayoutDashboard },
      { to: '/plan', name: 'plan', label: '周训练计划', icon: CalendarDays },
      { to: '/review', name: 'review', label: '错题与复盘', icon: NotebookPen },
    ],
  },
  {
    title: '实战与评测',
    items: [
      { to: '/judge', name: 'judge', label: '本地判题对拍', icon: Terminal },
      { to: '/contests', name: 'contests', label: '虚拟赛场', icon: Trophy },
      { to: '/learn', name: 'learn', label: '诊断与验证', icon: Target },
    ],
  },
  {
    title: '题库与图谱',
    items: [
      { to: '/topics', name: 'topics', label: '知识图谱路线', icon: BookOpen },
      { to: '/library', name: 'library', label: '训练题库', icon: Library },
      { to: '/cf', name: 'cf', label: '多平台同步', icon: Link2 },
    ],
  },
  {
    title: '成长与团队',
    items: [
      { to: '/ability', name: 'ability', label: '能力评估', icon: ChartNoAxesColumnIncreasing },
      { to: '/reports', name: 'reports', label: '成长报告', icon: FileBarChart2 },
      { to: '/teams', name: 'teams', label: '集训队空间', icon: Users },
      { to: '/code', name: 'code', label: '代码工作区', icon: Code2 },
    ],
  },
]

const activePageTitle = computed(() => String(route.meta.title || '训练概览'))

watch(
  () => route.path,
  (path) => {
    sidebarOpen.value = false
    if (path === '/ability') void store.loadProfileModel()
    if ((path === '/review' || path === '/code') && !store.memoryLoaded) void store.loadMemory()
    if (path === '/dashboard' || path === '/review') void store.loadDueReviews()
  },
)

function escapeKey(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    if (store.modal && !store.busy) store.modal = null
    else if (store.socraticTarget) store.socraticTarget = null
    else if (store.agentOpen) store.agentOpen = false
  }
}

onMounted(() => {
  void store.load().then(() => {
    void store.loadProfileModel()
    void store.loadDueReviews()
    if (route.path === '/review' || route.path === '/code') void store.loadMemory()
  })
  pollTimer = setInterval(() => {
    void store.pollSync(route.path === '/settings')
  }, 1500)
  window.addEventListener('keydown', escapeKey)
})

onUnmounted(() => {
  if (pollTimer) clearInterval(pollTimer)
  window.removeEventListener('keydown', escapeKey)
})
</script>

<template>
  <div v-if="!store.state || !store.workspace" class="boot-screen">
    <div class="brand-mark"><ChevronsLeftRight :size="25" /></div>
    <h1>循练</h1>
    <p v-if="!store.fatal">正在打开训练工作台…</p>
    <p v-else role="alert">{{ store.fatal }}</p>
    <button v-if="store.fatal" class="button primary" @click="store.load()">重新连接</button>
  </div>

  <div v-else class="app-shell">
    <div v-if="sidebarOpen" class="sidebar-scrim" @click="sidebarOpen = false" />
    <aside class="sidebar" :class="{ open: sidebarOpen }">
      <RouterLink to="/dashboard" class="brand">
        <span class="brand-mark"><ChevronsLeftRight :size="25" /></span>
        <span class="brand-name">循练<span>ACM 智能训练平台</span></span>
      </RouterLink>

      <div class="space-label">
        <span class="space-dot" />
        <span>{{ store.state.demo ? '独立演示沙箱' : '我的训练空间' }}</span>
        <button
          v-if="store.state.demo"
          class="demo-reset-btn"
          title="重置当前会话的演示数据"
          :disabled="!!store.busy"
          @click="store.enterDemo()"
        >
          <RotateCcw :size="12" />重置
        </button>
      </div>

      <nav class="nav-scroll" aria-label="主导航">
        <div v-for="group in navGroups" :key="group.title" class="nav-group">
          <div class="nav-section-title">{{ group.title }}</div>
          <RouterLink
            v-for="item in group.items"
            :key="item.to"
            :to="item.to"
            class="nav-link"
            :class="{ active: route.name === item.name }"
          >
            <component :is="item.icon" :size="18" />
            <span>{{ item.label }}</span>
            <span v-if="item.name === 'plan' && store.pendingTasks" class="nav-count">
              {{ store.pendingTasks }}
            </span>
            <span
              v-else-if="item.name === 'review' && (store.dueReviews?.dueCount ?? 0) > 0"
              class="nav-badge-alert"
            >
              {{ store.dueReviews?.dueCount }}
            </span>
          </RouterLink>
        </div>
      </nav>

      <div class="sidebar-bottom">
        <div class="coach-mini">
          <div class="coach-mini-title">
            <Sparkles :size="16" />AI 训练教练<span class="live-dot" />
          </div>
          <p>
            {{
              store.state.aiConfigured
                ? '模型服务已连接，支持工具调用与流式提示。'
                : '规则代理已就绪，随时查画像、排题与答疑。'
            }}
          </p>
          <button @click="store.openAgent()">
            打开教练对话<ArrowUpRight :size="14" />
          </button>
        </div>
        <RouterLink
          to="/settings"
          class="sidebar-setting"
          :class="{ active: route.name === 'settings' }"
        >
          <Settings2 :size="18" />个人设置
        </RouterLink>
        <button class="account" @click="store.modal = store.state.demo ? 'auth' : 'account'">
          <span class="avatar">{{ store.workspace.profile.name.slice(0, 1) }}</span>
          <span>
            <strong>{{ store.workspace.profile.name }}</strong>
            <small>{{ store.state.demo ? '会话隔离 · 登录个人号' : `@${store.state.username}` }}</small>
          </span>
          <ChevronRight :size="16" />
        </button>
      </div>
    </aside>

    <div class="main-shell">
      <header class="topbar">
        <div class="breadcrumb">
          <button class="icon-button mobile-menu" aria-label="展开导航" @click="sidebarOpen = true">
            <Menu :size="21" />
          </button>
          <span>循练工作台</span>
          <ChevronRight :size="14" />
          <strong>{{ activePageTitle }}</strong>
        </div>
        <div class="topbar-actions">
          <button class="agent-trigger-pill" @click="store.openAgent()">
            <Bot :size="15" /><span>问 AI 教练</span>
          </button>
          <RouterLink to="/cf" class="connection-pill">
            <ShieldCheck v-if="store.state.handleVerified" :size="14" class="verified-icon" />
            <span v-else class="live-dot" />
            {{
              store.state.handleVerified
                ? 'CF 已验证'
                : store.workspace.sync.syncedAt &&
                    store.workspace.sync.handle.toLowerCase() ===
                      store.workspace.profile.handle.toLowerCase()
                  ? 'CF 已同步'
                  : '多平台同步'
            }}
          </RouterLink>
          <button
            class="avatar small"
            :aria-label="store.state.demo ? '登录训练平台' : '账户管理'"
            @click="store.modal = store.state.demo ? 'auth' : 'account'"
          >
            {{ store.workspace.profile.name.slice(0, 1) }}
          </button>
        </div>
      </header>

      <main>
        <RouterView />
        <footer class="page-footer">
          <span>循练 · 证据驱动的 ACM 算法成长工作台</span>
          <span>
            v0.4 <span v-if="store.state.demo"> / 独立演示沙箱</span>
          </span>
        </footer>
      </main>
    </div>

    <AppModals />
    <SocraticHintDrawer />
    <CoachAgentDrawer />

    <div v-if="store.toast" class="toast" :class="{ 'toast-error': store.toast.error }" role="status">
      <CircleHelp v-if="store.toast.error" :size="19" />
      <CheckCircle2 v-else :size="19" />
      <span>{{ store.toast.text }}</span>
      <button aria-label="关闭提示" @click="store.toast = null"><X :size="16" /></button>
    </div>
  </div>
</template>

<style scoped>
.nav-scroll {
  flex: 1;
  overflow-y: auto;
  padding-bottom: 12px;
}
.nav-group {
  margin-bottom: 4px;
}
.nav-link {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 9px 12px;
  border-radius: 9px;
  color: #546179;
  font-size: 13.5px;
  font-weight: 500;
  transition: background 0.14s, color 0.14s;
}
.nav-link:hover {
  background: #f3f6fb;
  color: #162033;
}
.nav-link.active {
  background: #ebf0ff;
  color: #2350d2;
  font-weight: 600;
}
.demo-reset-btn {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 2px 7px;
  border-radius: 6px;
  border: 1px solid #dce4f0;
  font-size: 11px;
  color: #5c6b82;
}
.demo-reset-btn:hover {
  border-color: #2350d2;
  color: #2350d2;
}
.agent-trigger-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 13px;
  border-radius: 999px;
  background: #ebf0ff;
  color: #2350d2;
  font-size: 13px;
  font-weight: 600;
}
.agent-trigger-pill:hover {
  background: #dde6ff;
}
.verified-icon {
  color: #0d8a52;
}
</style>

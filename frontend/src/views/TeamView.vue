<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import {
  ClipboardList,
  Copy,
  Flame,
  Plus,
  ShieldCheck,
  Trophy,
  UserPlus,
  Users,
} from 'lucide-vue-next'
import { api } from '../api'
import { useCoachStore } from '../stores/coach'
import type { TeamDetail, TeamSummary } from '../types'

const store = useCoachStore()
const teams = ref<TeamSummary[]>([])
const activeDetail = ref<TeamDetail | null>(null)
const loading = ref(false)
const busy = ref('')

const createForm = ref({ name: '', description: '' })
const joinCode = ref('')
const showCreate = ref(false)
const showAssign = ref(false)
const assignForm = ref({
  title: '',
  description: '',
  problemIdsText: 'CF-706-B, CF-474-B, LG-P2249',
  dueDate: '',
})

async function loadTeams() {
  loading.value = true
  try {
    const res = await api<{ teams: TeamSummary[] }>('/teams')
    teams.value = res.teams
    if (res.teams.length) {
      const targetId =
        activeDetail.value && res.teams.some((t) => t.id === activeDetail.value!.id)
          ? activeDetail.value.id
          : res.teams[0].id
      activeDetail.value = await api<TeamDetail>(`/teams/${targetId}`)
    } else {
      activeDetail.value = null
    }
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '集训队加载失败', true)
  } finally {
    loading.value = false
  }
}

async function selectTeam(id: string) {
  busy.value = 'select'
  try {
    activeDetail.value = await api<TeamDetail>(`/teams/${id}`)
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '切换团队失败', true)
  } finally {
    busy.value = ''
  }
}

async function createTeam() {
  if (!createForm.value.name.trim() || busy.value) return
  busy.value = 'create'
  try {
    activeDetail.value = await api<TeamDetail>('/teams', 'POST', createForm.value)
    createForm.value = { name: '', description: '' }
    showCreate.value = false
    await loadTeams()
    store.notify('集训队创建成功，可将邀请码发给队员加入')
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '创建团队失败', true)
  } finally {
    busy.value = ''
  }
}

async function joinTeam() {
  if (!joinCode.value.trim() || busy.value) return
  busy.value = 'join'
  try {
    activeDetail.value = await api<TeamDetail>('/teams/join', 'POST', {
      inviteCode: joinCode.value.trim().toUpperCase(),
    })
    joinCode.value = ''
    await loadTeams()
    store.notify('已加入集训队！')
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '加入失败，请核对邀请码', true)
  } finally {
    busy.value = ''
  }
}

async function createAssignment() {
  if (!activeDetail.value || busy.value) return
  const problemIds = assignForm.value.problemIdsText
    .split(/[\s,，]+/)
    .map((s) => s.trim())
    .filter(Boolean)
  busy.value = 'assign'
  try {
    activeDetail.value = await api<TeamDetail>(`/teams/${activeDetail.value.id}/assignments`, 'POST', {
      title: assignForm.value.title,
      description: assignForm.value.description,
      problemIds,
      dueDate: assignForm.value.dueDate || null,
    })
    showAssign.value = false
    assignForm.value = { title: '', description: '', problemIdsText: 'CF-706-B, CF-474-B', dueDate: '' }
    store.notify('训练题单已布置给全队')
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '布置题单失败', true)
  } finally {
    busy.value = ''
  }
}

function copyInvite(code: string) {
  void navigator.clipboard?.writeText(code)
  store.notify(`已复制邀请码：${code}`)
}

function heatClass(level: number | null | undefined) {
  if (!level) return 'lv-0'
  return `lv-${Math.min(5, Math.max(1, level))}`
}

watch(
  () => store.state?.username,
  () => {
    activeDetail.value = null
    void loadTeams()
  },
)

onMounted(() => {
  void loadTeams()
})
</script>

<template>
  <div class="page-heading">
    <div>
      <h1>教练与集训队空间。</h1>
      <p>查看全队专题掌握热力图、认证排行榜，教练可一键布置专项题单并跟踪完成度。</p>
    </div>
    <div class="heading-actions">
      <form class="join-inline" @submit.prevent="joinTeam">
        <input v-model.trim="joinCode" placeholder="输入团队邀请码" maxlength="24" />
        <button class="button outline" type="submit" :disabled="!!busy || !joinCode">
          <UserPlus :size="15" />加入团队
        </button>
      </form>
      <button class="button primary" @click="showCreate = !showCreate">
        <Plus :size="15" />创建集训队
      </button>
    </div>
  </div>

  <section v-if="showCreate" class="panel create-panel">
    <h2>创建新的集训队</h2>
    <form class="create-form" @submit.prevent="createTeam">
      <input v-model.trim="createForm.name" required maxlength="80" placeholder="团队名称（如 2026 校赛集训一队）" />
      <input v-model.trim="createForm.description" maxlength="300" placeholder="训练方向与简介（选填）" />
      <button class="button primary" type="submit" :disabled="!!busy">确认创建</button>
    </form>
  </section>

  <div v-if="loading && !teams.length" class="empty-state">正在加载集训队空间…</div>

  <template v-else-if="teams.length">
    <div class="team-tabs">
      <button
        v-for="t in teams"
        :key="t.id"
        :class="{ active: activeDetail?.id === t.id }"
        @click="selectTeam(t.id)"
      >
        <Users :size="14" />{{ t.name }}
        <span class="quiet-badge">{{ t.myRole === 'coach' ? '教练' : '队员' }}</span>
      </button>
    </div>

    <template v-if="activeDetail">
      <section class="panel team-banner">
        <div>
          <h2>{{ activeDetail.name }}</h2>
          <p class="panel-note">{{ activeDetail.description || 'ACM 集训协作空间' }}</p>
        </div>
        <div class="invite-pill">
          <span>邀请码</span>
          <strong class="mono">{{ activeDetail.inviteCode }}</strong>
          <button class="icon-button" aria-label="复制邀请码" @click="copyInvite(activeDetail.inviteCode)">
            <Copy :size="14" />
          </button>
        </div>
      </section>

      <div class="team-grid">
        <section class="panel">
          <div class="panel-heading">
            <h2><Trophy :size="17" class="inline-icon" />训练排行榜</h2>
            <span class="muted small-text">{{ activeDetail.members.length }} 名成员</span>
          </div>
          <div class="table-wrap">
            <table class="data-table">
              <thead>
                <tr>
                  <th>#</th>
                  <th>队员</th>
                  <th>CF 账号</th>
                  <th>通过题</th>
                  <th>周用时</th>
                  <th>平均效用</th>
                  <th>独立率</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(row, idx) in activeDetail.leaderboard" :key="row.userId">
                  <td class="mono">{{ idx + 1 }}</td>
                  <td><strong>{{ row.name }}</strong></td>
                  <td class="mono">
                    {{ row.handle || '-' }}
                    <ShieldCheck v-if="row.handleVerified" :size="13" class="verified-inline" title="CF 归属已验证" />
                  </td>
                  <td class="mono">{{ row.solvedCount }}</td>
                  <td class="mono">{{ row.weeklyMinutes }}m</td>
                  <td class="mono">{{ row.avgUtility >= 0 ? '+' : '' }}{{ row.avgUtility.toFixed(2) }}</td>
                  <td class="mono">{{ Math.round(row.independentRate * 100) }}%</td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <section class="panel">
          <div class="panel-heading">
            <h2><Flame :size="17" class="inline-icon" />全队专题掌握热力图</h2>
            <span class="muted small-text">1～5 级能力等级</span>
          </div>
          <div class="table-wrap">
            <table class="heat-table">
              <thead>
                <tr>
                  <th>队员</th>
                  <th v-for="topic in activeDetail.heatmapTopics" :key="topic">{{ topic }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in activeDetail.heatmap" :key="row.userId">
                  <td><strong>{{ row.name }}</strong></td>
                  <td v-for="topic in activeDetail.heatmapTopics" :key="topic">
                    <span class="heat-cell mono" :class="heatClass(row.levels[topic])">
                      {{ row.levels[topic] ?? '-' }}
                    </span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>
      </div>

      <section class="panel assignments-panel">
        <div class="panel-heading">
          <h2><ClipboardList :size="17" class="inline-icon" />团队训练题单</h2>
          <button
            v-if="activeDetail.myRole === 'coach'"
            class="button outline"
            @click="showAssign = !showAssign"
          >
            <Plus :size="14" />布置新题单
          </button>
        </div>

        <form v-if="showAssign" class="assign-form" @submit.prevent="createAssignment">
          <div class="assign-row">
            <input v-model.trim="assignForm.title" required maxlength="120" placeholder="题单标题（如 第 6 周二分与图论专项）" />
            <input v-model="assignForm.dueDate" type="date" />
          </div>
          <input
            v-model="assignForm.problemIdsText"
            required
            class="mono"
            placeholder="题库 ID，逗号分隔（如 CF-706-B, CF-474-B, LG-P2249）"
          />
          <input v-model.trim="assignForm.description" maxlength="500" placeholder="教练要求与提示（选填）" />
          <button class="button primary" type="submit" :disabled="!!busy">发布题单</button>
        </form>

        <div v-if="activeDetail.assignments.length" class="assign-list">
          <article v-for="a in activeDetail.assignments" :key="a.id" class="assign-card">
            <div class="assign-head">
              <div>
                <strong>{{ a.title }}</strong>
                <p class="panel-note">{{ a.description }}</p>
              </div>
              <span v-if="a.dueDate" class="quiet-badge mono">截止 {{ a.dueDate }}</span>
            </div>
            <div class="assign-probs">
              <a
                v-for="p in a.problems"
                :key="p.id"
                :href="p.url"
                target="_blank"
                rel="noopener noreferrer"
                class="tag mono"
              >
                {{ p.code }} {{ p.title }}
              </a>
            </div>
            <div class="completion-strip">
              <span v-for="(done, memberName) in a.completionByMember" :key="memberName" class="comp-chip">
                {{ memberName }}：<strong class="mono">{{ done }}/{{ a.problems.length }}</strong>
              </span>
            </div>
          </article>
        </div>
        <div v-else class="empty-state">教练尚未布置团队题单。</div>
      </section>
    </template>
  </template>

  <section v-else class="panel empty-plan">
    <h2>还没有加入集训队</h2>
    <p>输入教练提供的邀请码加入，或自己创建一个集训队来管理题单与热力图。</p>
  </section>
</template>

<style scoped>
.join-inline {
  display: flex;
  gap: 8px;
}
.join-inline input {
  width: 170px;
}
.create-panel {
  margin-bottom: 16px;
}
.create-form {
  display: grid;
  grid-template-columns: 1fr 1.5fr auto;
  gap: 10px;
  margin-top: 10px;
}
.team-tabs {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.team-tabs button {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 8px 14px;
  border-radius: 9px;
  border: 1px solid var(--line);
  background: #fff;
  font-weight: 600;
}
.team-tabs button.active {
  border-color: var(--cobalt);
  background: var(--cobalt-soft);
  color: var(--cobalt);
}
.team-banner {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}
.invite-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 7px 12px;
  border-radius: 9px;
  background: var(--surface-subtle);
  border: 1px solid var(--line);
}
.team-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 16px;
}
.inline-icon {
  color: var(--cobalt);
  vertical-align: -3px;
  margin-right: 6px;
}
.verified-inline {
  color: #0d8a52;
  vertical-align: -2px;
  margin-left: 4px;
}
.table-wrap {
  overflow-x: auto;
}
.data-table,
.heat-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.data-table th,
.data-table td,
.heat-table th,
.heat-table td {
  padding: 9px 8px;
  border-bottom: 1px solid var(--line);
  text-align: left;
  white-space: nowrap;
}
.data-table th,
.heat-table th {
  color: var(--ink-muted);
  font-weight: 600;
  font-size: 12px;
}
.heat-cell {
  display: inline-grid;
  place-items: center;
  width: 30px;
  height: 24px;
  border-radius: 6px;
  font-weight: 700;
  font-size: 12px;
}
.heat-cell.lv-0 {
  background: #f1f4f9;
  color: #9aa7bd;
}
.heat-cell.lv-1 {
  background: #fdeceb;
  color: #c93b2b;
}
.heat-cell.lv-2 {
  background: #fff4e0;
  color: #b76e00;
}
.heat-cell.lv-3 {
  background: #ebf0ff;
  color: #2350d2;
}
.heat-cell.lv-4 {
  background: #d8f3e5;
  color: #0d8a52;
}
.heat-cell.lv-5 {
  background: #0d8a52;
  color: #fff;
}
.assign-form {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px;
  border-radius: 10px;
  background: var(--surface-subtle);
  border: 1px solid var(--line);
  margin-bottom: 14px;
}
.assign-row {
  display: grid;
  grid-template-columns: 1fr 180px;
  gap: 10px;
}
.assign-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.assign-card {
  padding: 14px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
}
.assign-head {
  display: flex;
  justify-content: space-between;
  gap: 10px;
}
.assign-probs {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin: 10px 0;
}
.completion-strip {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 12.5px;
}
.comp-chip {
  padding: 3px 9px;
  border-radius: 6px;
  background: #fff;
  border: 1px solid var(--line);
}
@media (max-width: 1024px) {
  .team-grid,
  .create-form {
    grid-template-columns: 1fr;
  }
}
</style>

<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import {
  ArrowUpRight,
  CheckCircle2,
  Globe,
  Link2,
  RefreshCw,
  ShieldCheck,
  ShieldQuestion,
} from 'lucide-vue-next'
import CfSyncPage from '../components/CfSyncPage.vue'
import { api } from '../api'
import { useCoachStore } from '../stores/coach'
import type { AtCoderOverview, CfVerification } from '../types'

const store = useCoachStore()

const verification = ref<CfVerification | null>(null)
const verifyBusy = ref('')
const atcoder = ref<AtCoderOverview | null>(null)
const atcoderHandle = ref('')
const atcoderBusy = ref('')

async function loadExtras() {
  try {
    verification.value = await api<CfVerification>('/cf/verify')
  } catch {
    verification.value = null
  }
  try {
    atcoder.value = await api<AtCoderOverview>('/atcoder')
    atcoderHandle.value = atcoder.value.handle || ''
  } catch {
    atcoder.value = null
  }
}

async function startVerify() {
  if (verifyBusy.value) return
  verifyBusy.value = 'start'
  try {
    verification.value = await api<CfVerification>('/cf/verify/start', 'POST')
    store.notify('已生成验证令牌，请按提示操作后点击核验')
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '无法启动验证', true)
  } finally {
    verifyBusy.value = ''
  }
}

async function checkVerify() {
  if (verifyBusy.value) return
  verifyBusy.value = 'check'
  try {
    const res = await api<CfVerification>('/cf/verify/check', 'POST')
    verification.value = res
    if (res.verified) {
      await store.refreshState(false)
      store.notify('Codeforces 账号归属验证通过！')
    } else {
      store.notify(res.message || '尚未检测到验证标记，请稍后再试', true)
    }
  } catch (err) {
    store.notify(err instanceof Error ? err.message : '验证请求失败', true)
  } finally {
    verifyBusy.value = ''
  }
}

async function saveAndSyncAtCoder() {
  if (atcoderBusy.value) return
  atcoderBusy.value = 'sync'
  try {
    await api<AtCoderOverview>('/atcoder/handle', 'PUT', { handle: atcoderHandle.value.trim() })
    if (atcoderHandle.value.trim()) {
      atcoder.value = await api<AtCoderOverview>('/atcoder/sync', 'POST')
      store.notify(`AtCoder 同步完成，共 ${atcoder.value.solvedCount} 道已通过题`)
    } else {
      atcoder.value = await api<AtCoderOverview>('/atcoder')
      store.notify('已清除 AtCoder 用户名')
    }
  } catch (err) {
    store.notify(err instanceof Error ? err.message : 'AtCoder 同步失败', true)
  } finally {
    atcoderBusy.value = ''
  }
}

watch(
  () => store.state?.username,
  () => {
    void loadExtras()
  },
)

onMounted(() => {
  void loadExtras()
})
</script>

<template>
  <template v-if="store.state">
    <CfSyncPage
      :state="store.state"
      :job="store.syncJob"
      :busy="store.busy"
      @connect="store.connectCf"
      @sync="(mode) => store.syncCf(mode)"
      @cancel="store.cancelCf"
    />

    <div class="extra-sync-grid">
      <section class="panel verify-panel">
        <div class="panel-heading">
          <h2>
            <ShieldCheck v-if="verification?.verified" :size="18" class="ok-icon" />
            <ShieldQuestion v-else :size="18" class="muted" />
            Codeforces 账号归属验证
          </h2>
          <span v-if="verification?.verified" class="verified-badge">已验证本人归属</span>
          <span v-else class="quiet-badge">未验证</span>
        </div>
        <p class="panel-note">
          验证后将在集训队排行榜展示绿盾认证标记，防止冒用他人 CF handle。
        </p>

        <div v-if="store.state.demo" class="empty-state">
          请登录个人账号后执行 CF 归属验证。
        </div>
        <template v-else>
          <div v-if="verification?.verified" class="verified-box">
            <CheckCircle2 :size="18" />
            <span>
              已确认 <strong class="mono">{{ verification.handle }}</strong> 属于当前账号
              <small v-if="verification.verifiedAt">（{{ store.formatDate(verification.verifiedAt) }}）</small>
            </span>
          </div>

          <div v-else-if="verification?.token" class="token-box">
            <p>{{ verification.instruction }}</p>
            <div class="token-row">
              <code class="mono">{{ verification.token }}</code>
              <a
                v-if="verification.problemUrl"
                :href="verification.problemUrl"
                target="_blank"
                rel="noopener noreferrer"
                class="text-button"
              >
                前往 {{ verification.problemId }}<ArrowUpRight :size="14" />
              </a>
            </div>
            <div class="heading-actions">
              <button class="button primary" :disabled="!!verifyBusy" @click="checkVerify">
                {{ verifyBusy === 'check' ? '核验中…' : '我已完成，立即核验' }}
              </button>
              <button class="button outline" :disabled="!!verifyBusy" @click="startVerify">
                重新生成令牌
              </button>
            </div>
          </div>

          <button
            v-else
            class="button outline"
            :disabled="!!verifyBusy || !store.workspace?.profile.handle"
            @click="startVerify"
          >
            <ShieldCheck :size="15" />开始归属验证
          </button>
        </template>
      </section>

      <section class="panel atcoder-panel">
        <div class="panel-heading">
          <h2><Globe :size="18" class="inline-icon" />AtCoder 公开记录同步</h2>
          <span v-if="atcoder?.solvedCount" class="quiet-badge mono">
            {{ atcoder.solvedCount }} AC
          </span>
        </div>
        <p class="panel-note">
          通过 Kenkoooo AtCoder Problems 公开 API 同步 ABC / ARC / AGC 通过记录，纳入多平台成长报告。
        </p>

        <form class="atcoder-form" @submit.prevent="saveAndSyncAtCoder">
          <input
            v-model.trim="atcoderHandle"
            maxlength="24"
            pattern="[A-Za-z0-9_]{0,24}"
            placeholder="输入 AtCoder 用户名（如 tourist）"
          />
          <button class="button primary" type="submit" :disabled="!!atcoderBusy">
            <RefreshCw v-if="atcoderBusy" :size="15" class="spinning" />
            <Link2 v-else :size="15" />
            {{ atcoderBusy ? '同步中…' : '保存并同步' }}
          </button>
        </form>

        <div v-if="atcoder?.recentSolved?.length" class="ac-list">
          <a
            v-for="item in atcoder.recentSolved.slice(0, 8)"
            :key="item.submissionId"
            :href="item.url"
            target="_blank"
            rel="noopener noreferrer"
            class="ac-row"
          >
            <span class="mono ac-id">{{ item.problemId }}</span>
            <span class="ac-title">{{ item.title }}</span>
            <span v-if="item.difficulty !== null" class="quiet-badge mono">Diff {{ item.difficulty }}</span>
            <ArrowUpRight :size="14" class="muted" />
          </a>
        </div>
        <p v-else class="panel-note">尚未同步 AtCoder 记录。</p>
      </section>
    </div>
  </template>
</template>

<style scoped>
.extra-sync-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin-top: 20px;
}
.ok-icon {
  color: #0d8a52;
  vertical-align: -3px;
  margin-right: 6px;
}
.inline-icon {
  color: var(--cobalt);
  vertical-align: -3px;
  margin-right: 6px;
}
.verified-box {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 14px;
  border-radius: 9px;
  background: #e6f6ee;
  color: #0d8a52;
  margin-top: 12px;
}
.token-box {
  margin-top: 12px;
  padding: 13px;
  border-radius: 9px;
  background: var(--surface-subtle);
  border: 1px solid var(--line);
  display: flex;
  flex-direction: column;
  gap: 10px;
  font-size: 13px;
}
.token-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 12px;
  background: #fff;
  border-radius: 7px;
  border: 1px dashed var(--cobalt);
}
.token-row code {
  font-size: 15px;
  font-weight: 700;
  color: var(--cobalt);
}
.atcoder-form {
  display: flex;
  gap: 10px;
  margin: 12px 0;
}
.atcoder-form input {
  flex: 1;
}
.ac-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.ac-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 8px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
  font-size: 13px;
}
.ac-row:hover {
  border-color: var(--cobalt);
}
.ac-id {
  font-weight: 600;
  color: var(--cobalt);
}
.ac-title {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
@media (max-width: 960px) {
  .extra-sync-grid {
    grid-template-columns: 1fr;
  }
}
</style>

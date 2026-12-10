<script setup lang="ts">
import { watch } from 'vue'
import { useRouter } from 'vue-router'
import { Check, Library, Link2, RefreshCw, ShieldCheck } from 'lucide-vue-next'
import TopicPicker from '../components/TopicPicker.vue'
import { useCoachStore, WEEKDAYS } from '../stores/coach'

const store = useCoachStore()
const router = useRouter()

watch(
  () => store.draft?.manualLevel,
  (manual) => {
    if (manual && store.draft && store.trainingLevel) {
      store.draft.level = store.trainingLevel
    }
  },
)
</script>

<template>
  <template v-if="store.state && store.workspace && store.draft">
    <div class="page-heading">
      <div>
        <h1>让计划，贴合你的节奏。</h1>
        <p>从实际能投入的时间开始，留一点空间给复盘。</p>
      </div>
      <button class="button primary" :disabled="!!store.busy" form="profile-form" type="submit">
        <Check :size="16" />{{ store.busy === 'profile' ? '正在保存' : '保存设置' }}
      </button>
    </div>

    <form id="profile-form" class="settings-layout" @submit.prevent="store.saveProfile()">
      <div>
        <section class="panel form-panel">
          <h2>训练目标</h2>
          <label>
            昵称
            <input v-model="store.draft.name" required maxlength="30" />
          </label>
          <label>
            这段时间想达到什么目标
            <textarea
              v-model="store.draft.goal"
              maxlength="300"
              rows="3"
              placeholder="例如：巩固二分，能独立完成 1200 分左右的题目"
            />
          </label>
          <label>
            难度来源
            <select v-model="store.draft.manualLevel">
              <option :value="false">跟随已同步的 CF Rating</option>
              <option :value="true">手动设置</option>
            </select>
            <span class="field-hint">
              {{
                store.draft.manualLevel
                  ? '计划按你填写的难度筛选题目。'
                  : '同步后自动使用 CF Rating，不需要手填。'
              }}
            </span>
          </label>
          <label>
            训练起点 <span class="field-hint">CF 难度参考</span>
            <input
              v-if="store.draft.manualLevel"
              v-model.number="store.draft.level"
              type="number"
              min="1"
              max="3500"
              step="1"
              required
            />
            <input v-else :value="store.trainingLevel ?? ''" type="number" disabled />
          </label>
          <div class="field-label">想练习的专题</div>
          <TopicPicker v-model="store.draft.topics" :topics="store.topics" />
          <label>
            目标比赛日期
            <input v-model="store.draft.competitionDate" type="date" />
          </label>
          <label>
            荣誉与参赛经历
            <textarea
              v-model="store.draft.achievements"
              rows="3"
              maxlength="800"
              placeholder="可填写比赛名称、名次，以及你在个人赛或团队赛中的经历"
            />
            <span class="field-hint">自填背景供教练参考，能力等级仍依据训练记录。</span>
          </label>
        </section>

        <section class="panel form-panel">
          <h2>每周可用时间</h2>
          <p class="panel-note">每天填写 0～480 分钟，0 表示当天休息。排期会从本周剩余日期开始。</p>
          <div class="time-inputs">
            <label v-for="(day, index) in WEEKDAYS" :key="day">
              {{ day }}
              <input
                v-model.number="store.draft.dailyMinutes[index]"
                type="number"
                min="0"
                max="480"
                required
              />
              <span>分钟</span>
            </label>
          </div>
        </section>
      </div>

      <aside>
        <section class="panel form-panel connection-panel">
          <div class="panel-heading">
            <h2>连接 Codeforces</h2>
            <span v-if="store.state.handleVerified" class="verified-badge">
              <ShieldCheck :size="13" />已验证归属
            </span>
            <Link2 v-else :size="18" />
          </div>
          <label>
            CF handle
            <input
              v-model.trim="store.draft.handle"
              maxlength="24"
              placeholder="填写你的公开用户名"
              autocomplete="off"
            />
          </label>
          <p class="panel-note">
            保存后同步公开记录。前往「多平台同步」页可完成 CF 账号归属验证并接入 AtCoder。
          </p>
          <div class="heading-actions">
            <button
              class="button outline full-width"
              type="button"
              :disabled="!!store.busy || store.syncJob.status === 'running'"
              @click="store.syncCf('incremental', () => router.push('/cf'))"
            >
              <RefreshCw :size="15" :class="{ spinning: store.syncJob.status === 'running' }" />
              {{ store.syncJob.status === 'running' ? '正在同步' : '同步 CF 记录' }}
            </button>
            <RouterLink to="/cf" class="button outline full-width">验证归属与 AtCoder</RouterLink>
          </div>
          <p v-if="store.syncJob.status !== 'idle'" class="sync-message" role="status">
            {{ store.syncJob.message }}
          </p>
          <div v-if="store.workspace.sync.syncedAt" class="sync-details">
            <span>上次同步 {{ store.workspace.sync.handle }}</span>
            <strong>
              {{ store.workspace.sync.submissionCount }} 条提交 / {{ store.workspace.sync.solvedCount }} 道通过
            </strong>
            <small>
              {{ store.formatDate(store.workspace.sync.syncedAt) }}
              {{ store.workspace.sync.fullHistory ? ' · 完整历史已同步' : ' · 可到多平台同步页完整同步' }}
            </small>
          </div>
        </section>

        <section class="panel form-panel">
          <h2>训练教练模型</h2>
          <div class="engine-status">
            <span class="live-dot" />
            {{ store.state.aiConfigured ? '模型服务已配置' : '规则教练已启用' }}
          </div>
          <p class="panel-note">
            {{
              store.state.aiConfigured
                ? '模型服务将驱动周计划细化、苏格拉底提示、对拍反例归因、赛后复盘和工具调用对话。'
                : '未配置外部模型时，所有功能均具备离线规则引擎兜底。'
            }}
          </p>
          <p v-if="store.state.demo" class="panel-note">登录个人账号后可配置模型服务。</p>
          <template v-else>
            <label>
              服务地址
              <input
                v-model.trim="store.aiDraft.baseUrl"
                maxlength="500"
                placeholder="https://api.example.com/v1"
                autocomplete="off"
                spellcheck="false"
                @keydown.enter.prevent="store.saveAiSettings()"
              />
            </label>
            <label>
              模型名称
              <input
                v-model.trim="store.aiDraft.model"
                maxlength="160"
                placeholder="填写服务商提供的模型 ID"
                autocomplete="off"
                spellcheck="false"
                @keydown.enter.prevent="store.saveAiSettings()"
              />
            </label>
            <label>
              API Key
              <input
                v-model.trim="store.aiDraft.apiKey"
                type="password"
                maxlength="1024"
                :placeholder="store.state.aiSettings.hasLocalKey ? '已保存，留空保留原 Key' : '输入 API Key'"
                autocomplete="new-password"
                spellcheck="false"
                @keydown.enter.prevent="store.saveAiSettings()"
              />
            </label>
            <p v-if="store.state.aiSettings.unreadable" class="panel-note">本机配置无法读取，请重新填写或清除。</p>
            <p class="panel-note">
              Key 按账号加密保存在本机，保存后无法在页面查看。Prompt 模板统一由服务端外置管理。
            </p>
            <div class="ai-settings-actions">
              <button class="button primary" type="button" :disabled="!!store.busy" @click="store.saveAiSettings()">
                {{ store.busy === 'ai-save' ? '正在保存' : '保存模型配置' }}
              </button>
              <button
                v-if="store.state.aiConfigured"
                class="button outline"
                type="button"
                :disabled="!!store.busy"
                @click="store.testAiSettings()"
              >
                {{ store.busy === 'ai-test' ? '正在测试' : '测试连接' }}
              </button>
              <button
                v-if="store.state.aiSettings.hasLocalKey || store.state.aiSettings.unreadable"
                class="button outline"
                type="button"
                :disabled="!!store.busy"
                @click="store.clearAiSettings()"
              >
                清除本机配置
              </button>
            </div>
          </template>
        </section>

        <div class="source-note">
          <Library :size="17" />
          <p>洛谷使用精选题链接，完成情况由你手动记录。</p>
        </div>
      </aside>
    </form>
  </template>
</template>

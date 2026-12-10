<script setup lang="ts">
import { useRouter } from 'vue-router'
import {
  ArrowRight,
  ArrowUpRight,
  Check,
  LoaderCircle,
  LogIn,
  NotebookPen,
  Settings2,
  Sparkles,
  X,
} from 'lucide-vue-next'
import { useCoachStore, WEEKDAYS } from '../stores/coach'

const store = useCoachStore()
const router = useRouter()

function closeModal(event?: MouseEvent) {
  if (!store.busy && (!event || event.target === event.currentTarget)) {
    store.modal = null
  }
}

function handleSubmitAuth() {
  void store.submitAuth((mode) => {
    void router.push(mode === 'register' ? '/settings' : '/dashboard')
  })
}

function handleEnterDemo() {
  void store.enterDemo(() => {
    void router.push('/dashboard')
  })
}

function handleLogout() {
  void store.logout(() => {
    void router.push('/dashboard')
  })
}
</script>

<template>
  <div v-if="store.modal && store.state && store.workspace" class="modal-backdrop" @click="closeModal">
    <section
      class="modal"
      :class="{ 'wide-modal': store.modal === 'adjust' }"
      role="dialog"
      aria-modal="true"
      :aria-label="
        store.modal === 'feedback'
          ? '记录训练复盘'
          : store.modal === 'adjust'
            ? '调整训练计划'
            : store.modal === 'account'
              ? '账户管理'
              : '进入训练空间'
      "
    >
      <button
        class="modal-close icon-button"
        :disabled="!!store.busy"
        aria-label="关闭弹窗"
        @click="closeModal()"
      >
        <X :size="20" />
      </button>

      <template v-if="store.modal === 'feedback' && store.activeTask">
        <span class="modal-symbol"><NotebookPen :size="24" /></span>
        <h2>这次练习，留下了什么？</h2>
        <p class="modal-subtitle">{{ store.problemMap[store.activeTask.problemId]?.title || store.activeTask.problemId }}</p>
        <form @submit.prevent="store.saveFeedback()">
          <div class="field-label">完成情况</div>
          <div class="outcome-options">
            <label
              v-for="option in [
                { id: 'independent', label: '独立完成' },
                { id: 'editorial', label: '参考题解' },
                { id: 'stuck', label: '仍在探索' },
              ]"
              :key="option.id"
              :class="{ chosen: store.feedbackForm.outcome === option.id }"
            >
              <input v-model="store.feedbackForm.outcome" type="radio" :value="option.id" name="outcome" />
              {{ option.label }}
            </label>
          </div>
          <p class="field-hint">若本题解锁过第 3～4 级苏格拉底提示，系统会自动按「参考题解」计入能力画像。</p>
          <label>
            实际训练用时（分钟）
            <input v-model.number="store.feedbackForm.minutes" type="number" min="1" max="600" required />
          </label>
          <label>
            思路、卡点或下一次要注意的事
            <textarea
              v-model="store.feedbackForm.note"
              rows="4"
              maxlength="1500"
              placeholder="例如：二分方向能判断，但左右边界还需要再练习。"
            />
          </label>
          <label>
            本次实际失误
            <textarea
              v-model="store.feedbackForm.mistakeNote"
              rows="2"
              maxlength="400"
              placeholder="例如：多组测试忘了清空数组。没有失误可以留空。"
            />
          </label>
          <label>
            题解要点（选填）
            <textarea
              v-model="store.feedbackForm.editorialNotes"
              rows="2"
              maxlength="1200"
              placeholder="题目标签太宽时，可粘贴题解里的算法名称或做法。"
            />
          </label>
          <button class="button primary full-width" :disabled="!!store.busy" type="submit">
            {{ store.busy === 'feedback' ? '正在保存' : '保存这次复盘' }}<Check :size="16" />
          </button>
        </form>
      </template>

      <template v-if="store.modal === 'adjust'">
        <span class="modal-symbol"><Sparkles :size="24" /></span>
        <h2>让下一步，更适合现在的你。</h2>
        <p class="modal-subtitle">
          {{
            store.state.aiConfigured
              ? '结合训练反馈与效用趋势生成方案，确认后应用。'
              : '当前使用规则教练，根据反馈、ZPD 难度带与时间条件生成方案。'
          }}
        </p>
        <form @submit.prevent="store.propose()">
          <label>
            这次想怎么调整
            <textarea
              v-model="store.instruction"
              rows="3"
              maxlength="1500"
              placeholder="例如：周六只有30分钟。最近二分参考了题解，想再独立练习。"
            />
          </label>
          <p class="field-hint">
            规则模式支持“周六30分钟”“周四没时间”“每天30分钟”等时间条件，专题巩固依据已保存的复盘。
          </p>
          <button class="button outline full-width" :disabled="!!store.busy" type="submit">
            <LoaderCircle v-if="store.busy === 'adjust'" :size="16" class="spinning" />
            <Sparkles v-else :size="16" />
            {{ store.busy === 'adjust' ? '正在生成方案' : '生成调整方案' }}
          </button>
        </form>
        <div v-if="store.workspace.proposal" class="proposal">
          <div class="proposal-heading">
            <strong>调整方案</strong>
            <span class="quiet-badge">{{
              store.workspace.proposal.engine === 'model' ? '模型生成' : '规则生成'
            }}</span>
          </div>
          <p>{{ store.workspace.proposal.reason }}</p>
          <p v-if="store.workspace.proposal.plan.timeEcho" class="proposal-time">
            时间解析：{{ store.workspace.proposal.plan.timeEcho }}
          </p>
          <ul v-if="store.workspace.proposal.basis?.length" class="basis-list">
            <li v-for="(item, index) in store.workspace.proposal.basis" :key="index">
              <span>依据</span>{{ item }}
            </li>
          </ul>
          <div class="proposal-comparison">
            <div>
              <small>当前计划</small>
              <strong>{{ store.tasks.filter((task) => task.status === 'todo').length }} 道待做题</strong>
              <span>{{ store.scheduledMinutes }} 分钟总安排</span>
            </div>
            <ArrowRight :size="20" />
            <div>
              <small>调整之后</small>
              <strong>
                {{ store.workspace.proposal.plan.tasks.filter((task) => task.status === 'todo').length }}
                道待做题
              </strong>
              <span>
                {{ store.workspace.proposal.plan.tasks.reduce((sum, task) => sum + task.minutes, 0) }}
                分钟总安排
              </span>
            </div>
          </div>
          <ul class="proposal-tasks">
            <li
              v-for="task in store.workspace.proposal.plan.tasks.filter((t) => t.status === 'todo')"
              :key="task.id"
            >
              <span>{{ WEEKDAYS[task.day] }}</span>
              <strong>{{ store.problemMap[task.problemId]?.title || task.problemId }}</strong>
              <small>{{ task.minutes }} 分钟</small>
            </li>
          </ul>
          <p class="panel-note">{{ store.workspace.proposal.modelMessage }}</p>
          <button class="button primary full-width" :disabled="!!store.busy" @click="store.acceptProposal()">
            应用这个方案<Check :size="16" />
          </button>
        </div>
      </template>

      <template v-if="store.modal === 'auth'">
        <span class="modal-symbol"><LogIn :size="24" /></span>
        <h2>进入你的训练空间。</h2>
        <p class="modal-subtitle">创建独立账号，保存自己的目标、计划、CF/AtCoder 记录与复盘。</p>
        <div class="auth-tabs">
          <button :class="{ active: store.authMode === 'register' }" @click="store.authMode = 'register'">
            创建账号
          </button>
          <button :class="{ active: store.authMode === 'login' }" @click="store.authMode = 'login'">
            已有账号
          </button>
        </div>
        <form @submit.prevent="handleSubmitAuth">
          <label>
            用户名
            <input
              v-model.trim="store.credentials.username"
              required
              pattern="[A-Za-z0-9_]{3,24}"
              placeholder="3～24 位字母、数字或下划线"
              autocomplete="username"
            />
          </label>
          <label>
            密码
            <input
              v-model="store.credentials.password"
              required
              minlength="8"
              maxlength="72"
              type="password"
              placeholder="至少 8 个字符"
              :autocomplete="store.authMode === 'register' ? 'new-password' : 'current-password'"
            />
          </label>
          <button class="button primary full-width" :disabled="!!store.busy" type="submit">
            {{ store.authMode === 'register' ? '创建我的空间' : '登录训练空间' }}<ArrowRight :size="16" />
          </button>
        </form>
        <button class="text-button demo-entry" :disabled="!!store.busy" @click="handleEnterDemo">
          重置并进入独立演示空间<ArrowUpRight :size="14" />
        </button>
      </template>

      <template v-if="store.modal === 'account'">
        <span class="modal-symbol"><LogIn :size="24" /></span>
        <h2>账户管理</h2>
        <p class="modal-subtitle">当前登录账号</p>
        <div class="account-info">
          <div class="account-avatar-large">{{ store.workspace.profile.name.slice(0, 1) }}</div>
          <div>
            <strong>{{ store.workspace.profile.name }}</strong>
            <span class="account-username">@{{ store.state.username }}</span>
          </div>
        </div>
        <div class="account-actions">
          <button
            class="button outline full-width"
            type="button"
            :disabled="!!store.busy"
            @click="
              store.modal = null;
              router.push('/settings')
            "
          >
            个人设置<Settings2 :size="16" />
          </button>
          <button class="button outline full-width" type="button" :disabled="!!store.busy" @click="handleLogout">
            退出登录<ArrowRight :size="16" />
          </button>
        </div>
        <p class="panel-note">退出登录会回到独立隔离的演示沙箱，你的个人数据仍保留，重新登录即可继续。</p>
      </template>
    </section>
  </div>
</template>

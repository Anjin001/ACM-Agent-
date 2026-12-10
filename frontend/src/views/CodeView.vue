<script setup lang="ts">
import { LogIn, Terminal } from 'lucide-vue-next'
import CodeWorkspace from '../components/CodeWorkspace.vue'
import { useCoachStore } from '../stores/coach'

const store = useCoachStore()
</script>

<template>
  <template v-if="store.state">
    <div class="page-heading">
      <div>
        <h1>让代码，也进入训练闭环。</h1>
        <p>打开本机代码目录进行静态 + AI 语义审查，或直接前往本地判题工作台运行与对拍。</p>
      </div>
      <div class="heading-actions">
        <RouterLink to="/judge" class="button outline">
          <Terminal :size="15" />本地判题与对拍
        </RouterLink>
        <button v-if="store.state.demo" class="button primary" @click="store.modal = 'auth'">
          <LogIn :size="16" />创建我的空间
        </button>
      </div>
    </div>
    <CodeWorkspace
      :key="store.state.username"
      :ai-configured="store.state.aiConfigured"
      @notify="store.notify"
      @refresh="store.loadMemory()"
    />
    <section v-if="store.state.demo" class="panel gated-panel">
      <p class="panel-note">
        演示空间展示示例代码报告，不读取本机文件，避免误传私人代码。登录个人账号后可扫描自己的目录。
      </p>
    </section>
  </template>
</template>

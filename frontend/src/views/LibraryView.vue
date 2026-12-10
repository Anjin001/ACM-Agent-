<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { RefreshCw } from 'lucide-vue-next'
import ProblemLibrary from '../components/ProblemLibrary.vue'
import { useCoachStore } from '../stores/coach'

const store = useCoachStore()
const route = useRoute()
const initialTopic = computed(() => (typeof route.query.topic === 'string' ? route.query.topic : 'all'))
</script>

<template>
  <template v-if="store.state">
    <div class="page-heading">
      <div>
        <h1>找到适合下一步的题目。</h1>
        <p>{{ store.state.catalogTotal.toLocaleString() }} 道题目，支持专题、难度与完成状态筛选。</p>
      </div>
      <RouterLink to="/cf" class="button outline">
        <RefreshCw :size="15" />多平台同步
      </RouterLink>
    </div>
    <ProblemLibrary
      :topics="store.topics"
      :revision="store.state.revision"
      :initial-topic="initialTopic"
    />
    <p class="below-note">
      CF 题目来自官方题库快照。洛谷题目为人工精选，名称为训练主题，题目难度与内容以原题为准。
    </p>
  </template>
</template>

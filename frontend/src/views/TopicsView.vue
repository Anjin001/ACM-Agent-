<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { List, Network } from 'lucide-vue-next'
import KnowledgeGraph from '../components/KnowledgeGraph.vue'
import TopicsPage from '../components/TopicsPage.vue'
import { useCoachStore } from '../stores/coach'

const store = useCoachStore()
const router = useRouter()
const viewMode = ref<'graph' | 'directory'>('graph')

function browseTopic(name: string) {
  void router.push({ path: '/library', query: { topic: name } })
}

onMounted(() => {
  if (!store.profileModel) void store.loadProfileModel()
})
</script>

<template>
  <template v-if="store.state && store.workspace">
    <div class="view-bar">
      <div class="mode-switch">
        <button :class="{ active: viewMode === 'graph' }" @click="viewMode = 'graph'">
          <Network :size="15" />84 专题交互知识图谱
        </button>
        <button :class="{ active: viewMode === 'directory' }" @click="viewMode = 'directory'">
          <List :size="15" />路线与目录详情
        </button>
      </div>
    </div>

    <template v-if="viewMode === 'graph'">
      <div class="page-heading">
        <div>
          <h1>算法知识前置图谱。</h1>
          <p>{{ store.topics.length }} 个专题按依赖关系分层展开，节点颜色实时映射你的掌握度。</p>
        </div>
      </div>
      <KnowledgeGraph
        :topics="store.topics"
        :selected-topics="store.workspace.profile.topics"
        :profile-model="store.profileModel"
        :busy="store.busy"
        @add="store.addTopic"
        @browse="browseTopic"
      />
    </template>

    <TopicsPage
      v-else
      :state="store.state"
      :busy="store.busy"
      @add="store.addTopic"
      @route="store.setTopics"
      @browse="browseTopic"
    />
  </template>
</template>

<style scoped>
.view-bar {
  margin-bottom: 14px;
}
.mode-switch {
  display: inline-flex;
  background: #e9eef7;
  padding: 3px;
  border-radius: 10px;
}
.mode-switch button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 14px;
  border-radius: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-muted);
}
.mode-switch button.active {
  background: #fff;
  color: var(--cobalt);
  box-shadow: 0 1px 3px rgba(16, 23, 38, 0.08);
}
</style>

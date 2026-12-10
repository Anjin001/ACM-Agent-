<script setup lang="ts">
import { computed, ref } from 'vue'
import { ArrowRight, Check, Plus, ZoomIn, ZoomOut } from 'lucide-vue-next'
import type { ProfileModel, Topic } from '../types'

const props = defineProps<{
  topics: Topic[]
  selectedTopics: string[]
  profileModel: ProfileModel | null
  busy: string
}>()

const emit = defineEmits<{
  add: [name: string]
  browse: [name: string]
}>()

const activeCategory = ref('全部')
const activeNode = ref<string>(props.topics[0]?.name || '二分')
const zoom = ref(1)

const categories = computed(() => ['全部', ...new Set(props.topics.map((t) => t.category))])

const filteredTopics = computed(() =>
  activeCategory.value === '全部'
    ? props.topics
    : props.topics.filter((t) => t.category === activeCategory.value),
)

const masteryByTopic = computed(() => {
  const map: Record<string, { level: number | null; rate: number; samples: number }> = {}
  for (const stat of props.profileModel?.topics || []) {
    map[stat.name] = { level: stat.level, rate: stat.independentRate, samples: stat.samples }
  }
  return map
})

interface GraphNode {
  topic: Topic
  x: number
  y: number
  layer: number
  mastery: 'mastered' | 'progress' | 'weak' | 'untouched'
}

const layout = computed(() => {
  const list = filteredTopics.value
  const nameSet = new Set(list.map((t) => t.name))
  const topicMap = new Map(list.map((t) => [t.name, t]))
  const depthMemo = new Map<string, number>()

  function depthOf(name: string, stack = new Set<string>()): number {
    if (depthMemo.has(name)) return depthMemo.get(name)!
    if (stack.has(name)) return 0
    stack.add(name)
    const item = topicMap.get(name)
    if (!item || !item.prerequisites.length) {
      depthMemo.set(name, 0)
      return 0
    }
    let maxParent = -1
    for (const pre of item.prerequisites) {
      if (nameSet.has(pre)) maxParent = Math.max(maxParent, depthOf(pre, stack))
    }
    const d = maxParent + 1
    depthMemo.set(name, d)
    return d
  }

  const columns = new Map<number, Topic[]>()
  for (const t of list) {
    const d = depthOf(t.name)
    if (!columns.has(d)) columns.set(d, [])
    columns.get(d)!.push(t)
  }

  const colKeys = [...columns.keys()].sort((a, b) => a - b)
  const nodes: GraphNode[] = []
  const nodePos = new Map<string, GraphNode>()

  const colGap = 210
  const rowGap = 54
  let maxY = 380

  for (const colIdx of colKeys) {
    const colTopics = columns.get(colIdx)!
    colTopics.sort((a, b) => a.category.localeCompare(b.category) || a.name.localeCompare(b.name))
    colTopics.forEach((t, rowIdx) => {
      const m = masteryByTopic.value[t.name]
      let mastery: GraphNode['mastery'] = 'untouched'
      if (m && m.samples > 0) {
        if ((m.level ?? 0) >= 4 || m.rate >= 0.75) mastery = 'mastered'
        else if (m.rate >= 0.45) mastery = 'progress'
        else mastery = 'weak'
      }
      const x = 40 + colIdx * colGap
      const y = 38 + rowIdx * rowGap
      maxY = Math.max(maxY, y + 64)
      const node: GraphNode = { topic: t, x, y, layer: colIdx, mastery }
      nodes.push(node)
      nodePos.set(t.name, node)
    })
  }

  const edges: { from: GraphNode; to: GraphNode }[] = []
  for (const node of nodes) {
    for (const pre of node.topic.prerequisites) {
      const parent = nodePos.get(pre)
      if (parent) edges.push({ from: parent, to: node })
    }
  }

  const width = Math.max(760, 40 + (colKeys.length || 1) * colGap + 40)
  return { nodes, edges, width, height: maxY }
})

const selectedDetail = computed(
  () => props.topics.find((t) => t.name === activeNode.value) || filteredTopics.value[0] || null,
)

const relatedNames = computed(() => {
  const current = selectedDetail.value
  if (!current) return new Set<string>()
  const rel = new Set<string>([current.name, ...current.prerequisites])
  for (const t of props.topics) {
    if (t.prerequisites.includes(current.name)) rel.add(t.name)
  }
  return rel
})
</script>

<template>
  <section class="graph-shell panel">
    <div class="graph-toolbar">
      <div class="cat-pills">
        <button
          v-for="cat in categories"
          :key="cat"
          :class="{ active: activeCategory === cat }"
          @click="activeCategory = cat"
        >
          {{ cat }}
        </button>
      </div>
      <div class="graph-controls">
        <div class="legend">
          <span><i class="dot mastered" />掌握</span>
          <span><i class="dot progress" />巩固中</span>
          <span><i class="dot weak" />薄弱</span>
          <span><i class="dot untouched" />未练</span>
        </div>
        <button class="icon-button" aria-label="缩小" @click="zoom = Math.max(0.6, +(zoom - 0.1).toFixed(1))">
          <ZoomOut :size="16" />
        </button>
        <span class="mono small-text">{{ Math.round(zoom * 100) }}%</span>
        <button class="icon-button" aria-label="放大" @click="zoom = Math.min(1.4, +(zoom + 0.1).toFixed(1))">
          <ZoomIn :size="16" />
        </button>
      </div>
    </div>

    <div class="graph-body">
      <div class="svg-viewport">
        <svg
          :width="layout.width * zoom"
          :height="layout.height * zoom"
          :viewBox="`0 0 ${layout.width} ${layout.height}`"
          role="img"
          aria-label="84专题算法知识前置图谱"
        >
          <defs>
            <marker id="arrow-muted" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto">
              <path d="M 0 1 L 8 5 L 0 9 z" fill="#b9c6db" />
            </marker>
            <marker id="arrow-active" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto">
              <path d="M 0 1 L 8 5 L 0 9 z" fill="#2350d2" />
            </marker>
          </defs>

          <path
            v-for="(edge, idx) in layout.edges"
            :key="idx"
            :d="`M ${edge.from.x + 148} ${edge.from.y + 18} C ${edge.from.x + 182} ${edge.from.y + 18}, ${edge.to.x - 34} ${edge.to.y + 18}, ${edge.to.x} ${edge.to.y + 18}`"
            fill="none"
            :stroke="
              edge.from.topic.name === activeNode || edge.to.topic.name === activeNode
                ? '#2350d2'
                : '#cfd9e8'
            "
            :stroke-width="
              edge.from.topic.name === activeNode || edge.to.topic.name === activeNode ? 2.2 : 1.2
            "
            :marker-end="
              edge.from.topic.name === activeNode || edge.to.topic.name === activeNode
                ? 'url(#arrow-active)'
                : 'url(#arrow-muted)'
            "
          />

          <g
            v-for="node in layout.nodes"
            :key="node.topic.name"
            class="graph-node"
            :class="[
              node.mastery,
              {
                selected: node.topic.name === activeNode,
                dimmed: activeNode && !relatedNames.has(node.topic.name),
              },
            ]"
            :transform="`translate(${node.x}, ${node.y})`"
            @click="activeNode = node.topic.name"
          >
            <rect width="148" height="36" rx="8" />
            <circle cx="14" cy="18" r="4.5" class="node-dot" />
            <text x="26" y="22" font-size="12.5" font-weight="600">
              {{ node.topic.name.length > 9 ? node.topic.name.slice(0, 8) + '…' : node.topic.name }}
            </text>
          </g>
        </svg>
      </div>

      <aside v-if="selectedDetail" class="inspector">
        <span class="quiet-badge">{{ selectedDetail.category }}</span>
        <h3>{{ selectedDetail.name }}</h3>
        <p class="ins-summary">{{ selectedDetail.summary }}</p>

        <div class="ins-stat">
          <span>掌握状态</span>
          <strong v-if="masteryByTopic[selectedDetail.name]?.samples">
            {{ Math.round(masteryByTopic[selectedDetail.name].rate * 100) }}% 独立（{{
              masteryByTopic[selectedDetail.name].samples
            }}
            题）
          </strong>
          <strong v-else>尚未记录复盘</strong>
        </div>

        <div class="ins-block">
          <small>前置专题</small>
          <div class="ins-tags">
            <button
              v-for="pre in selectedDetail.prerequisites"
              :key="pre"
              class="tag"
              @click="activeNode = pre"
            >
              {{ pre }}
            </button>
            <span v-if="!selectedDetail.prerequisites.length" class="muted small-text">可直接入门</span>
          </div>
        </div>

        <div class="ins-block">
          <small>核心检查点</small>
          <ul class="ins-steps">
            <li v-for="step in selectedDetail.steps.slice(0, 4)" :key="step">{{ step }}</li>
          </ul>
        </div>

        <div class="ins-actions">
          <button
            class="button primary full-width"
            :disabled="!!busy || selectedTopics.includes(selectedDetail.name)"
            @click="emit('add', selectedDetail.name)"
          >
            <Check v-if="selectedTopics.includes(selectedDetail.name)" :size="15" />
            <Plus v-else :size="15" />
            {{ selectedTopics.includes(selectedDetail.name) ? '已在训练方向中' : '加入训练方向' }}
          </button>
          <button class="button outline full-width" @click="emit('browse', selectedDetail.name)">
            去题库练此专题<ArrowRight :size="15" />
          </button>
        </div>
      </aside>
    </div>
  </section>
</template>

<style scoped>
.graph-shell {
  padding: 18px;
}
.graph-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.cat-pills {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.cat-pills button {
  padding: 5px 11px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
  font-size: 12.5px;
  color: var(--ink-muted);
}
.cat-pills button.active {
  background: var(--cobalt-soft);
  border-color: var(--cobalt);
  color: var(--cobalt);
  font-weight: 600;
}
.graph-controls {
  display: flex;
  align-items: center;
  gap: 8px;
}
.legend {
  display: flex;
  gap: 10px;
  font-size: 12px;
  color: var(--ink-muted);
  margin-right: 6px;
}
.legend span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
}
.dot.mastered {
  background: #0d8a52;
}
.dot.progress {
  background: #2350d2;
}
.dot.weak {
  background: #c93b2b;
}
.dot.untouched {
  background: #9aa7bd;
}
.graph-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 290px;
  gap: 16px;
}
.svg-viewport {
  overflow: auto;
  max-height: 580px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: #f9fbfe;
}
.graph-node {
  cursor: pointer;
  transition: opacity 0.15s;
}
.graph-node rect {
  fill: #fff;
  stroke: #cdd7e6;
  stroke-width: 1.4;
}
.graph-node text {
  fill: #162033;
}
.graph-node .node-dot {
  fill: #9aa7bd;
}
.graph-node.mastered rect {
  fill: #eefaf4;
  stroke: #6bc497;
}
.graph-node.mastered .node-dot {
  fill: #0d8a52;
}
.graph-node.progress rect {
  fill: #eff4ff;
  stroke: #7fa0f5;
}
.graph-node.progress .node-dot {
  fill: #2350d2;
}
.graph-node.weak rect {
  fill: #fff1f0;
  stroke: #e48f85;
}
.graph-node.weak .node-dot {
  fill: #c93b2b;
}
.graph-node.selected rect {
  stroke: #2350d2;
  stroke-width: 2.5;
}
.graph-node.dimmed {
  opacity: 0.42;
}
.inspector {
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--surface-subtle);
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.inspector h3 {
  font-size: 19px;
}
.ins-summary {
  font-size: 13px;
  line-height: 1.65;
  color: var(--ink-muted);
}
.ins-stat {
  display: flex;
  justify-content: space-between;
  padding: 9px 11px;
  border-radius: 8px;
  background: #fff;
  border: 1px solid var(--line);
  font-size: 12.5px;
}
.ins-block small {
  display: block;
  font-size: 11.5px;
  color: var(--ink-muted);
  margin-bottom: 6px;
}
.ins-tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.ins-steps {
  margin: 0;
  padding-left: 16px;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--ink);
}
.ins-actions {
  margin-top: auto;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
@media (max-width: 980px) {
  .graph-body {
    grid-template-columns: 1fr;
  }
}
</style>

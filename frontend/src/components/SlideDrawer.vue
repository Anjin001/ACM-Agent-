<script setup lang="ts">
import { watch, onUnmounted } from 'vue'
import { X } from 'lucide-vue-next'

const props = defineProps<{
  open: boolean
  title: string
  subtitle?: string
  wide?: boolean
}>()

const emit = defineEmits<{
  close: []
}>()

function onKey(event: KeyboardEvent) {
  if (event.key === 'Escape' && props.open) emit('close')
}

watch(
  () => props.open,
  (val) => {
    document.body.style.overflow = val ? 'hidden' : ''
    if (val) window.addEventListener('keydown', onKey)
    else window.removeEventListener('keydown', onKey)
  },
)

onUnmounted(() => {
  document.body.style.overflow = ''
  window.removeEventListener('keydown', onKey)
})
</script>

<template>
  <Teleport to="body">
    <div v-if="open" class="drawer-backdrop" @click.self="emit('close')">
      <aside class="drawer-sheet" :class="{ wide }" role="dialog" aria-modal="true" :aria-label="title">
        <header class="drawer-header">
          <div class="drawer-title-group">
            <div class="drawer-title-line">
              <span class="drawer-accent-dot" />
              <h2>{{ title }}</h2>
            </div>
            <p v-if="subtitle">{{ subtitle }}</p>
          </div>
          <div class="drawer-header-right">
            <slot name="actions" />
            <button type="button" class="icon-button drawer-close-btn" aria-label="关闭抽屉" @click="emit('close')">
              <X :size="17" />
            </button>
          </div>
        </header>
        <div v-if="$slots.tabs" class="drawer-tabs-row">
          <slot name="tabs" />
        </div>
        <div class="drawer-body">
          <slot />
        </div>
      </aside>
    </div>
  </Teleport>
</template>

<style scoped>
.drawer-backdrop {
  position: fixed;
  inset: 0;
  z-index: 48;
  background: rgba(15, 23, 42, 0.24);
  backdrop-filter: blur(4px);
  display: flex;
  justify-content: flex-end;
  padding: 12px 12px 12px 0;
  animation: drawerFade 0.22s ease;
}
.drawer-sheet {
  width: min(760px, 94vw);
  height: calc(100vh - 24px);
  background: rgba(248, 250, 252, 0.96);
  backdrop-filter: blur(26px);
  border: 1px solid rgba(255, 255, 255, 0.9);
  border-radius: 22px;
  box-shadow:
    -18px 0 48px rgba(15, 23, 42, 0.18),
    0 2px 12px rgba(15, 23, 42, 0.06);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  animation: drawerSlide 0.3s cubic-bezier(0.22, 1, 0.36, 1);
}
.drawer-sheet.wide {
  width: min(920px, 94vw);
}
.drawer-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  padding: 18px 22px 14px;
  background: rgba(255, 255, 255, 0.9);
  border-bottom: 1px solid rgba(15, 23, 42, 0.07);
  flex-shrink: 0;
}
.drawer-title-line {
  display: flex;
  align-items: center;
  gap: 8px;
}
.drawer-accent-dot {
  width: 9px;
  height: 9px;
  border-radius: 99px;
  background: linear-gradient(135deg, #22c55e, #059669);
  box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.18);
}
.drawer-header h2 {
  font-size: 18.5px;
  font-weight: 750;
  color: #0f172a;
}
.drawer-header p {
  margin-top: 3px;
  font-size: 13px;
  color: #64748b;
}
.drawer-header-right {
  display: flex;
  align-items: center;
  gap: 10px;
}
.drawer-close-btn {
  border-radius: 10px;
}
.drawer-tabs-row {
  padding: 10px 22px;
  background: rgba(255, 255, 255, 0.72);
  border-bottom: 1px solid rgba(15, 23, 42, 0.07);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.drawer-body {
  flex: 1;
  overflow-y: auto;
  padding: 18px 22px 34px;
  display: grid;
  gap: 16px;
  align-content: start;
}

@keyframes drawerFade {
  from { opacity: 0; }
  to { opacity: 1; }
}
@keyframes drawerSlide {
  from { transform: translateX(48px); opacity: 0.55; }
  to { transform: translateX(0); opacity: 1; }
}
</style>

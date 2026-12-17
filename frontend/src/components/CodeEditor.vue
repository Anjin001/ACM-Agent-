<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Check, Copy } from 'lucide-vue-next'

const props = withDefaults(
  defineProps<{
    modelValue: string
    placeholder?: string
    rows?: number
    maxlength?: number
    disabled?: boolean
    highlightLine?: number | null
    language?: string
    compact?: boolean
  }>(),
  {
    placeholder: '',
    rows: 8,
    maxlength: undefined,
    disabled: false,
    highlightLine: null,
    language: '',
    compact: false,
  },
)

const emit = defineEmits<{
  'update:modelValue': [value: string]
}>()

const textareaRef = ref<HTMLTextAreaElement | null>(null)
const gutterRef = ref<HTMLElement | null>(null)
const copied = ref(false)

const lineCount = computed(() => {
  const count = (props.modelValue || '').split('\n').length
  return Math.max(count, props.rows)
})

const actualLines = computed(() => (props.modelValue ? props.modelValue.split('\n').length : 0))

function syncScroll() {
  if (textareaRef.value && gutterRef.value) {
    gutterRef.value.scrollTop = textareaRef.value.scrollTop
  }
}

function onInput(event: Event) {
  emit('update:modelValue', (event.target as HTMLTextAreaElement).value)
}

function onKeydown(event: KeyboardEvent) {
  if (event.key !== 'Tab' || props.disabled) return
  event.preventDefault()
  const el = textareaRef.value
  if (!el) return
  const start = el.selectionStart
  const end = el.selectionEnd
  const value = props.modelValue || ''
  const next = value.slice(0, start) + '    ' + value.slice(end)
  emit('update:modelValue', next)
  requestAnimationFrame(() => {
    el.selectionStart = el.selectionEnd = start + 4
  })
}

async function copyCode() {
  if (!props.modelValue) return
  try {
    await navigator.clipboard.writeText(props.modelValue)
    copied.value = true
    setTimeout(() => {
      copied.value = false
    }, 1500)
  } catch {
    // ignore clipboard failure
  }
}

function scrollToLine(line: number) {
  const el = textareaRef.value
  if (!el || !Number.isFinite(line) || line < 1) return
  const lineHeight = props.compact ? 20 : 21.5
  el.scrollTop = Math.max(0, (line - 3) * lineHeight)
  syncScroll()
  el.focus()
}

watch(
  () => props.highlightLine,
  (line) => {
    if (line && line > 0) scrollToLine(line)
  },
)

defineExpose({ scrollToLine })
</script>

<template>
  <div class="code-editor-shell" :class="{ compact, disabled }">
    <div v-if="language || modelValue" class="code-editor-bar">
      <div class="code-editor-meta mono">
        <span v-if="language" class="code-lang-tag">{{ language }}</span>
        <span>{{ actualLines }} 行</span>
        <span v-if="highlightLine" class="code-hl-pill">定位第 {{ highlightLine }} 行</span>
      </div>
      <button
        v-if="modelValue"
        type="button"
        class="code-copy-btn"
        :title="copied ? '已复制' : '复制代码'"
        @click="copyCode"
      >
        <Check v-if="copied" :size="12" />
        <Copy v-else :size="12" />
        <span>{{ copied ? '已复制' : '复制' }}</span>
      </button>
    </div>

    <div class="code-editor-body">
      <div ref="gutterRef" class="code-gutter mono" aria-hidden="true">
        <span
          v-for="n in lineCount"
          :key="n"
          class="code-line-no"
          :class="{ highlighted: highlightLine === n }"
        >
          {{ n }}
        </span>
      </div>
      <textarea
        ref="textareaRef"
        class="code-textarea mono"
        :value="modelValue"
        :rows="rows"
        :maxlength="maxlength"
        :disabled="disabled"
        :placeholder="placeholder"
        spellcheck="false"
        autocapitalize="off"
        autocomplete="off"
        @input="onInput"
        @scroll="syncScroll"
        @keydown="onKeydown"
      />
    </div>
  </div>
</template>

<style scoped>
.code-editor-shell {
  border: 1px solid var(--border-strong);
  border-radius: 12px;
  background: var(--code-bg, #fbfcfe);
  overflow: hidden;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.code-editor-shell:focus-within {
  border-color: var(--code-focus, #3b82f6);
  box-shadow: 0 0 0 3px var(--code-focus-ring, rgba(59, 130, 246, 0.14));
}
.code-editor-shell.disabled {
  opacity: 0.72;
}
.code-editor-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 5px 10px;
  background: var(--code-bar-bg, rgba(241, 245, 249, 0.88));
  border-bottom: 1px solid var(--border);
  font-size: 11.5px;
  color: var(--muted);
}
.code-editor-meta {
  display: flex;
  align-items: center;
  gap: 8px;
}
.code-lang-tag {
  padding: 1px 7px;
  border-radius: 99px;
  background: var(--surface);
  border: 1px solid var(--border);
  color: var(--ink-soft);
  font-weight: 650;
}
.code-hl-pill {
  padding: 1px 7px;
  border-radius: 99px;
  background: rgba(245, 158, 11, 0.18);
  color: #b45309;
  font-weight: 700;
}
.code-copy-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: 7px;
  font-size: 11.5px;
  color: var(--ink-soft);
  background: var(--surface);
  border: 1px solid var(--border);
}
.code-copy-btn:hover {
  background: var(--accent-soft);
  color: var(--ink);
}
.code-editor-body {
  display: grid;
  grid-template-columns: 42px minmax(0, 1fr);
  align-items: stretch;
  position: relative;
}
.code-gutter {
  padding: 10px 6px 10px 0;
  background: var(--code-gutter-bg, rgba(241, 245, 249, 0.65));
  border-right: 1px solid var(--border);
  text-align: right;
  font-size: 12.5px;
  line-height: 21.5px;
  color: var(--muted);
  user-select: none;
  overflow: hidden;
  max-height: 440px;
}
.code-editor-shell.compact .code-gutter {
  font-size: 12px;
  line-height: 20px;
  padding: 8px 6px 8px 0;
}
.code-line-no {
  display: block;
  padding-right: 4px;
  border-radius: 4px;
}
.code-line-no.highlighted {
  background: rgba(245, 158, 11, 0.25);
  color: #b45309;
  font-weight: 750;
}
.code-textarea {
  width: 100%;
  border: 0 !important;
  border-radius: 0 !important;
  box-shadow: none !important;
  background: transparent !important;
  padding: 10px 12px;
  font-size: 13px;
  line-height: 21.5px;
  color: var(--ink);
  resize: vertical;
  min-height: 110px;
  max-height: 440px;
  white-space: pre;
  overflow: auto;
  tab-size: 4;
}
.code-editor-shell.compact .code-textarea {
  font-size: 12.5px;
  line-height: 20px;
  padding: 8px 10px;
  min-height: 92px;
}
</style>

<template>
  <div class="wk-chat-skill-options" role="group" aria-label="对话技能">
    <button
      v-for="label in labels"
      :key="label"
      type="button"
      :aria-pressed="selectedLabel === label"
      :disabled="disabled"
      @click="emit('select', label)"
    >{{ label }}</button>
  </div>
</template>

<script setup lang="ts">
defineProps<{
  labels: string[]
  selectedLabel: string
  disabled: boolean
}>()

const emit = defineEmits<{ select: [label: string] }>()
</script>

<style scoped>
.wk-chat-skill-options {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px 12px;
}

.wk-chat-skill-options button {
  padding: 7px 14px;
  border: 1px solid var(--wk-border-subtle);
  border-radius: 999px;
  color: var(--wk-text-primary);
  font-size: 13px;
  line-height: 20px;
  white-space: nowrap;
  transition: background-color 150ms ease, border-color 150ms ease, color 150ms ease;
}

.wk-chat-skill-options button:hover:not(:disabled):not([aria-pressed="true"]) {
  border-color: #a8d9ff;
  background: var(--wk-bg-surface-active);
  color: #006dc2;
}

.wk-chat-skill-options button[aria-pressed="true"] {
  border-color: #0078d4;
  background: #0078d4;
  color: #fff;
}

.wk-chat-skill-options button:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}
</style>

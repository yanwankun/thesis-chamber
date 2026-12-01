<template>
  <section class="card">
    <div class="metric-label">{{ label }}</div>
    <div class="metric-value num" :class="tone">{{ display }}</div>
    <div v-if="hint || $slots.hint" class="metric-hint"><slot name="hint">{{ hint }}</slot></div>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue';

const props = defineProps<{
  label: string;
  value?: unknown;
  hint?: string;
  formatter?: (value: unknown) => string;
  tone?: 'pos' | 'neg' | '';
}>();

const display = computed(() => {
  if (props.formatter) return props.formatter(props.value);
  if (props.value === null || props.value === undefined || props.value === '') return '—';
  return String(props.value);
});
const tone = computed(() => {
  if (props.tone) return props.tone;
  if (typeof props.value === 'number' || (typeof props.value === 'string' && props.value !== '—')) {
    const parsed = Number(props.value);
    if (Number.isFinite(parsed) && parsed > 0) return 'pos';
    if (Number.isFinite(parsed) && parsed < 0) return 'neg';
  }
  return '';
});
</script>

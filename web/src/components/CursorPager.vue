<template>
  <div class="pager">
    <span>游标分页 · {{ direction === 'prev' ? '向上翻页' : '向下翻页' }}</span>
    <span class="flex">
      <el-button size="small" :disabled="!prevCursor" @click="emit('prev')">上一页</el-button>
      <el-button size="small" :disabled="!hasMore || !nextCursor" @click="emit('next')">下一页</el-button>
    </span>
  </div>
</template>

<script setup lang="ts">
defineProps<{
  prevCursor?: string | null;
  nextCursor?: string | null;
  hasMore?: boolean;
  direction?: string;
}>();

const emit = defineEmits<{ (e: 'prev'): void; (e: 'next'): void }>();
</script>

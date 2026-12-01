<template>
  <div class="pager">
    <span>共 {{ total }} 条 · 每页 {{ pageSize }} · 第 {{ pageNo }} / {{ pageCount }} 页</span>
    <span class="flex">
      <el-button size="small" :disabled="pageNo <= 1" @click="go(pageNo - 1)">上一页</el-button>
      <el-button size="small" :disabled="pageNo >= pageCount" @click="go(pageNo + 1)">下一页</el-button>
    </span>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue';

const props = withDefaults(defineProps<{
  total: number;
  pageNo: number;
  pageSize: number;
}>(), { total: 0, pageNo: 1, pageSize: 20 });

const emit = defineEmits<{ (e: 'change', pageNo: number): void }>();
const pageCount = computed(() => Math.max(1, Math.ceil(props.total / Math.max(1, props.pageSize))));
function go(page: number) {
  if (page >= 1 && page <= pageCount.value) emit('change', page);
}
</script>

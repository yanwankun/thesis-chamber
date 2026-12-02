<template>
  <div class="pager">
    <span class="pager-summary">
      共 {{ total }} 条 · 每页
      <el-select
        v-if="pageSizes.length"
        class="pager-size"
        :model-value="pageSize"
        :aria-label="'每页条数，当前 ' + pageSize"
        @change="changeSize"
      >
        <el-option
          v-for="size in pageSizes"
          :key="size"
          :value="size"
          :label="String(size)"
        />
      </el-select>
      <template v-else>{{ pageSize }}</template>
      · 第 {{ pageNo }} / {{ pageCount }} 页
    </span>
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
  pageSizes?: number[];
}>(), { total: 0, pageNo: 1, pageSize: 20, pageSizes: () => [] });

const emit = defineEmits<{
  (e: 'change', pageNo: number): void;
  (e: 'size-change', pageSize: number): void;
}>();
const pageCount = computed(() => Math.max(1, Math.ceil(props.total / Math.max(1, props.pageSize))));

function go(page: number) {
  if (page >= 1 && page <= pageCount.value) emit('change', page);
}

function changeSize(size: number | string): void {
  const nextSize = Number(size);
  if (!props.pageSizes.includes(nextSize) || nextSize === props.pageSize) return;
  emit('size-change', nextSize);
}
</script>

<style scoped>
.pager-summary {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.pager-size {
  width: 68px;
  flex: none;
}
</style>

<template>
  <!--
    二级密码不是登录口令，不能交给浏览器密码管理器。
    这里使用普通输入框 + CSS 掩码，避免触发浏览器的“更新密码”提示。
  -->
  <el-input
    :model-value="modelValue"
    type="text"
    name="secondary-secret-field"
    autocomplete="off"
    autocapitalize="off"
    autocorrect="off"
    spellcheck="false"
    :placeholder="placeholder"
    :disabled="disabled"
    :clearable="clearable"
    :class="{ masked: !visible }"
    @update:model-value="handleInput"
  >
    <template #suffix>
      <button
        type="button"
        class="visibility-toggle"
        :aria-label="visible ? '隐藏密码' : '显示密码'"
        :title="visible ? '隐藏密码' : '显示密码'"
        @click.prevent="visible = !visible"
      >
        {{ visible ? '隐藏' : '显示' }}
      </button>
    </template>
  </el-input>
</template>

<script setup lang="ts">
import { ref } from 'vue';

defineProps<{
  modelValue: string;
  placeholder?: string;
  disabled?: boolean;
  clearable?: boolean;
}>();

const emit = defineEmits<{
  (event: 'update:modelValue', value: string): void;
}>();

const visible = ref(false);

function handleInput(value: string | number): void {
  emit('update:modelValue', String(value));
}
</script>

<style scoped>
.visibility-toggle {
  border: 0;
  padding: 0;
  background: transparent;
  color: var(--el-text-color-placeholder);
  font-size: 12px;
  cursor: pointer;
  user-select: none;
}

.visibility-toggle:hover {
  color: var(--el-color-primary);
}

/* Chromium/Edge 支持该属性；移除 class 后即可短暂查看明文。 */
.masked :deep(.el-input__inner) {
  -webkit-text-security: disc;
}
</style>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="title"
    width="420px"
    @update:model-value="emit('update:modelValue', $event)"
    @closed="resetForm"
  >
    <p class="small muted mb">{{ description }}</p>
    <el-alert v-if="error" type="error" show-icon :closable="false" :title="error" class="mb" />

    <el-form label-width="110px" @keydown.enter="onFormEnter" @submit.prevent="submit">
      <template v-if="mode === 'setup'">
        <el-form-item label="新安全密码">
          <SecurePasswordInput v-model="form.newPassword" />
        </el-form-item>
        <el-form-item label="确认密码">
          <SecurePasswordInput v-model="form.confirm" />
        </el-form-item>
      </template>

      <template v-else-if="mode === 'verify'">
        <el-form-item label="安全密码">
          <SecurePasswordInput v-model="form.password" placeholder="请输入安全密码" />
        </el-form-item>
        <div class="dialog-foot-link">
          <button type="button" @click="mode = 'reset'">忘记安全密码？用登录密码重置</button>
        </div>
      </template>

      <template v-else>
        <el-alert type="info" :closable="false" class="mb"
                  title="使用登录密码验证后，可设置新的安全密码" />
        <el-form-item label="登录密码">
          <SecurePasswordInput v-model="form.loginPassword" />
        </el-form-item>
        <el-form-item label="新安全密码">
          <SecurePasswordInput v-model="form.newPassword" />
        </el-form-item>
        <el-form-item label="确认密码">
          <SecurePasswordInput v-model="form.confirm" />
        </el-form-item>
      </template>
    </el-form>

    <template #footer>
      <el-button v-if="mode === 'reset'" @click="mode = 'verify'">返回</el-button>
      <el-button v-else @click="close">取消</el-button>
      <el-button type="primary" :loading="busy" @click="submit">{{ submitText }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import SecurePasswordInput from './SecurePasswordInput.vue';
import { securityApi } from '../api/endpoints';
import { privacyStore } from '../stores/privacy';
import { errorMessage as getErrorMessage } from '../utils/format';

type DialogMode = 'setup' | 'verify' | 'reset';

const props = withDefaults(defineProps<{
  modelValue: boolean;
  initialMode?: 'setup' | 'verify';
}>(), { initialMode: 'verify' });

const emit = defineEmits<{
  (event: 'update:modelValue', value: boolean): void;
  (event: 'configured'): void;
  (event: 'entered'): void;
}>();

const mode = ref<DialogMode>(props.initialMode);
const busy = ref(false);
const error = ref('');
const form = reactive({ password: '', loginPassword: '', newPassword: '', confirm: '' });

const title = computed(() =>
  mode.value === 'setup' ? '设置安全密码' : mode.value === 'reset' ? '重置安全密码' : '进入账户私密模式'
);
const description = computed(() =>
  mode.value === 'verify'
    ? '输入安全密码后进入账户私密模式，30 分钟内有效。'
    : '安全密码为 6~32 位，与登录密码相互独立。'
);
const submitText = computed(() =>
  mode.value === 'setup' ? '保存' : mode.value === 'reset' ? '重置' : '进入'
);

watch(() => props.modelValue, open => {
  if (open) {
    mode.value = props.initialMode;
    resetForm();
  }
});

function resetForm(): void {
  form.password = '';
  form.loginPassword = '';
  form.newPassword = '';
  form.confirm = '';
  error.value = '';
  busy.value = false;
}

function close(): void {
  emit('update:modelValue', false);
}

function validateNew(): boolean {
  if (form.newPassword.length < 6 || form.newPassword.length > 32) {
    error.value = '安全密码长度须为 6~32 位';
    return false;
  }
  if (form.newPassword !== form.confirm) {
    error.value = '两次密码不一致';
    return false;
  }
  return true;
}

function onFormEnter(event: KeyboardEvent): void {
  const target = event.target as HTMLElement | null;
  if (!target || !['INPUT', 'TEXTAREA'].includes(target.tagName)) return;
  // 阻断浏览器隐式表单提交（否则页面刷新、弹窗消失、请求中断）。
  event.preventDefault();
  void submit();
}

async function submit(): Promise<void> {
  if (busy.value) return;
  error.value = '';
  if (mode.value === 'verify') {
    if (!form.password) {
      error.value = '请输入安全密码';
      return;
    }
    busy.value = true;
    try {
      await privacyStore.enter(form.password);
      emit('entered');
      close();
    } catch (e) {
      error.value = getErrorMessage(e, '验证失败');
    } finally {
      busy.value = false;
    }
    return;
  }

  if (!validateNew()) return;
  if (mode.value === 'reset' && !form.loginPassword) {
    error.value = '请输入登录密码';
    return;
  }
  busy.value = true;
  try {
    if (mode.value === 'setup') {
      await securityApi.setup({ password: form.newPassword });
      ElMessage.success('安全密码已设置，长按 2 秒可进入账户私密模式');
    } else {
      await securityApi.reset({ loginPassword: form.loginPassword, newPassword: form.newPassword });
      ElMessage.success('安全密码已重置，长按 2 秒可进入账户私密模式');
    }
    emit('configured');
    close();
  } catch (e) {
    error.value = getErrorMessage(e, mode.value === 'setup' ? '设置失败' : '重置失败');
  } finally {
    busy.value = false;
  }
}
</script>

<style scoped>
.dialog-foot-link {
  margin-top: 2px;
  text-align: right;
}
.dialog-foot-link button {
  border: 0;
  padding: 0;
  background: transparent;
  color: var(--el-color-primary);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
</style>

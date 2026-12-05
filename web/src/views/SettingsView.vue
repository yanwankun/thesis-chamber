<template>
  <div class="page settings-page">
    <header class="page-header">
      <div>
        <h1>设置</h1>
        <p>管理界面与通知偏好；账户私密模式下可管理现金账户与安全密码。</p>
      </div>
    </header>

    <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />

    <div class="tab-bar mb">
      <el-button v-if="canManageAccount" :type="activeTab === 'security' ? 'primary' : ''" @click="switchTab('security')">安全密码</el-button>
      <el-button v-if="canManageAccount" :type="activeTab === 'accounts' ? 'primary' : ''" @click="switchTab('accounts')">账户设置</el-button>
      <el-button :type="activeTab === 'general' ? 'primary' : ''" @click="switchTab('general')">通用</el-button>
    </div>


    <!-- 安全密码：仅账户私密模式可见 -->
    <section v-show="activeTab === 'security'" class="card mb">
      <div class="card-title">
        <h3>安全密码</h3>
        <span class="small muted">当前处于账户私密模式；修改需验证旧密码。</span>
      </div>
      <el-button type="primary" @click="changeVisible = true">修改安全密码</el-button>
    </section>

    <!-- 所有现金账户 -->
    <section v-show="activeTab === 'accounts'" class="card mb">
      <div class="card-title">
        <h3>现金账户</h3>
        <div class="flex">
          <span class="small muted">隐藏账户仅在账户私密模式下可见余额</span>
          <el-button size="small" @click="load">刷新</el-button>
        </div>
      </div>
      <div v-if="loading" v-loading="true" style="height: 180px"></div>
      <div v-else class="table-scroll">
        <table class="data">
          <thead>
            <tr>
              <th>币种</th><th>账户</th><th>余额</th><th>折 CNY</th>
              <th>状态</th><th>标记</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in accounts" :key="String(item.id)"
                :class="{ hiddenRow: isMasked(item) }">
              <td>{{ item.currency }}</td>
              <td>{{ item.accountName }}</td>
              <td class="num">
                <template v-if="isMasked(item)">••••••</template>
                <template v-else>{{ formatMoney(item.balance, item.currency) }}</template>
              </td>
              <td class="num">
                <template v-if="isMasked(item)">••••••</template>
                <template v-else>{{ formatMoney(item.balanceCny) }}</template>
              </td>
              <td><span class="tag" :class="String(item.status).toLowerCase()">{{ item.status }}</span></td>
              <td>
                <span v-if="item.locked" class="tag">🔒 锁定</span>
                <span v-if="item.hidden" class="tag">已隐藏</span>
              </td>
              <td>
                <el-button text size="small" @click="toggleLock(item)">
                  {{ item.locked ? '解锁' : '锁定' }}
                </el-button>
                <el-button text size="small" :disabled="!privacyMode" @click="toggleHide(item)">
                  {{ item.hidden ? '取消隐藏' : '隐藏' }}
                </el-button>
              </td>
            </tr>
            <tr v-if="!accounts.length"><td colspan="7" class="empty">暂无现金账户</td></tr>
          </tbody>
        </table>
      </div>
      <p v-if="!privacyMode" class="small muted mt8">
        隐藏账户需进入账户私密模式后才能取消隐藏或查看余额。
      </p>
    </section>


    <!-- 修改安全密码 -->
    <el-dialog v-model="changeVisible" title="修改安全密码" width="380px">
      <el-form label-width="110px">
        <el-form-item label="旧安全密码">
          <SecurePasswordInput v-model="securityForm.oldPassword" />
        </el-form-item>
        <el-form-item label="新安全密码">
          <SecurePasswordInput v-model="securityForm.newPassword" />
        </el-form-item>
        <el-form-item label="确认新密码">
          <SecurePasswordInput v-model="securityForm.confirm" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="changeVisible = false">取消</el-button>
        <el-button type="primary" :loading="securityBusy" @click="doChange">保存</el-button>
      </template>
    </el-dialog>

    <section v-show="activeTab === 'general'" class="card mb">
      <div class="card-title">
        <h3>通用</h3>
        <span class="small muted">界面与通知偏好；更多设置后续扩展。</span>
      </div>
      <el-form label-width="120px" style="max-width: 480px">
        <el-form-item label="通知开关">
          <el-switch v-model="generalForm.notifyEnabled" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="ElMessage.success('已保存')">保存</el-button>
        </el-form-item>
      </el-form>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import SecurePasswordInput from '../components/SecurePasswordInput.vue';
import { cashApi, securityApi } from '../api/endpoints';
import { privacyStore } from '../stores/privacy';
import { errorMessage as getErrorMessage, formatMoney, toRecord } from '../utils/format';

const { privacyMode } = privacyStore;
const canManageAccount = computed(() => privacyStore.ready.value && privacyMode.value);

const accounts = ref<Record<string, any>[]>([]);
const loading = ref(false);
const errorMessage = ref('');
const securityBusy = ref(false);
const changeVisible = ref(false);
const securityForm = reactive({ oldPassword: '', newPassword: '', confirm: '' });

const canToggleHide = computed(() => privacyMode.value);

const route = useRoute();
const router = useRouter();
const allowedTabs = computed(() => canManageAccount.value ? ['security', 'accounts', 'general'] : ['general']);
function resolveTab(value: unknown): string {
  const next = String(value ?? '');
  return allowedTabs.value.includes(next) ? next : 'general';
}
const activeTab = ref<string>(resolveTab(route.query.tab));
const generalForm = reactive({ fontSize: 'default', notifyEnabled: true });

watch([() => route.query.tab, privacyMode, privacyStore.ready], ([value]) => {
  const next = resolveTab(value);
  if (activeTab.value !== next) activeTab.value = next;
  if (next === 'general' && route.query.tab && route.query.tab !== 'general') {
    void router.replace({ query: { ...route.query, tab: 'general' } });
  }
});

function switchTab(next: string): void {
  activeTab.value = next;
  router.replace({ query: { ...route.query, tab: next } });
}

function isMasked(item: Record<string, any>): boolean {
  return Boolean(item.hidden) && !privacyMode.value;
}

function toArray(value: unknown): Record<string, any>[] {
  if (Array.isArray(value)) return value as Record<string, any>[];
  if (value && typeof value === 'object' && Array.isArray((value as Record<string, unknown>).items)) {
    return (value as Record<string, unknown>).items as Record<string, any>[];
  }
  return [];
}

async function load(): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    const [listResult] = await Promise.all([
      cashApi.list(),
      privacyStore.refresh()
    ]);
    accounts.value = toArray(listResult);
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '加载失败');
  } finally {
    loading.value = false;
  }
}

async function toggleLock(item: Record<string, any>): Promise<void> {
  const next = !item.locked;
  const action = next ? '锁定' : '解锁';
  try {
    await ElMessageBox.confirm(
      `确定要${action}账户 "${item.accountName}" 吗？` +
      (next ? ' 锁定后普通出账会被拒绝。' : ' 解锁后该账户恢复正常出账。'),
      action + '账户',
      { confirmButtonText: action, cancelButtonText: '取消', type: 'warning' }
    );
  } catch {
    return;
  }
  try {
    await cashApi.update(item.id, { locked: next });
    ElMessage.success(`已${action}账户`);
    await load();
  } catch (error) {
    errorMessage.value = getErrorMessage(error, `${action}失败`);
  }
}

async function toggleHide(item: Record<string, any>): Promise<void> {
  if (!canToggleHide.value) {
    ElMessage.warning('请在账户私密模式下操作');
    return;
  }
  const next = !item.hidden;
  const action = next ? '隐藏' : '取消隐藏';
  try {
    await ElMessageBox.confirm(
      `确定要${action}账户 "${item.accountName}" 吗？` +
      (next ? ' 隐藏后普通模式下余额不可见。' : ' 取消隐藏后账户余额恢复普通展示。'),
      action + '账户',
      { confirmButtonText: action, cancelButtonText: '取消', type: 'warning' }
    );
  } catch {
    return;
  }
  try {
    await cashApi.update(item.id, { hidden: next });
    ElMessage.success(`已${action}账户`);
    await load();
  } catch (error) {
    errorMessage.value = getErrorMessage(error, `${action}失败`);
  }
}

async function doChange(): Promise<void> {
  if (securityForm.newPassword.length < 6) {
    ElMessage.warning('新密码至少 6 位');
    return;
  }
  if (securityForm.newPassword !== securityForm.confirm) {
    ElMessage.warning('两次密码不一致');
    return;
  }
  securityBusy.value = true;
  try {
    await securityApi.change({
      oldPassword: securityForm.oldPassword,
      newPassword: securityForm.newPassword
    });
    ElMessage.success('安全密码已修改');
    securityForm.oldPassword = '';
    securityForm.newPassword = '';
    securityForm.confirm = '';
    changeVisible.value = false;
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '修改失败');
  } finally {
    securityBusy.value = false;
  }
}

onMounted(() => {
  void load();
});
</script>

<style scoped>
.settings-page { max-width: 1080px; }
.tab-bar { display: flex; gap: 8px; }
tr.hiddenRow td { color: var(--ink-3); background: var(--wash); }
.mt8 { margin-top: 8px; }
</style>

<template>
  <div class="app-shell">
    <aside class="sidebar">
      <div class="brand">
        <span class="brand-mark">账室</span>
        <span class="brand-sub">V1</span>
      </div>

      <el-tooltip :content="modeHint" placement="bottom" :disabled="privacyMode || privacyConfigured">
        <div
          class="mode-switch"
          :class="{ private: privacyMode }"
          role="button"
          tabindex="0"
          :aria-label="modeHint"
          @pointerdown="startHold"
          @pointerup="cancelHold"
          @pointerleave="cancelHold"
          @pointercancel="cancelHold"
          @keydown.enter.prevent="startHoldByKey"
          @keyup.enter.prevent="cancelHold"
        >
          <span class="mode-dot" aria-hidden="true"></span>
          <span class="mode-text">{{ privacyMode ? '账户私密模式' : '账户模式' }}</span>
          <span class="mode-progress" :style="{ width: holdProgress + '%' }" aria-hidden="true"></span>
        </div>
      </el-tooltip>

      <nav class="nav-groups">
        <section v-for="group in visibleGroups" :key="group.label">
          <button
            v-if="group.collapsible"
            type="button"
            class="nav-group-label collapsible"
            :aria-expanded="isGroupExpanded(group)"
            @click="toggleGroup(group)"
          >
            <span class="nav-group-marker" aria-hidden="true"></span>
            <span class="nav-group-text">{{ group.label }}</span>
            <span class="nav-group-rule" aria-hidden="true"></span>
            <span class="nav-group-caret" aria-hidden="true">{{ isGroupExpanded(group) ? '▾' : '▸' }}</span>
          </button>
          <h3 v-else class="nav-group-label">
            <span class="nav-group-marker" aria-hidden="true"></span>
            <span class="nav-group-text">{{ group.label }}</span>
            <span class="nav-group-rule" aria-hidden="true"></span>
          </h3>
          <template v-if="isGroupExpanded(group)">
            <RouterLink
              v-for="item in group.items"
              :key="item.path"
              :to="item.path"
              class="nav-item"
              :class="{ active: currentPath === item.path }"
            >
              <span>{{ item.title }}</span>
            </RouterLink>
          </template>
        </section>
      </nav>

      <div class="sidebar-footer">
        <el-button type="primary" class="record-button" @click="entryDialogVisible = true">记一笔</el-button>
        <div class="asof small muted">数据截至 {{ formatDateTime(status?.asOf) }}</div>
        <el-dropdown placement="top-start">
          <button class="user-chip">
            <span>{{ authState.user?.username }}</span>
            <span class="small muted">{{ authState.user?.role === 'ADMIN' ? '管理员' : '用户' }}</span>
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item @click="passwordDialogVisible = true">修改口令</el-dropdown-item>
              <el-dropdown-item v-if="authState.user?.role === 'ADMIN'" @click="router.push('/admin')">进入管理台</el-dropdown-item>
              <el-dropdown-item divided @click="doLogout">退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </aside>

    <div class="main">
      <header class="ticker">
        <span>数据时点 {{ formatDateTime(status?.asOf) }}</span>
        <span>对账 {{ status?.reconcileStatus ?? '—' }}</span>
        <span>取价 {{ valuation.succeeded }} 成功 / {{ valuation.failed }} 失败 / {{ valuation.pending }} 等待</span>
        <span>耗时 {{ valuation.costMs ?? '—' }} ms</span>
        <span>覆盖率 {{ coverage }}</span>
        <span>{{ status?.disclaimer ?? '研究性输出，不构成投资建议' }}</span>
      </header>
      <RouterView />
    </div>

    <LedgerEntryDialog v-model="entryDialogVisible" />
    <SecurityPasswordDialog
      v-model="securityDialogVisible"
      :initial-mode="securityDialogMode"
      @configured="onSecurityConfigured"
      @entered="onPrivacyEntered"
    />
    <el-dialog v-model="passwordDialogVisible" title="修改口令" width="420px">
      <el-alert v-if="passwordError" type="error" show-icon :closable="false" :title="passwordError" class="mb" />
      <el-form label-width="88px">
        <el-form-item label="当前口令">
          <el-input v-model="password.oldPassword" type="password" autocomplete="current-password" show-password />
        </el-form-item>
        <el-form-item label="新口令">
          <el-input v-model="password.newPassword" type="password" autocomplete="new-password" show-password />
        </el-form-item>
        <el-form-item label="确认">
          <el-input v-model="password.confirmPassword" type="password" autocomplete="new-password" show-password />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button type="primary" :loading="changingPassword" @click="doChangePassword">修改并继续</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import LedgerEntryDialog from './LedgerEntryDialog.vue';
import SecurityPasswordDialog from './SecurityPasswordDialog.vue';
import { dashboardApi } from '../api/endpoints';
import { authState, changePasswordAndLogin, logout } from '../stores/auth';
import { privacyStore } from '../stores/privacy';
import { errorMessage as getErrorMessage, formatDateTime, formatPercent, toRecord } from '../utils/format';
import { onLedgerRefreshed } from '../utils/events';

const { privacyMode, configured: privacyConfigured } = privacyStore;

const route = useRoute();
const router = useRouter();
const status = ref<Record<string, any> | null>(null);
const entryDialogVisible = ref(false);
let unsubscribeLedgerRefresh: (() => void) | null = null;
const passwordDialogVisible = ref(false);
const changingPassword = ref(false);
const passwordError = ref('');
const password = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' });
const securityDialogVisible = ref(false);
const securityDialogMode = ref<'setup' | 'verify'>('verify');
const HOLD_MS = 2000;
const holdProgress = ref(0);
let holdTimer: number | null = null;
let holdRaf: number | null = null;
let holdStartedAt = 0;

const modeHint = computed(() => {
  if (privacyMode.value) return '账户私密模式';
  // 已设置安全密码后不再暴露入口提示，仅未设置者需要知道可以长按设置。
  return privacyConfigured.value ? '账户模式' : '长按 2 秒可以设置安全密码';
});

interface NavItem {
  path: string;
  title: string;
}

interface NavGroup {
  label: string;
  items: NavItem[];
  collapsible?: boolean;
}

const expandedGroups = reactive(new Set<string>(route.path === '/settings' ? ['设置'] : []));

const settingsItems: NavItem[] = [
  { path: '/settings?tab=security', title: '安全密码' },
  { path: '/settings?tab=accounts', title: '账户设置' },
  { path: '/settings?tab=general', title: '通用' }
];
const groups = computed<NavGroup[]>(() => [
  {
    label: '账目',
    items: [
      { path: '/overview', title: '总览' },
      { path: '/assets', title: '持仓' },
      { path: '/trades', title: '流水' },
      { path: '/cash', title: '现金' }
    ]
  },
  {
    label: '分析',
    items: [
      { path: '/analysis', title: '分析' },
      { path: '/returns', title: '收益明细' },
      { path: '/market', title: '标的行情' }
    ]
  },
  {
    label: '我的',
    items: [
      { path: '/catalog', title: '资产目录' },
      { path: '/favorites', title: '我的收藏' }
    ]
  },
  {
    label: '设置',
    collapsible: true,
    items: privacyStore.ready.value && privacyMode.value
      ? settingsItems
      : settingsItems.filter(item => item.path.endsWith('tab=general'))
  }
]);
const adminGroups: NavGroup[] = [
  {
    label: '账号',
    items: [
      { path: '/admin', title: '用户' },
      { path: '/admin?tab=audit', title: '审计日志' }
    ]
  },
  {
    label: '配置',
    items: [
      { path: '/admin?tab=currencies', title: '现金 · 币种' },
      { path: '/admin?tab=datasources', title: '行情源' },
      { path: '/admin?tab=valuation', title: '调度' },
      { path: '/admin?tab=alerts', title: '告警' },
      { path: '/admin?tab=dictionary', title: '基础字典' },
      { path: '/admin?tab=registration', title: '注册策略' }
    ]
  }
];
const visibleGroups = computed(() => authState.user?.role === 'ADMIN' ? adminGroups : groups.value);

function isGroupExpanded(group: NavGroup): boolean {
  return !group.collapsible || expandedGroups.has(group.label);
}

function toggleGroup(group: NavGroup): void {
  if (!group.collapsible) return;
  if (expandedGroups.has(group.label)) {
    expandedGroups.delete(group.label);
  } else {
    expandedGroups.add(group.label);
  }
}
// K 线是详情页；按来源路由高亮入口菜单，避免从资产目录进入后侧边栏失去选中态。
const currentPath = computed(() => {
  if (route.name === 'market') {
    const source = String(route.query.source ?? '');
    return ['/overview', '/assets', '/returns', '/catalog', '/favorites'].includes(`/${source}`)
      ? `/${source}`
      : '/market';
  }
  return route.fullPath;
});

const valuation = computed(() => {
  const raw = toRecord(status.value?.valuation);
  return {
    succeeded: raw.succeeded ?? 0,
    failed: raw.failed ?? 0,
    pending: raw.pending ?? 0,
    costMs: raw.costMs,
    coverage: raw.coverage ?? {}
  };
});
const coverage = computed(() => formatPercent(toRecord(valuation.value.coverage).rate));

async function loadStatus(): Promise<void> {
  try {
    status.value = await dashboardApi.summary();
  } catch {
    status.value = null;
  }
}

async function doLogout(): Promise<void> {
  privacyStore.exit();
  await logout();
  await router.push('/auth?mode=login');
}

function tickHold(): void {
  if (holdTimer === null) return;
  holdProgress.value = Math.min(100, ((Date.now() - holdStartedAt) / HOLD_MS) * 100);
  holdRaf = window.requestAnimationFrame(tickHold);
}

function cancelHold(): void {
  if (holdTimer !== null) {
    window.clearTimeout(holdTimer);
    holdTimer = null;
  }
  if (holdRaf !== null) {
    window.cancelAnimationFrame(holdRaf);
    holdRaf = null;
  }
  holdProgress.value = 0;
}

function startHold(): void {
  if (!privacyStore.ready.value || holdTimer !== null) return;
  holdStartedAt = Date.now();
  holdTimer = window.setTimeout(() => {
    const exiting = privacyMode.value;
    cancelHold();
    if (exiting) {
      onExitPrivacy();
    } else {
      securityDialogMode.value = privacyConfigured.value ? 'verify' : 'setup';
      securityDialogVisible.value = true;
    }
  }, HOLD_MS);
  tickHold();
}

function startHoldByKey(event: KeyboardEvent): void {
  if (event.repeat) return;
  startHold();
}

function onExitPrivacy(): void {
  cancelHold();
  privacyStore.exit();
  ElMessage.success('已退出账户私密模式');
}

async function onSecurityConfigured(): Promise<void> {
  await privacyStore.refresh();
}

function onPrivacyEntered(): void {
  ElMessage.success('已进入账户私密模式，30 分钟内有效');
}

async function doChangePassword(): Promise<void> {
  if (!authState.user) return;
  if (password.newPassword.length < 8) {
    passwordError.value = '新口令至少 8 位';
    return;
  }
  if (password.newPassword !== password.confirmPassword) {
    passwordError.value = '两次新口令不一致';
    return;
  }
  changingPassword.value = true;
  passwordError.value = '';
  try {
    await changePasswordAndLogin(authState.user.username, password.oldPassword, password.newPassword);
    ElMessage.success('口令已修改，已换取新会话');
    passwordDialogVisible.value = false;
  } catch (error) {
    passwordError.value = getErrorMessage(error, '修改失败');
  } finally {
    password.oldPassword = '';
    password.newPassword = '';
    password.confirmPassword = '';
    changingPassword.value = false;
  }
}

// 账户模式下受保护 tab 不可见：深链接或超时降级后立即回落到「通用」。
watch([privacyMode, privacyStore.ready, () => route.query.tab], () => {
  if (!privacyStore.ready.value || privacyMode.value) return;
  if (route.path === '/settings' && ['security', 'accounts'].includes(String(route.query.tab))) {
    void router.replace({ path: '/settings', query: { ...route.query, tab: 'general' } });
  }
});

function shortcut(event: KeyboardEvent): void {
  const target = event.target as HTMLElement | null;
  const editing = target && ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName);
  if (!editing && event.key.toLowerCase() === 'n') entryDialogVisible.value = true;
}

onMounted(() => {
  unsubscribeLedgerRefresh = onLedgerRefreshed(() => {
    void loadStatus();
  });
  void loadStatus();
  void privacyStore.refresh();
  window.addEventListener('keydown', shortcut);
});
onBeforeUnmount(() => {
  cancelHold();
  unsubscribeLedgerRefresh?.();
  window.removeEventListener('keydown', shortcut);
});
</script>

<style scoped>
.app-shell {
  display: grid;
  grid-template-columns: 264px minmax(0, 1fr);
  height: 100vh;
  height: 100dvh;
  overflow: hidden;
}
.sidebar {
  background: var(--sheet);
  border-right: 1px solid var(--rule);
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 22px 18px;
  overflow: hidden;
}
.brand {
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding: 0 10px 22px;
}
.brand-mark {
  font-size: 26px;
  font-weight: 600;
  letter-spacing: 0.14em;
}
.brand-sub {
  color: var(--ink-3);
  font-size: 12px;
  font-weight: 500;
}
.mode-switch {
  position: relative;
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 4px 12px;
  padding: 8px 10px;
  border: 1px solid var(--rule);
  border-radius: 8px;
  background: transparent;
  cursor: pointer;
  user-select: none;
  touch-action: manipulation;
  transition: border-color 0.16s ease, background-color 0.16s ease;
}
.mode-switch:hover {
  border-color: var(--ink-3);
  background: var(--wash);
}
.mode-switch.private {
  border-color: var(--ink-3);
  background: var(--sheet);
}
.mode-dot {
  flex: 0 0 7px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--ink-3);
}
.mode-switch.private .mode-dot {
  background: var(--up);
}
.mode-text {
  flex: 1;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-2);
  white-space: nowrap;
}
.mode-switch.private .mode-text {
  color: var(--ink);
}
.mode-progress {
  position: absolute;
  left: 0;
  bottom: 0;
  height: 2px;
  border-radius: 0 0 8px 8px;
  background: var(--ink-3);
  pointer-events: none;
}
.mode-switch.private .mode-progress {
  background: var(--up);
}
.nav-groups {
  flex: 1;
  overflow-y: auto;
  padding-right: 2px;
}
.nav-group-label {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  padding: 20px 10px 10px;
  color: var(--ink-2);
  font-size: 13px;
  font-weight: 650;
  letter-spacing: 0.14em;
  cursor: default;
  user-select: none;
}
button.nav-group-label {
  width: 100%;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
}

button.nav-group-label:hover {
  color: var(--ink);
}

.nav-group-caret {
  color: var(--ink-3);
  font-size: 12px;
}

.nav-group-marker {
  flex: 0 0 4px;
  width: 4px;
  height: 15px;
  border-radius: 2px;
  background: var(--ink-3);
}
.nav-group-rule {
  flex: 1;
  height: 1px;
  background: var(--rule);
}
.nav-item {
  position: relative;
  display: flex;
  align-items: center;
  min-height: 42px;
  padding: 10px 12px;
  border-radius: 8px;
  color: var(--ink);
  font-size: 15px;
  font-weight: 500;
  line-height: 1.35;
  transition: background-color 0.16s ease, color 0.16s ease;
}
.nav-item:hover {
  background: var(--wash);
  color: var(--ink);
}
.nav-item.active {
  background: var(--ink);
  color: #fff;
  box-shadow: 0 4px 12px rgba(27, 30, 28, 0.16);
}
.sidebar-footer {
  display: grid;
  gap: 12px;
  padding-top: 16px;
  border-top: 1px solid var(--rule);
}
.record-button {
  width: 100%;
  --el-button-size: 40px;
  font-size: 15px;
}
.asof {
  padding: 0 2px;
}
.user-chip {
  width: 100%;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  border: 1px solid var(--rule-2);
  background: #fff;
  padding: 10px 12px;
  border-radius: 8px;
  cursor: pointer;
  font: inherit;
  font-size: 14px;
  transition: border-color 0.16s ease, background-color 0.16s ease;
}
.user-chip:hover {
  border-color: var(--ink-3);
  background: var(--wash);
}
.main {
  min-width: 0;
  overflow-y: auto;
}
.ticker {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  gap: 18px;
  overflow-x: auto;
  padding: 8px 20px;
  background: var(--sheet);
  border-bottom: 1px solid var(--rule);
  color: var(--ink-2);
  font-size: 12px;
  white-space: nowrap;
}
@media (max-width: 860px) {
  .app-shell {
    grid-template-columns: minmax(0, 1fr);
    height: auto;
    overflow: visible;
  }
  .main {
    height: auto;
    overflow: visible;
  }
  .sidebar {
    width: 100%;
    overflow: hidden;
    border-right: 0;
    border-bottom: 1px solid var(--rule);
    padding: 16px 14px;
  }
  .brand {
    padding-bottom: 16px;
  }
  .mode-switch {
    margin: 0 0 12px;
    display: inline-flex;
  }
  .nav-groups {
    display: flex;
    min-width: 0;
    overflow-x: auto;
  }
  .nav-groups section {
    display: flex;
    gap: 6px;
  }
  .nav-group-label {
    align-self: center;
    gap: 6px;
    padding: 0 6px;
  }
  .nav-group-rule {
    display: none;
  }
  .nav-item {
    white-space: nowrap;
    min-height: 38px;
  }
  .sidebar-footer {
    display: none;
  }
}
</style>

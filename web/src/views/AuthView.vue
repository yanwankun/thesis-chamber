<template>
  <main class="auth">
    <section class="auth-brand">
      <div class="brand">
        <span class="brand-mark">账室</span>
        <span class="brand-sub">INVESTMENT LEDGER V1</span>
      </div>
      <dl class="ledger-facts">
        <div><dt>记录</dt><dd>买卖、出入金逐笔留痕，修订与红冲可追溯</dd></div>
        <div><dt>估值</dt><dd>下一小时数据定型即算该小时收益；非 24h 收盘后口径</dd></div>
        <div><dt>对账</dt><dd>账实核对与仓位校准两条路径各算一次，结果必须相等</dd></div>
      </dl>
      <p class="disclaimer">个人自用，不接实盘、不自动下单。研究性输出，不构成投资建议。</p>
    </section>

    <section class="auth-form">
      <div class="auth-form-inner">
        <h1>{{ title }}</h1>
        <p class="lead">{{ lead }}</p>

        <el-alert v-if="feedback" :type="feedbackType" show-icon :closable="false" :title="feedback" class="mb" />

        <el-form v-if="mode === 'login'" label-position="top" @submit.prevent="doLogin">
          <el-form-item label="用户名">
            <el-input v-model="loginForm.username" autocomplete="username" autofocus />
          </el-form-item>
          <el-form-item label="口令">
            <el-input v-model="loginForm.password" type="password" autocomplete="current-password" show-password />
          </el-form-item>
          <el-button class="submit" type="primary" native-type="submit" :loading="loading">登录</el-button>
          <div class="auth-links">
            <RouterLink to="/auth?mode=register">注册账号</RouterLink>
          </div>
        </el-form>

        <el-form v-else-if="mode === 'register'" label-position="top" @submit.prevent="doRegister">
          <el-form-item label="用户名">
            <el-input v-model="registerForm.username" autocomplete="username" />
          </el-form-item>
          <el-form-item label="口令">
            <el-input v-model="registerForm.password" type="password" autocomplete="new-password" show-password />
          </el-form-item>
          <el-form-item label="确认口令">
            <el-input v-model="registerForm.confirmPassword" type="password" autocomplete="new-password" show-password />
          </el-form-item>
          <el-button class="submit" type="primary" native-type="submit" :loading="loading">提交注册</el-button>
          <div class="auth-links"><RouterLink to="/auth?mode=login">返回登录</RouterLink></div>
        </el-form>

        <el-form v-else-if="mode === 'bootstrap'" label-position="top" @submit.prevent="doBootstrap">
          <el-form-item label="管理员用户名">
            <el-input v-model="bootstrapForm.username" autocomplete="username" />
          </el-form-item>
          <el-form-item label="口令">
            <el-input v-model="bootstrapForm.password" type="password" autocomplete="new-password" show-password />
          </el-form-item>
          <el-button class="submit" type="primary" native-type="submit" :loading="loading">创建管理员</el-button>
          <div class="auth-links"><RouterLink to="/auth?mode=login">返回登录</RouterLink></div>
        </el-form>

        <el-form v-else label-position="top" @submit.prevent="doChangePassword">
          <el-form-item label="用户名">
            <el-input v-model="passwordForm.username" disabled />
          </el-form-item>
          <el-form-item label="当前口令">
            <el-input v-model="passwordForm.oldPassword" type="password" autocomplete="current-password" show-password />
          </el-form-item>
          <el-form-item label="新口令">
            <el-input v-model="passwordForm.newPassword" type="password" autocomplete="new-password" show-password />
          </el-form-item>
          <el-form-item label="确认新口令">
            <el-input v-model="passwordForm.confirmPassword" type="password" autocomplete="new-password" show-password />
          </el-form-item>
          <el-button class="submit" type="primary" native-type="submit" :loading="loading">修改并继续</el-button>
          <div class="auth-links"><RouterLink to="/auth?mode=login">返回登录</RouterLink></div>
        </el-form>
      </div>
    </section>
  </main>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import { authApi } from '../api/auth';
import { authState, changePasswordAndLogin, homeRouteForRole, login } from '../stores/auth';
import { errorMessage as getErrorMessage } from '../utils/format';

const route = useRoute();
const router = useRouter();
const mode = computed(() => String(route.query.mode ?? 'login'));
const loading = ref(false);
const feedback = ref('');
const feedbackType = ref<'success' | 'error' | 'warning' | 'info'>('info');
const bootstrapRequired = ref(false);

const loginForm = reactive({ username: '', password: '' });
const registerForm = reactive({ username: '', password: '', confirmPassword: '' });
const bootstrapForm = reactive({ username: '', password: '' });
const passwordForm = reactive({ username: '', oldPassword: '', newPassword: '', confirmPassword: '' });

const title = computed(() => ({
  login: '登录账室',
  register: '注册账号',
  bootstrap: '注册管理员',
  password: '首次登录修改口令'
})[mode.value] ?? '登录账室');
const lead = computed(() => ({
  login: '输入账号口令后进入对应角色页面。',
  register: '提交后进入待审批状态，管理员审批通过后才能登录。',
  bootstrap: '系统当前没有管理员，创建首位管理员后即可进入系统。',
  password: '首登必须修改初始口令；修改成功后会自动换取新会话。'
})[mode.value] ?? '输入账号口令。');

watch(mode, value => {
  feedback.value = '';
  if (value === 'password' && authState.user) {
    passwordForm.username = authState.user.username;
  }
});

watch(() => authState.user, user => {
  if (mode.value === 'password' && user) passwordForm.username = user.username;
}, { immediate: true });

onMounted(async () => {
  if (route.query.reason === 'session_expired') {
    feedback.value = '会话已失效，请重新登录';
    feedbackType.value = 'warning';
  }
  try {
    const status = await authApi.bootstrapStatus();
    bootstrapRequired.value = status.bootstrapRequired;
    if (status.bootstrapRequired && !authState.token && mode.value !== 'bootstrap') {
      await router.replace({ path: '/auth', query: { mode: 'bootstrap' } });
    } else if (!status.bootstrapRequired && mode.value === 'bootstrap') {
      await router.replace({ path: '/auth', query: { mode: 'login' } });
    }
  } catch (error) {
    feedback.value = getErrorMessage(error, '无法读取部署状态');
    feedbackType.value = 'error';
  }
});

function showFeedback(message: string, type: typeof feedbackType.value = 'info') {
  feedback.value = message;
  feedbackType.value = type;
}

function targetRoute(): string {
  const redirect = route.query.redirect;
  return typeof redirect === 'string' && redirect.startsWith('/') ? redirect : homeRouteForRole(authState.user?.role);
}

async function doLogin(): Promise<void> {
  if (!loginForm.username.trim() || !loginForm.password) {
    showFeedback('请输入用户名和口令', 'warning');
    return;
  }
  loading.value = true;
  feedback.value = '';
  try {
    const result = await login(loginForm.username.trim(), loginForm.password);
    if (result.user.status !== 'ACTIVE') {
      showFeedback('账号待审批或不可用', 'warning');
      return;
    }
    if (result.user.mustChangePwd) {
      passwordForm.username = result.user.username;
      passwordForm.oldPassword = loginForm.password;
      passwordForm.newPassword = '';
      passwordForm.confirmPassword = '';
      await router.replace({ path: '/auth', query: { mode: 'password', redirect: targetRoute() } });
      showFeedback('首次登录请修改口令', 'warning');
      return;
    }
    await router.push(targetRoute());
  } catch (error) {
    showFeedback(getErrorMessage(error, '登录失败'), 'error');
  } finally {
    loginForm.password = '';
    loading.value = false;
  }
}

async function doRegister(): Promise<void> {
  const username = registerForm.username.trim();
  if (!/^[a-zA-Z][a-zA-Z0-9_]{2,63}$/.test(username)) {
    showFeedback('用户名须为 3-64 位字母/数字/下划线，且以字母开头', 'warning');
    return;
  }
  if (registerForm.password.length < 8) {
    showFeedback('口令至少 8 位', 'warning');
    return;
  }
  if (registerForm.password !== registerForm.confirmPassword) {
    showFeedback('两次口令不一致', 'warning');
    return;
  }
  loading.value = true;
  feedback.value = '';
  try {
    await authApi.register({ username, password: registerForm.password });
    showFeedback('注册已提交：账号为待审批状态，审批前登录会返回 2001 / HTTP 403', 'success');
    loginForm.username = username;
    registerForm.password = '';
    registerForm.confirmPassword = '';
  } catch (error) {
    showFeedback(getErrorMessage(error, '注册失败'), 'error');
  } finally {
    loading.value = false;
  }
}

async function doBootstrap(): Promise<void> {
  const username = bootstrapForm.username.trim();
  if (!/^[a-zA-Z][a-zA-Z0-9_]{2,63}$/.test(username)) {
    showFeedback('用户名须为 3-64 位字母/数字/下划线，且以字母开头', 'warning');
    return;
  }
  if (bootstrapForm.password.length < 8) {
    showFeedback('口令至少 8 位', 'warning');
    return;
  }
  loading.value = true;
  feedback.value = '';
  try {
    const result = await authApi.bootstrapAdmin({
      username,
      password: bootstrapForm.password
    });
    showFeedback('管理员创建成功，请使用新账号登录', 'success');
    bootstrapRequired.value = false;
    loginForm.username = username;
    await router.replace({ path: '/auth', query: { mode: 'login' } });
  } catch (error) {
    showFeedback(getErrorMessage(error, '初始化失败'), 'error');
  } finally {
    bootstrapForm.password = '';
    loading.value = false;
  }
}

async function doChangePassword(): Promise<void> {
  if (passwordForm.newPassword.length < 8) {
    showFeedback('新口令至少 8 位', 'warning');
    return;
  }
  if (passwordForm.newPassword !== passwordForm.confirmPassword) {
    showFeedback('两次新口令不一致', 'warning');
    return;
  }
  loading.value = true;
  feedback.value = '';
  try {
    const result = await changePasswordAndLogin(
      passwordForm.username,
      passwordForm.oldPassword,
      passwordForm.newPassword
    );
    ElMessage.success('口令已修改，已换取新会话');
    await router.push(targetRoute() || homeRouteForRole(result.user.role));
  } catch (error) {
    showFeedback(getErrorMessage(error, '修改失败'), 'error');
  } finally {
    passwordForm.oldPassword = '';
    passwordForm.newPassword = '';
    passwordForm.confirmPassword = '';
    loading.value = false;
  }
}
</script>

<style scoped>
.auth {
  min-height: 100vh;
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
}
.auth-brand {
  background: var(--wash);
  border-right: 1px solid var(--rule);
  padding: 56px 48px;
  display: flex;
  flex-direction: column;
}
.brand { display: flex; align-items: baseline; gap: 12px; }
.brand-mark { font-size: 34px; font-weight: 600; letter-spacing: 0.16em; }
.brand-sub { font-size: 12px; color: var(--ink-3); letter-spacing: 0.08em; }
.ledger-facts { margin: auto 0 0; max-width: 430px; }
.ledger-facts div { display: flex; gap: 12px; padding: 10px 0; border-top: 1px solid var(--rule-2); }
.ledger-facts dt { width: 3em; flex: none; color: var(--ink-3); font-size: 12px; }
.ledger-facts dd { margin: 0; color: var(--ink-2); }
.auth-form { background: var(--sheet); display: grid; place-items: center; padding: 48px; }
.auth-form-inner { width: 100%; max-width: 360px; }
.auth-form-inner .lead { margin: 6px 0 28px; color: var(--ink-3); }
.submit { width: 100%; margin-top: 4px; }
.auth-links { display: flex; gap: 14px; justify-content: center; margin-top: 16px; color: var(--ink-3); }
@media (max-width: 860px) {
  .auth { grid-template-columns: 1fr; }
  .auth-brand { padding: 32px 24px; border-right: 0; border-bottom: 1px solid var(--rule); }
  .auth-form { padding: 32px 20px; }
}
</style>

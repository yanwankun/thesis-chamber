import { createApp } from 'vue';
import ElementPlus from 'element-plus';
import zhCn from 'element-plus/es/locale/lang/zh-cn';
import 'element-plus/dist/index.css';
import './styles/global.css';
import App from './App.vue';
import router from './router';
import { hoverDismiss } from './directives/hoverDismiss';
import { clearSession } from './stores/auth';

const app = createApp(App);
app.use(ElementPlus, { locale: zhCn });
app.use(router);
app.directive('hover-dismiss', hoverDismiss);

window.addEventListener('chamber:session-expired', () => {
  clearSession();
  if (router.currentRoute.value.path !== '/auth') {
    void router.push({ path: '/auth', query: { mode: 'login', reason: 'session_expired' } });
  }
});

app.mount('#app');

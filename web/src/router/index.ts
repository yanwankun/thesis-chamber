import { createRouter, createWebHistory, type RouteLocationNormalized, type RouteLocationRaw } from 'vue-router';
import { authState, homeRouteForRole } from '../stores/auth';

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/auth',
      name: 'auth',
      component: () => import('../views/AuthView.vue'),
      meta: { title: '认证入口', public: true }
    },
    {
      path: '/',
      component: () => import('../components/AppLayout.vue'),
      children: [
        { path: '', redirect: '/overview' },
        {
          path: 'overview',
          name: 'overview',
          component: () => import('../views/OverviewView.vue'),
          meta: { title: '总览', roles: ['USER'] }
        },
        {
          path: 'analysis',
          name: 'analysis',
          component: () => import('../views/AnalysisView.vue'),
          meta: { title: '分析', roles: ['USER'] }
        },
        {
          path: 'assets',
          name: 'assets',
          component: () => import('../views/AssetsView.vue'),
          meta: { title: '持仓', roles: ['USER'] }
        },
        {
          path: 'assets/:assetId',
          name: 'asset-detail',
          component: () => import('../views/AssetsView.vue'),
          meta: { title: '持仓详情', roles: ['USER'] }
        },
        {
          path: 'catalog',
          name: 'catalog',
          component: () => import('../views/CatalogView.vue'),
          meta: { title: '资产目录', roles: ['USER'] }
        },
        {
          path: 'returns',
          name: 'returns',
          component: () => import('../views/ReturnsView.vue'),
          meta: { title: '收益明细', roles: ['USER'] }
        },
        {
          path: 'trades',
          name: 'trades',
          component: () => import('../views/TradesView.vue'),
          meta: { title: '流水', roles: ['USER'] }
        },
        {
          path: 'cash',
          name: 'cash',
          component: () => import('../views/CashView.vue'),
          meta: { title: '现金', roles: ['USER'] }
        },
        {
          path: 'settings',
          name: 'settings',
          component: () => import('../views/SettingsView.vue'),
          meta: { title: '设置', roles: ['USER'] }
        },
        {
          path: 'favorites',
          name: 'favorites',
          component: () => import('../views/FavoritesView.vue'),
          meta: { title: '我的收藏', roles: ['USER'] }
        },
        {
          path: 'admin',
          name: 'admin',
          component: () => import('../views/AdminView.vue'),
          meta: { title: '管理台', roles: ['ADMIN'] }
        },
        {
          path: 'market/:assetId?',
          name: 'market',
          component: () => import('../views/MarketView.vue'),
          meta: { title: '标的行情', roles: ['USER'] }
        }
      ]
    },
    { path: '/:pathMatch(.*)*', redirect: '/overview' }
  ]
});

function authRedirect(target: RouteLocationNormalized, mode: string): RouteLocationRaw {
  return {
    path: '/auth',
    query: {
      mode,
      redirect: target.fullPath === '/auth' ? undefined : target.fullPath
    }
  };
}

router.beforeEach(to => {
  const isAuthenticated = Boolean(authState.token);
  const mustChangePwd = Boolean(authState.user?.mustChangePwd);

  if (to.meta.public) {
    if (!isAuthenticated && to.query.mode === 'password') {
      return authRedirect(to, 'login');
    }
    if (isAuthenticated && mustChangePwd && to.query.mode !== 'password') {
      return authRedirect(to, 'password');
    }
    if (isAuthenticated && !mustChangePwd && to.query.mode !== 'password') {
      return homeRouteForRole(authState.user?.role);
    }
    return true;
  }

  if (!isAuthenticated) return authRedirect(to, 'login');
  if (mustChangePwd) return authRedirect(to, 'password');

  const allowedRoles = (to.meta.roles as string[] | undefined) ?? ['USER', 'ADMIN'];
  const role = authState.user?.role;
  if (!role || !allowedRoles.includes(role)) {
    return homeRouteForRole(role);
  }
  return true;
});

router.afterEach(to => {
  document.title = to.meta.title ? '账室 · ' + String(to.meta.title) : '账室';
});

export default router;

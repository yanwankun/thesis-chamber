import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';

const webRoot = path.resolve(process.cwd(), 'web');
const read = relative => fs.readFileSync(path.join(webRoot, relative), 'utf8');
const exists = relative => fs.existsSync(path.join(webRoot, relative));

const router = read('src/router/index.ts');
const client = read('src/api/client.ts');
const endpoints = read('src/api/endpoints.ts');
const authEndpoints = read('src/api/auth.ts');
const format = read('src/utils/format.ts');

const pages = [
  { path: 'overview', file: 'src/views/OverviewView.vue', role: 'USER', api: 'dashboardApi', markers: ['errorMessage', 'loading', 'range', 'granularity', 'formatMoney', '暂无持仓'] },
  { path: 'assets', file: 'src/views/AssetsView.vue', role: 'USER', api: 'assetApi', markers: ['errorMessage', 'loading', 'Pager', 'formatMoney', 'formatQty', '暂无持仓数据'] },
  { path: 'catalog', file: 'src/views/CatalogView.vue', role: 'USER', api: 'assetApi', markers: ['errorMessage', 'loading', 'Pager', 'empty', 'q'] },
  { path: 'returns', file: 'src/views/ReturnsView.vue', role: 'USER', api: 'dashboardApi', markers: ['errorMessage', 'Pager', 'formatMoney', 'granularity', '暂无收益数据'] },
  { path: 'trades', file: 'src/views/TradesView.vue', role: 'USER', api: 'ledgerApi', markers: ['errorMessage', 'CursorPager', 'formatMoney', 'formatQty', 'hasMore', '暂无流水'] },
  { path: 'cash', file: 'src/views/CashView.vue', role: 'USER', api: 'cashApi', markers: ['errorMessage', 'dailyFlow', 'formatMoney', 'empty'] },
  { path: 'favorites', file: 'src/views/FavoritesView.vue', role: 'USER', api: 'personalApi', markers: ['errorMessage', 'loading', 'empty', 'favorites'] },
  { path: 'admin', file: 'src/views/AdminView.vue', role: 'ADMIN', api: 'adminApi', markers: ['errorMessage', 'Pager', 'auditLogs', 'valuationStatus', 'alerts', 'currencies'] },
  { path: 'market/:assetId', file: 'src/views/MarketView.vue', role: 'USER', api: 'marketApi', markers: ['errorMessage', 'CandlestickChart', 'orderBook', 'kline'] }
];

for (const page of pages) {
  assert.ok(exists(page.file), `missing view: ${page.file}`);
  assert.match(router, new RegExp(`path:\\s*'${page.path.replace('/', '\\/')}'`), `missing route: ${page.path}`);
  assert.match(router, new RegExp(`import\\([^)]*${path.basename(page.file)}[^)]*\\)`), `route does not load ${page.file}`);
  assert.match(router, new RegExp(`roles:\\s*\\[${page.role === 'ADMIN' ? "'ADMIN'" : "'USER'"}`), `wrong role for ${page.path}`);

  const source = read(page.file);
  for (const marker of page.markers) {
    assert.ok(source.includes(marker), `${page.file} missing marker: ${marker}`);
  }
  assert.match(source, /from\s+'\.\.\/api\/endpoints'/, `${page.file} must call application APIs`);
  assert.match(source, new RegExp(`\\b${page.api}\\b`), `${page.file} expected ${page.api}`);
}

const auth = read('src/views/AuthView.vue');
for (const marker of ['mode === \'login\'', 'mode === \'register\'', 'doChangePassword',
  'bootstrapRequired', 'bootstrapAdmin']) {
  assert.ok(auth.includes(marker), `AuthView.vue missing marker: ${marker}`);
}

assert.match(router, /mustChangePwd/);
assert.match(router, /authRedirect\(to,\s*'password'\)/);
assert.match(client, /isSessionError/);
assert.match(client, /chamber:session-expired/);
assert.match(client, /REQUEST_TIMEOUT_MS/);
assert.match(format, /const MISSING = '—'/);
assert.match(format, /Number\.isFinite\(parsed\)/);
assert.match(format, /minimumFractionDigits:\s*digits/);
assert.match(format, /maximumFractionDigits:\s*digits/);
assert.match(format, /formatMoney\(/);
assert.match(format, /formatQty\(/);

for (const method of ['login', 'register', 'logout', 'me', 'changePassword']) {
  assert.ok(authEndpoints.includes(method), `auth.ts missing API: ${method}`);
}
for (const endpointPath of [
  '/assets', '/catalog', '/cash-accounts', '/ledger/entries', '/trades', '/cash-flows',
  '/ledger/calibrate', '/ledger/precheck', '/market/kline', '/market/orderbook',
  '/favorites', '/watch-items', '/admin/users', '/admin/audit-logs',
  '/admin/valuation/status', '/admin/alerts', '/admin/fx-currencies'
]) {
  assert.ok(endpoints.includes(`'${endpointPath}'`), `endpoints.ts missing API path: ${endpointPath}`);
}

const sourceFiles = [];
const walk = dir => {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walk(full);
    else if (/\.(vue|ts)$/.test(entry.name)) sourceFiles.push(full);
  }
};
walk(path.join(webRoot, 'src'));
for (const file of sourceFiles) {
  const source = fs.readFileSync(file, 'utf8');
  if (file.endsWith('client.ts')) continue;
  assert.doesNotMatch(source, /localStorage\s*\.\s*(?:get|set|remove)Item/,
    `business data must not use localStorage: ${path.relative(webRoot, file)}`);
  assert.doesNotMatch(source, /\b(?:mock|fake)Data\b/, `mock data found: ${path.relative(webRoot, file)}`);
}

const packageJson = JSON.parse(read('package.json'));
assert.equal(packageJson.scripts.build, 'vue-tsc --noEmit && vite build');
console.log('web contract check passed: 9 routes, auth/session guard, API calls, empty/error/pagination markers, 2-digit formatting, no business localStorage/mock data.');

<template>
  <div class="page">
    <header class="page-header">
      <div class="asset-heading">
        <h1>标的行情</h1>
        <el-select v-hover-dismiss
          v-model="selectedAssetId"
          class="asset-switcher"
          size="large"
          filterable
          placeholder="切换标的"
          @change="switchSelectedAsset"
        >
          <el-option-group
            v-for="group in assetOptionGroups"
            :key="group.label"
            :label="group.label"
          >
            <el-option
              v-for="item in group.items"
              :key="String(item.id)"
              :label="assetOptionLabel(item)"
              :value="Number(item.id)"
            />
          </el-option-group>
        </el-select>
        <p>
          {{ asset.symbol }} · {{ asset.name ?? '—' }}（{{ asset.currency }}）
          <span v-if="headerPriceText" class="header-price">{{ headerPriceText }}</span>
          <span
            v-if="asset.changeRate != null"
            class="daily-change"
            :class="changeClass(asset.changeRate)"
            :title="changeTitle(asset)"
          >{{ changeText(asset.changeRate) }}</span>
          <span
            v-if="liveQuote"
            class="session-tag"
            :class="liveQuote.sessionOpen ? 'price-open' : 'price-closed'"
            :title="String(liveQuote.sessionLabel ?? '')"
          >{{ liveQuote.sessionOpen ? '交易中' : '休市' }}</span>
        </p>
      </div>
      <div class="flex">
        <el-button @click="goBack">返回{{ sourceText }}</el-button>
        <el-button @click="refresh">刷新</el-button>
      </div>
    </header>

    <section class="card mb">
      <div class="card-title">
        <h3>K 线</h3>
        <div class="flex">
          <el-radio-group v-model="interval" size="small" @change="loadKline">
            <el-radio-button value="1H">1H</el-radio-button>
            <el-radio-button value="4H">4H</el-radio-button>
            <el-radio-button value="1D">1D</el-radio-button>
            <el-radio-button value="1M">1M</el-radio-button>
            <el-radio-button value="1Y">1Y</el-radio-button>
          </el-radio-group>
          <el-radio-group v-model="displayMode" size="small">
            <el-radio-button value="CANDLE">蜡烛</el-radio-button>
            <el-radio-button value="CLOSE">收盘价</el-radio-button>
            <el-radio-button value="VALUATION">估值</el-radio-button>
          </el-radio-group>
        </div>
      </div>
      <CandlestickChart
        v-if="displayMode === 'CANDLE'"
        :points="displayBars"
        :interval="interval"
        @bar="openOperation"
      />
      <LineChart
          v-else
          :points="displayMode === 'CLOSE' ? displayBars : valuationPoints"
          :y-key="displayMode === 'CLOSE' ? 'close' : 'value'"
          @point="openOperation"
        />
      <div class="small muted mt">
        数据源 {{ kline.source ?? '—' }}；估值时间为快照 capturedAt，K 线时间为 bucketStart；绘图均线不参与对账。空心虚线 + 橙色呼吸点为实时进行中桶，价格每分钟更新。
      </div>
    </section>

    <section class="grid grid-2 mb">
      <div class="card">
        <div class="card-title"><h3>五档盘口</h3><span class="small muted">{{ orderbookStatus }}</span></div>
        <div class="table-scroll">
          <table class="data">
            <thead><tr><th>方向</th><th>价格</th><th>数量</th><th>累计</th></tr></thead>
            <tbody>
              <tr v-for="level in asks" :key="'ask-' + String(level.price)">
                <td>卖</td><td class="num">{{ formatNumber(level.price, 6) }}</td>
                <td class="num">{{ formatQty(level.quantity) }}</td>
                <td class="num">{{ formatQty(level.cumulativeQuantity) }}</td>
              </tr>
              <tr v-for="level in bids" :key="'bid-' + String(level.price)">
                <td>买</td><td class="num">{{ formatNumber(level.price, 6) }}</td>
                <td class="num">{{ formatQty(level.quantity) }}</td>
                <td class="num">{{ formatQty(level.cumulativeQuantity) }}</td>
              </tr>
              <tr v-if="!asks.length && !bids.length"><td colspan="4" class="empty">{{ orderbookEmpty }}</td></tr>
            </tbody>
          </table>
        </div>
      </div>

      <div class="card">
        <div class="card-title"><h3>持仓信息</h3><RouterLink to="/assets" class="small">持仓列表 ›</RouterLink></div>
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="数量">{{ formatQty(asset.quantity) }}</el-descriptions-item>
          <el-descriptions-item label="均价">{{ formatMoney(asset.avgCost, asset.currency) }}</el-descriptions-item>
          <el-descriptions-item label="市值 CNY">{{ formatMoney(asset.marketValueCny) }}</el-descriptions-item>
          <el-descriptions-item label="浮动盈亏 CNY">{{ formatMoney(asset.floatingPnlCny) }}</el-descriptions-item>
          <el-descriptions-item label="行情状态">{{ asset.feedStatus ?? '—' }}</el-descriptions-item>
        </el-descriptions>
      </div>
    </section>

    <section class="grid grid-2">
      <div class="card">
        <div class="card-title"><h3>行情操作标记</h3><span class="small muted">按所选周期对齐，点击打开统一流水详情</span></div>
        <div class="table-scroll">
          <table class="data">
            <thead><tr><th>时间</th><th>类型</th><th>标的/账户</th><th>金额</th></tr></thead>
            <tbody>
              <tr v-for="item in operations" :key="String(item.source) + String(item.id)" class="pointer" @click="openEntry(item)">
                <td>{{ formatDateTime(item.occurredAt) }}</td>
                <td>{{ item.kind }}</td>
                <td>{{ item.symbol ?? item.accountName ?? '—' }}</td>
                <td class="num">{{ formatMoney(item.amount, item.currency) }}</td>
              </tr>
              <tr v-if="!operations.length"><td colspan="4" class="empty">当前区间暂无操作</td></tr>
            </tbody>
          </table>
        </div>
      </div>

      <div class="card">
        <div class="card-title">
          <h3>常看快捷栏</h3>
          <div class="flex">
            <el-button size="small" @click="saveWatch">保存排序</el-button>
            <el-button size="small" @click="loadWatch">刷新</el-button>
          </div>
        </div>
        <div class="watch-list">
          <div v-for="(item, index) in watchItems" :key="String(item.id)" class="watch-item">
            <el-button text type="primary" @click="switchAsset(item)">{{ item.symbol }}</el-button>
            <span class="flex">
              <el-button size="small" text @click="moveWatch(index, -1)">↑</el-button>
              <el-button size="small" text @click="moveWatch(index, 1)">↓</el-button>
              <el-button size="small" text type="danger" @click="removeWatch(index)">移除</el-button>
            </span>
          </div>
        </div>
        <div class="small muted">常看只影响本快捷栏排序，不影响收藏与账本数据。</div>
      </div>
    </section>

    <EntryDetailDialog v-model="entryDialog.visible" :source="entryDialog.source" :id="entryDialog.id" @refreshed="load" />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import CandlestickChart from '../components/CandlestickChart.vue';
import EntryDetailDialog from '../components/EntryDetailDialog.vue';
import LineChart from '../components/LineChart.vue';
import { assetApi, dashboardApi, marketApi, personalApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, formatDateTime, formatMoney, formatNumber, formatQty, toArray, toRecord } from '../utils/format';

const route = useRoute();
const router = useRouter();
const interval = ref('1D');
const displayMode = ref<'CANDLE' | 'CLOSE' | 'VALUATION'>('CANDLE');
const asset = ref<Record<string, any>>({});
const assetOptions = ref<Record<string, any>[]>([]);
const selectedAssetId = ref<number | null>(null);
const kline = ref<Record<string, any>>({});
const orderBook = ref<Record<string, any>>({});
const operationsResult = ref<Record<string, any>>({});
const valuationCurve = ref<Record<string, any>>({});
const watchResult = ref<Record<string, any>>({});
const errorMessage = ref('');
const loading = ref(false);
const entryDialog = reactive<{ visible: boolean; source: string; id?: number | null }>({
  visible: false, source: 'TRADE', id: null
});

const assetId = computed(() => Number(route.params.assetId));
const source = computed(() => String(route.query.source ?? 'overview'));
const sourceText = computed(() => ({
  overview: '总览', assets: '持仓', returns: '收益', catalog: '资产目录', favorites: '我的收藏'
})[source.value] ?? '来源页');
const bars = computed(() => toArray<Record<string, any>>(kline.value.bars));
const liveQuote = ref<Record<string, any> | null>(null);
let liveTimer: number | null = null;
const valuationPoints = computed(() => toArray<Record<string, any>>(valuationCurve.value.points));
const asks = computed(() => toArray<Record<string, any>>(orderBook.value.asks));
const bids = computed(() => toArray<Record<string, any>>(orderBook.value.bids));
const operations = computed(() => toArray<Record<string, any>>(operationsResult.value.items));
const watchItems = computed(() => toArray<Record<string, any>>(watchResult.value.items));
const klineLimit = computed(() => interval.value === '1D' ? 500 : 200);
const orderbookStatus = computed(() => {
  if (orderBook.value.supported === false) return '该 Provider 不支持五档';
  if (orderBook.value.available === false) {
    const session = toRecord(orderBook.value.session);
    return session.open === false ? '休市：' + String(session.label ?? '未开盘') : '盘口不可用或获取失败';
  }
  return '数据时间 ' + formatDateTime(orderBook.value.asOf);
});
const orderbookEmpty = computed(() => orderBook.value.supported === false ? '不支持五档' : '暂无盘口数据');
/* 实时报价合并：最后一根未收盘桶就地更新，否则追加一根合成“进行中”桶。 */
const LIVE_BUCKET_MS: Record<string, number> = {
  '1H': 3_600_000, '4H': 14_400_000, '1D': 86_400_000,
  '1M': 30 * 86_400_000, '1Y': 365 * 86_400_000
};

const displayBars = computed<Record<string, any>[]>(() => {
  const base = bars.value;
  const price = Number(liveQuote.value?.price);
  if (!base.length || !Number.isFinite(price) || price <= 0) return base;
  // 休市不合成“进行中”桶；最后一根收盘价即最新已知价格。
  if (liveQuote.value?.sessionOpen !== true) return base;
  const rows = [...base];
  const last = rows[rows.length - 1];
  const capturedAt = liveQuote.value?.capturedAt ?? null;
  if (last && last.closed === false) {
    rows[rows.length - 1] = {
      ...last,
      close: String(price),
      high: String(Math.max(Number(last.high ?? price), price)),
      low: String(Math.min(Number(last.low ?? price), price)),
      live: true,
      capturedAt
    };
    return rows;
  }
  const stepMs = LIVE_BUCKET_MS[interval.value] ?? 3_600_000;
  const baseTime = Date.parse(String(last?.bucketStart ?? '').replace(' ', 'T'));
  if (!Number.isFinite(baseTime)) return rows;
  const next = new Date(baseTime + stepMs);
  const pad = (value: number) => String(value).padStart(2, '0');
  const bucket = `${next.getFullYear()}-${pad(next.getMonth() + 1)}-${pad(next.getDate())}`
    + ` ${pad(next.getHours())}:${pad(next.getMinutes())}:00`;
  const prevClose = Number(last?.close ?? price);
  rows.push({
    bucketStart: bucket,
    open: String(prevClose),
    high: String(Math.max(prevClose, price)),
    low: String(Math.min(prevClose, price)),
    close: String(price),
    volume: null,
    closed: false,
    live: true,
    capturedAt
  });
  return rows;
});
/** 标题最新价：实时价优先（每分钟刷新），休市回退账本最后有效价。 */
const headerPriceText = computed(() => {
  const price = Number(liveQuote.value?.price ?? asset.value.lastPrice);
  return Number.isFinite(price) && price > 0 ? formatMoney(price) : null;
});
/** 日涨跌幅：基准为上一日已收盘日 K close，与目录/收藏一致。 */
function changeClass(value: string | null): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed === 0) return '';
  return parsed > 0 ? 'pos' : 'neg';
}

function changeText(value: string | null): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) return '—';
  const sign = parsed > 0 ? '+' : '';
  return sign + parsed.toFixed(2) + '%';
}

function changeTitle(item: Record<string, any>): string {
  const close = item.prevClose == null ? '—' : formatMoney(item.prevClose, item.currency);
  const at = item.prevCloseAt ? formatDateTime(item.prevCloseAt) : '未知时间';
  return `上日收盘 ${close}；基准时间 ${at}`;
}

/** 切换下拉按会话状态分组：交易中在上，休市在下。 */
const assetOptionGroups = computed(() => {
  const open = assetOptions.value.filter(item => item.sessionOpen === true);
  const closed = assetOptions.value.filter(item => item.sessionOpen !== true);
  const groups: Array<{ label: string; items: Record<string, any>[] }> = [];
  if (open.length) groups.push({ label: '交易中', items: open });
  if (closed.length) groups.push({ label: '休市', items: closed });
  return groups;
});
function assetOptionLabel(item: Record<string, any>): string {
  return [item.symbol, item.name].filter(Boolean).join(' · ');
}

async function loadAssetOptions(): Promise<void> {
  try {
    const pageSize = 100;
    let pageNo = 1;
    const rows: Record<string, any>[] = [];
    while (pageNo <= 100) {
      const page = await assetApi.list({
        status: 'ACTIVE',
        holding: 'ALL',
        sort: 'name_asc',
        pageNo,
        pageSize
      });
      const pageItems = toArray<Record<string, any>>(page.items);
      rows.push(...pageItems);
      const total = Number(page.total ?? rows.length);
      if (!pageItems.length || rows.length >= total) break;
      pageNo++;
    }
    const unique = new Map<number, Record<string, any>>();
    for (const item of rows) {
      const id = Number(item.id);
      if (Number.isFinite(id) && id > 0) unique.set(id, item);
    }
    assetOptions.value = [...unique.values()];
  } catch (error) {
    if (!assetOptions.value.length) {
      errorMessage.value = getErrorMessage(error, '标的列表加载失败');
    }
  }
}

async function load(): Promise<void> {
  if (!Number.isFinite(assetId.value) || assetId.value <= 0) return;
  loading.value = true;
  errorMessage.value = '';
  try {
    const [assetResult, klineResult, bookResult, operationResult, valuationResult, watchData] = await Promise.all([
      assetApi.detail(assetId.value),
      marketApi.kline({ assetId: assetId.value, interval: interval.value, limit: klineLimit.value }),
      marketApi.orderBook({ assetId: assetId.value, depth: 5 }),
      dashboardApi.operations({
        assetId: assetId.value,
        bucketMode: 'KLINE',
        interval: interval.value
      }),
      dashboardApi.curves({ type: 'ASSET_MV', assetId: assetId.value, range: 'ALL', granularity: 'DAY' }),
      personalApi.watchItems()
    ]);
    asset.value = assetResult;
    kline.value = klineResult;
    orderBook.value = bookResult;
    operationsResult.value = operationResult;
    valuationCurve.value = valuationResult;
    watchResult.value = watchData;
    void loadLiveQuote();
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '行情数据加载失败');
  } finally {
    loading.value = false;
  }
}

async function loadLiveQuote(): Promise<void> {
  if (!Number.isFinite(assetId.value) || assetId.value <= 0) return;
  try {
    liveQuote.value = toRecord(await marketApi.liveQuote({ assetId: assetId.value }));
  } catch {
    // 实时价失败不阻塞主图；下一轮询周期重试。
  }
}

function startLivePolling(): void {
  stopLivePolling();
  liveTimer = window.setInterval(() => { void loadLiveQuote(); }, 60_000);
}

function stopLivePolling(): void {
  if (liveTimer != null) {
    window.clearInterval(liveTimer);
    liveTimer = null;
  }
}

async function refresh(): Promise<void> {
  await Promise.all([load(), loadAssetOptions()]);
}

async function loadKline(): Promise<void> {
  kline.value = await marketApi.kline({
    assetId: assetId.value,
    interval: interval.value,
    limit: klineLimit.value
  });
  operationsResult.value = await dashboardApi.operations({
    assetId: assetId.value,
    bucketMode: 'KLINE',
    interval: interval.value
  });
}

async function loadWatch(): Promise<void> {
  watchResult.value = await personalApi.watchItems();
}

function goBack(): void {
  const allowed = ['/overview', '/assets', '/returns', '/catalog'];
  const target = source.value === 'overview' ? '/overview' : '/' + source.value;
  void router.push(allowed.includes(target) ? target : '/overview');
}

function openEntry(item: Record<string, any>): void {
  entryDialog.source = String(item.source ?? 'TRADE');
  entryDialog.id = Number(item.entryId ?? item.id);
  entryDialog.visible = true;
}

function openOperation(item: Record<string, any>): void {
  if (item.id && (item.source || item.kind)) {
    entryDialog.source = String(item.source ?? (item.assetId ? 'TRADE' : 'CASH'));
    entryDialog.id = Number(item.id);
    entryDialog.visible = true;
  }
}

function moveWatch(index: number, delta: number): void {
  const next = index + delta;
  if (next < 0 || next >= watchItems.value.length) return;
  const rows = [...watchItems.value];
  const [row] = rows.splice(index, 1);
  rows.splice(next, 0, row);
  watchResult.value = { ...watchResult.value, items: rows };
}

async function saveWatch(): Promise<void> {
  try {
    await personalApi.replaceWatchItems({
      items: watchItems.value.map(item => ({
        marketCode: item.marketCode,
        symbol: item.symbol
      }))
    });
    await loadWatch();
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '常看保存失败');
  }
}

async function removeWatch(index: number): Promise<void> {
  const rows = [...watchItems.value];
  rows.splice(index, 1);
  watchResult.value = { ...watchResult.value, items: rows };
  await saveWatch();
}

async function switchAsset(item: Record<string, any>): Promise<void> {
  const id = Number(item.assetId);
  if (!Number.isFinite(id) || id <= 0) return;
  await router.push({ path: '/market/' + id, query: { source: source.value } });
}

async function switchSelectedAsset(value: unknown): Promise<void> {
  const id = Number(value);
  if (!Number.isFinite(id) || id <= 0 || id === assetId.value) return;
  await router.push({ name: 'market', params: { assetId: id }, query: { source: source.value } });
}

watch(assetId, id => {
  selectedAssetId.value = Number.isFinite(id) && id > 0 ? id : null;
  void load();
});

onMounted(() => {
  selectedAssetId.value = Number.isFinite(assetId.value) && assetId.value > 0 ? assetId.value : null;
  void loadAssetOptions();
  void load();
  startLivePolling();
});

onBeforeUnmount(() => {
  stopLivePolling();
});
</script>

<style scoped>
.asset-heading {
  display: grid;
  gap: 8px;
}

.asset-heading h1 {
  margin-bottom: 0;
}

.asset-switcher {
  width: min(260px, calc(100vw - 64px));
}

.header-price {
  margin-left: 8px;
  font-weight: 600;
}

.daily-change {
  margin-left: 8px;
  font-weight: 600;
}

.session-tag {
  margin-left: 8px;
  padding: 1px 8px;
  border: 1px solid currentColor;
  border-radius: 999px;
  font-size: 12px;
  vertical-align: 2px;
}

.price-open {
  color: #2e6350;
}

.price-closed {
  color: #8a9088;
}

.watch-list { display: grid; gap: 8px; }
.watch-item { display: flex; align-items: center; justify-content: space-between; border-bottom: 1px solid var(--rule); padding-bottom: 6px; }
</style>















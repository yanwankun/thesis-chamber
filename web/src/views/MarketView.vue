<template>
  <div class="page">
    <header class="page-header">
      <div class="asset-heading">
        <h1>标的行情</h1>
        <div class="select-row">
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
        <el-select
          v-model="selectedListId"
          class="list-switcher"
          size="large"
          placeholder="列表"
          @change="onListChange"
        >
          <el-option label="全部" :value="ALL_LIST_ID" />
          <el-option
            v-for="group in listOptions"
            :key="String(group.id)"
            :label="String(group.name)"
            :value="Number(group.id)"
          />
        </el-select>
        </div>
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
        <el-button v-if="source" @click="goBack">返回{{ sourceText }}</el-button>
        <el-button @click="refresh">刷新</el-button>
      </div>
    </header>

    <section class="card mb">
      <div class="card-title">
        <h3>K 线</h3>
        <div class="flex">
          <el-radio-group v-model="interval" size="small" @change="loadKline">
            <el-radio-button value="5M">5m</el-radio-button>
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
      <div class="indicator-bar">
        <span class="muted">主图</span>
        <el-checkbox v-model="chartIndicators.ma" size="small">MA</el-checkbox>
        <el-checkbox v-model="chartIndicators.boll" size="small">BOLL</el-checkbox>
        <el-divider direction="vertical" />
        <span class="muted">副图</span>
        <el-radio-group v-model="chartIndicators.sub" size="small">
          <el-radio-button value="NONE">无</el-radio-button>
          <el-radio-button value="MACD">MACD</el-radio-button>
          <el-radio-button value="KDJ">KDJ</el-radio-button>
          <el-radio-button value="RSI">RSI</el-radio-button>
        </el-radio-group>
      </div>
      <div class="chart-stage">
        <CandlestickChart
          v-if="displayMode === 'CANDLE'"
          ref="chartRef"
          :points="displayBars"
          :interval="interval"
          :indicators="chartIndicators"
          :has-more-older="hasMoreOlder"
          :has-more-newer="hasMoreNewer"
          @need-more="loadMoreBars"
          @bar="openOperation"
        />
        <LineChart
          v-else
          :points="displayMode === 'CLOSE' ? displayBars : valuationPoints"
          :y-key="displayMode === 'CLOSE' ? 'close' : 'value'"
          @point="openOperation"
        />
        <Transition name="chart-veil">
          <div v-if="loading" class="chart-veil" aria-hidden="true">
            <span class="chart-veil-spinner"></span>
            <span>加载行情…</span>
          </div>
        </Transition>
      </div>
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
          <el-descriptions-item label="估值参与状态">{{ asset.feedStatus ?? '—' }}</el-descriptions-item>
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
const interval = ref('5M');
const displayMode = ref<'CANDLE' | 'CLOSE' | 'VALUATION'>('CANDLE');
const chartIndicators = reactive<{ ma: boolean; boll: boolean; sub: 'NONE' | 'MACD' | 'KDJ' | 'RSI' }>({
  ma: true,
  boll: false,
  sub: 'NONE'
});
const asset = ref<Record<string, any>>({});
const assetOptions = ref<Record<string, any>[]>([]);
const selectedAssetId = ref<number | null>(null);
// 列表选择器：全部=0，其余为收藏分组 id；选中后过滤标的选择下拉。
const ALL_LIST_ID = 0;
const listOptions = ref<Record<string, any>[]>([]);
const selectedListId = ref<number>(ALL_LIST_ID);
const listAssetIds = ref<Set<number>>(new Set());
const kline = ref<Record<string, any>>({});
const chartRef = ref<InstanceType<typeof CandlestickChart> | null>(null);
const hasMoreOlder = ref(true);
const hasMoreNewer = ref(true);
const klineLoadingMore = ref(false);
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
// 合法来源页才保留“返回”语义；为空表示从侧边栏菜单直达。
const VALID_MARKET_SOURCES = ['overview', 'assets', 'returns', 'catalog', 'favorites'];
const source = computed(() => {
  const raw = String(route.query.source ?? '');
  return VALID_MARKET_SOURCES.includes(raw) ? raw : '';
});
const sourceText = computed(() => ({
  overview: '总览', assets: '持仓', returns: '收益', catalog: '资产目录', favorites: '我的收藏'
})[source.value] ?? '来源页');
// 收藏入口通过 groupId 带入来源分组；菜单/资产目录入口无 groupId，回退「全部」。
const routeGroupId = computed(() => {
  const id = Number(route.query.groupId);
  return Number.isFinite(id) && id > 0 ? id : null;
});
const bars = computed(() => toArray<Record<string, any>>(kline.value.bars));
const liveQuote = ref<Record<string, any> | null>(null);
const LIVE_QUOTE_INTERVAL_MS = 10_000;
let liveTimer: number | null = null;
let liveQuoteRequestId = 0;
let liveQuoteInFlight = false;
let orderbookRequestId = 0;
let klineTimer: number | null = null;
let klineRefreshRequestId = 0;
let klineRefreshInFlight = false;
const valuationPoints = computed(() => toArray<Record<string, any>>(valuationCurve.value.points));
const asks = computed(() => toArray<Record<string, any>>(orderBook.value.asks));
const bids = computed(() => toArray<Record<string, any>>(orderBook.value.bids));
const operations = computed(() => toArray<Record<string, any>>(operationsResult.value.items));
const watchItems = computed(() => toArray<Record<string, any>>(watchResult.value.items));
// 图表最多同屏 200 根，首屏按 2 倍预取；拖到边缘再按区间增量加载，避免一次拉回百万根。
const KLINE_WINDOW_BARS = 400;
const KLINE_EPOCH_FROM = '1970-01-01T00:00:00';
let klineRequestToken = 0;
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
  '5M': 300_000, '1H': 3_600_000, '4H': 14_400_000, '1D': 86_400_000,
  '1M': 30 * 86_400_000, '1Y': 365 * 86_400_000
};

const displayBars = computed<Record<string, any>[]>(() => {
  const base = bars.value;
  const price = Number(liveQuote.value?.price);
  if (!base.length || !Number.isFinite(price) || price <= 0) return base;
  // 关键：K 线与实时价必须同属当前标的，否则切标的瞬间会画出错位的实时桶（呼吸点孤立浮在错误位置）。
  if (Number(liveQuote.value?.assetId) !== Number(kline.value?.assetId)) return base;
  // 休市不合成“进行中”桶；最后一根收盘价即最新已知价格。
  if (liveQuote.value?.sessionOpen !== true) return base;
  const rows = [...base];
  const last = rows[rows.length - 1];
  const capturedAt = liveQuote.value?.capturedAt ?? null;
  const stepMs = LIVE_BUCKET_MS[interval.value] ?? 3_600_000;
  const lastStart = Date.parse(String(last?.bucketStart ?? '').replace(' ', 'T'));
  const lastEnd = Number.isFinite(lastStart) ? lastStart + stepMs : Number.NaN;
  // 优先用行情源 capturedAt 判定，避免本机时钟偏差把已收盘桶继续当“进行中”。
  const nowMs = Date.parse(String(capturedAt ?? '').replace(' ', 'T')) || Date.now();
  const lastExpired = Number.isFinite(lastEnd) && nowMs >= lastEnd;
  if (last && last.closed === false && lastExpired) {
    // 后端下一次同步前的陈旧未收盘桶：显示为已收盘，不混入当前实时价。
    rows[rows.length - 1] = { ...last, closed: true, live: false };
  }
  if (last && last.closed === false && !lastExpired) {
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
  if (!Number.isFinite(lastStart)) return rows;
  const next = new Date(lastStart + stepMs);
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

/** 按所选收藏分组过滤标的；当前标的不在分组内时保留，避免下拉显示成裸 ID。 */
const listFilteredAssetOptions = computed(() => {
  if (selectedListId.value === ALL_LIST_ID) return assetOptions.value;
  const ids = listAssetIds.value;
  const rows = assetOptions.value.filter(item => ids.has(Number(item.id)));
  const current = assetOptions.value.find(item => Number(item.id) === assetId.value);
  if (current && !ids.has(Number(current.id))) rows.unshift(current);
  return rows;
});
/** 切换下拉按会话状态分组：交易中在上，休市在下。 */
const assetOptionGroups = computed(() => {
  const open = listFilteredAssetOptions.value.filter(item => item.sessionOpen === true);
  const closed = listFilteredAssetOptions.value.filter(item => item.sessionOpen !== true);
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

/** 收藏分组列表：供列表选择器；失败时回退「全部」，不阻塞行情主图。 */
async function loadListOptions(): Promise<void> {
  try {
    const result = toRecord(await personalApi.favorites());
    listOptions.value = toArray<Record<string, any>>(result.items);
  } catch {
    // 保持 listOptions 为空，选择器仅剩「全部」。
  }
  await applyRouteGroup();
}

/** 按路由 groupId 同步列表选择：无分组/分组不存在时重置为「全部」。 */
async function applyRouteGroup(): Promise<void> {
  const groupId = routeGroupId.value;
  const exists = groupId != null && listOptions.value.some(group => Number(group.id) === groupId);
  if (!exists) {
    selectedListId.value = ALL_LIST_ID;
    listAssetIds.value = new Set();
    return;
  }
  selectedListId.value = groupId;
  await loadListAssetIds(groupId);
}

async function loadListAssetIds(groupId: number): Promise<void> {
  try {
    const detail = toRecord(await personalApi.favorite(groupId));
    listAssetIds.value = new Set(
      toArray<Record<string, any>>(detail.items)
        .map(item => Number(item.assetId))
        .filter(id => Number.isFinite(id) && id > 0)
    );
  } catch {
    listAssetIds.value = new Set();
  }
}

async function onListChange(value: unknown): Promise<void> {
  const id = Number(value);
  if (!Number.isFinite(id) || id < 0) return;
  selectedListId.value = id;
  if (id === ALL_LIST_ID) {
    listAssetIds.value = new Set();
    return;
  }
  await loadListAssetIds(id);
}

async function load(): Promise<void> {
  if (!Number.isFinite(assetId.value) || assetId.value <= 0) return;
  const requestAssetId = assetId.value;
  const requestInterval = interval.value;
  const requestToken = ++klineRequestToken;
  loading.value = true;
  errorMessage.value = '';
  try {
    // 盘口走外部行情 API（币安/东财），耗时可达数百毫秒~秒级；不放入首屏等待链，
    // 改为后台异步加载，返回后静默更新，避免阻塞 K 线渲染。
    void loadOrderBook(requestAssetId);
    const [assetResult, klineResult, operationResult, valuationResult, watchData] = await Promise.all([
      assetApi.detail(requestAssetId),
      marketApi.kline({ assetId: requestAssetId, interval: requestInterval, limit: KLINE_WINDOW_BARS }),
      dashboardApi.operations({
        assetId: requestAssetId,
        bucketMode: 'KLINE',
        interval: requestInterval
      }),
      dashboardApi.curves({ type: 'ASSET_MV', assetId: requestAssetId, range: 'ALL', granularity: 'DAY' }),
      personalApi.watchItems()
    ]);
    // 快速切换标的/周期时丢弃旧响应，避免 1Y/1M 数据覆盖 1H。
    if (requestToken !== klineRequestToken
        || assetId.value !== requestAssetId
        || interval.value !== requestInterval) return;
    asset.value = assetResult;
    applyKlineWindow(klineResult);
    operationsResult.value = operationResult;
    valuationCurve.value = valuationResult;
    watchResult.value = watchData;
  } catch (error) {
    if (requestToken === klineRequestToken
        && assetId.value === requestAssetId
        && interval.value === requestInterval) {
      errorMessage.value = getErrorMessage(error, '行情数据加载失败');
    }
  } finally {
    if (requestToken === klineRequestToken) {
      loading.value = false;
    }
  }
}
async function loadLiveQuote(): Promise<void> {
  if (!Number.isFinite(assetId.value) || assetId.value <= 0 || liveQuoteInFlight) return;
  const requestAssetId = assetId.value;
  const requestToken = ++liveQuoteRequestId;
  liveQuoteInFlight = true;
  try {
    const result = toRecord(await marketApi.liveQuote({ assetId: requestAssetId }));
    // 路由切换或更新请求后，丢弃过期响应，避免旧标的报价覆盖当前页面。
    if (requestToken === liveQuoteRequestId && assetId.value === requestAssetId) {
      // 带标的归属，供 displayBars 校验；切标的瞬间旧价不会与新 K 线合成出错位实时桶。
      liveQuote.value = { ...result, assetId: requestAssetId };
    }
  } catch {
    // 实时价失败不阻塞主图；下一轮询周期重试。
  } finally {
    if (requestToken === liveQuoteRequestId) {
      liveQuoteInFlight = false;
    }
  }
}

/** 盘口异步加载：不阻塞首屏；切标的时先清空旧盘口，返回后校验 requestToken 防止旧响应覆盖。 */
async function loadOrderBook(requestAssetId: number): Promise<void> {
  const requestToken = ++orderbookRequestId;
  orderBook.value = {};
  try {
    const result = toRecord(await marketApi.orderBook({ assetId: requestAssetId, depth: 5 }));
    if (requestToken === orderbookRequestId && assetId.value === requestAssetId) {
      orderBook.value = result;
    }
  } catch {
    // 盘口失败不阻塞主图；异步静默失败，状态区显示「盘口不可用」。
  }
}

function startLivePolling(): void {
  stopLivePolling();
  // 进入/切换标的立即查一次，交易时段内每 10 秒轮询，保证展示价延迟不超过 10 秒。
  void loadLiveQuote();
  liveTimer = window.setInterval(() => { void loadLiveQuote(); }, LIVE_QUOTE_INTERVAL_MS);
}

function stopLivePolling(): void {
  if (liveTimer != null) {
    window.clearInterval(liveTimer);
    liveTimer = null;
  }
}

/** 只拉最新几根 K 线做增量合并，避免每 10 秒重复拉完整窗口。 */
async function refreshLatestKline(): Promise<void> {
  if (!Number.isFinite(assetId.value) || assetId.value <= 0
      || !bars.value.length || loading.value || klineLoadingMore.value || klineRefreshInFlight) return;
  const requestAssetId = assetId.value;
  const requestInterval = interval.value;
  const requestToken = ++klineRefreshRequestId;
  klineRefreshInFlight = true;
  try {
    const result = toRecord(await marketApi.kline({
      assetId: requestAssetId,
      interval: requestInterval,
      limit: 2
    }));
    if (requestToken !== klineRefreshRequestId
        || assetId.value !== requestAssetId
        || interval.value !== requestInterval
        || loading.value
        || klineLoadingMore.value) return;
    const incoming = toArray<Record<string, any>>(result?.bars)
      .filter(row => String(row.bucketStart ?? '').trim());
    if (!incoming.length) return;
    const current = bars.value;
    const mergedMap = new Map(current.map(row => [String(row.bucketStart), row] as const));
    let changed = false;
    for (const row of incoming) {
      const key = String(row.bucketStart);
      const existing = mergedMap.get(key);
      if (!existing || JSON.stringify(existing) !== JSON.stringify(row)) {
        mergedMap.set(key, row);
        changed = true;
      }
    }
    if (!changed) return;
    const merged = [...mergedMap.values()]
      .sort((left, right) => String(left.bucketStart).localeCompare(String(right.bucketStart)));
    kline.value = { ...kline.value, bars: merged };
  } catch {
    // K 线增量刷新失败不阻塞页面；下一个轮询周期重试。
  } finally {
    if (requestToken === klineRefreshRequestId) {
      klineRefreshInFlight = false;
    }
  }
}

function startKlinePolling(): void {
  stopKlinePolling();
  // 首次数据由 load() 拉；轮询只做最新桶增量合并。
  klineTimer = window.setInterval(() => { void refreshLatestKline(); }, LIVE_QUOTE_INTERVAL_MS);
}

function stopKlinePolling(): void {
  if (klineTimer != null) {
    window.clearInterval(klineTimer);
    klineTimer = null;
  }
}
async function refresh(): Promise<void> {
  await Promise.all([load(), loadAssetOptions(), loadLiveQuote()]);
}

function applyKlineWindow(result: Record<string, any>): void {
  // 带标的归属，供 displayBars 校验实时桶合成，避免切标的瞬间旧 K 线配新实时价。
  kline.value = { ...result, assetId: assetId.value };
  const loaded = toArray<Record<string, any>>(result?.bars);
  hasMoreOlder.value = loaded.length >= KLINE_WINDOW_BARS;
  hasMoreNewer.value = loaded.length >= KLINE_WINDOW_BARS;
}

async function loadKline(): Promise<void> {
  if (!Number.isFinite(assetId.value) || assetId.value <= 0) return;
  const requestAssetId = assetId.value;
  const requestInterval = interval.value;
  const requestToken = ++klineRequestToken;
  const result = await marketApi.kline({
    assetId: requestAssetId,
    interval: requestInterval,
    limit: KLINE_WINDOW_BARS
  });
  // 快速切换 1Y -> 1M -> 1H 时，只接受最后一次周期请求。
  if (requestToken !== klineRequestToken
      || assetId.value !== requestAssetId
      || interval.value !== requestInterval) return;
  applyKlineWindow(result);
  const operationResult = await dashboardApi.operations({
    assetId: requestAssetId,
    bucketMode: 'KLINE',
    interval: requestInterval
  });
  if (requestToken !== klineRequestToken
      || assetId.value !== requestAssetId
      || interval.value !== requestInterval) return;
  operationsResult.value = operationResult;
}
/** 拖到图表边缘时按时间方向增量取一页；older 前置并锚定当前视窗，newer 后置。 */
async function loadMoreBars(payload: { direction: 'older' | 'newer' }): Promise<void> {
  if (klineLoadingMore.value || !Number.isFinite(assetId.value) || assetId.value <= 0) return;
  const current = bars.value;
  if (!current.length) return;
  if (payload.direction === 'older' && !hasMoreOlder.value) return;
  if (payload.direction === 'newer' && !hasMoreNewer.value) return;

  klineLoadingMore.value = true;
  try {
    const boundary = String((payload.direction === 'older' ? current[0] : current[current.length - 1]).bucketStart)
      .replace(' ', 'T');
    const query = payload.direction === 'older'
      ? { assetId: assetId.value, interval: interval.value, from: KLINE_EPOCH_FROM, to: boundary, limit: KLINE_WINDOW_BARS }
      : { assetId: assetId.value, interval: interval.value, from: boundary, limit: KLINE_WINDOW_BARS };
    const result = await marketApi.kline(query);
    const incoming = toArray<Record<string, any>>(result?.bars);
    const existing = new Set(current.map(row => String(row.bucketStart)));
    const fresh = incoming.filter(row => !existing.has(String(row.bucketStart)));
    const oldestBefore = String(current[0].bucketStart);
    const newestBefore = String(current[current.length - 1].bucketStart);
    if (fresh.length) {
      // 前置 older 数据后，由 CandlestickChart 的 rows watcher 锚定视窗；这里不再二次偏移。
      const merged = payload.direction === 'older' ? [...fresh, ...current] : [...current, ...fresh];
      kline.value = { ...kline.value, bars: merged };
    }
    const noMore = incoming.length < KLINE_WINDOW_BARS
      || (payload.direction === 'older' && String(incoming[0]?.bucketStart ?? '') >= oldestBefore)
      || (payload.direction === 'newer' && String(incoming[incoming.length - 1]?.bucketStart ?? '') <= newestBefore);
    if (noMore) {
      if (payload.direction === 'older') hasMoreOlder.value = false;
      else hasMoreNewer.value = false;
    }
  } finally {
    klineLoadingMore.value = false;
  }
}

async function loadWatch(): Promise<void> {
  watchResult.value = await personalApi.watchItems();
}

function goBack(): void {
  const allowed = ['/overview', '/assets', '/returns', '/catalog'];
  const target = source.value === 'overview' ? '/overview' : '/' + source.value;
  void router.push(allowed.includes(target) ? target : '/overview');
}

/** 菜单直达时没有 assetId：优先回到上次浏览的标的，否则取列表第一个。 */
function pickDefaultAsset(): void {
  if (Number.isFinite(assetId.value) && assetId.value > 0) return;
  const lastId = Number(sessionStorage.getItem('market:lastAssetId'));
  const fallback = Number(assetOptions.value[0]?.id);
  const target = Number.isFinite(lastId) && lastId > 0
    && assetOptions.value.some(item => Number(item.id) === lastId)
    ? lastId
    : fallback;
  if (Number.isFinite(target) && target > 0) {
    void router.replace({ name: 'market', params: { assetId: target } });
  }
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

/** 页内跳转保留来源与当前列表上下文，刷新后不丢状态。 */
function marketQuery(): Record<string, string> {
  const query: Record<string, string> = {};
  if (source.value) query.source = source.value;
  if (selectedListId.value !== ALL_LIST_ID) query.groupId = String(selectedListId.value);
  return query;
}

async function switchAsset(item: Record<string, any>): Promise<void> {
  const id = Number(item.assetId);
  if (!Number.isFinite(id) || id <= 0) return;
  await router.push({ path: '/market/' + id, query: marketQuery() });
}

async function switchSelectedAsset(value: unknown): Promise<void> {
  const id = Number(value);
  if (!Number.isFinite(id) || id <= 0 || id === assetId.value) return;
  await router.push({ name: 'market', params: { assetId: id }, query: marketQuery() });
}

watch(assetId, id => {
  selectedAssetId.value = Number.isFinite(id) && id > 0 ? id : null;
  // 记住上次浏览的标的，供侧边栏直达时恢复。
  if (Number.isFinite(id) && id > 0) sessionStorage.setItem('market:lastAssetId', String(id));
  // 切标的瞬间清空可能错配的实时价/K线归属，配合遮罩避免中间态出现错位实时桶。
  liveQuote.value = null;
  kline.value = {};
  if (Number.isFinite(id) && id > 0) {
    startLivePolling();
    startKlinePolling();
  } else {
    stopLivePolling();
    stopKlinePolling();
    // 已在行情页时点击侧边栏菜单（/market）：组件复用不重挂载，这里兜底选默认标的。
    if (assetOptions.value.length) {
      pickDefaultAsset();
    } else {
      void loadAssetOptions().then(() => pickDefaultAsset());
    }
  }
  void load();
});

// 路由 groupId 变化（收藏 -> 其他入口 / 菜单直达）时同步列表选择。
watch(routeGroupId, () => { void applyRouteGroup(); });

onMounted(() => {
  selectedAssetId.value = Number.isFinite(assetId.value) && assetId.value > 0 ? assetId.value : null;
  // 标的切换下拉对所有入口都要加载；无 assetId（菜单直达）时再落默认标的。
  void loadAssetOptions().then(() => {
    if (!(Number.isFinite(assetId.value) && assetId.value > 0)) {
      pickDefaultAsset();
    }
  });
  void loadListOptions();
  if (Number.isFinite(assetId.value) && assetId.value > 0) {
    startLivePolling();
    startKlinePolling();
    void load();
  }
});

onBeforeUnmount(() => {
  stopLivePolling();
  stopKlinePolling();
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

.select-row {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
}

.list-switcher {
  width: 150px;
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

.indicator-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 0 10px;
}

.indicator-bar .muted {
  font-size: 12px;
}

.watch-list { display: grid; gap: 8px; }
.watch-item { display: flex; align-items: center; justify-content: space-between; border-bottom: 1px solid var(--rule); padding-bottom: 6px; }

/* 切标的过渡：图表区盖一层毛玻璃遮罩，数据就绪后淡出，避免中间态错位闪烁。 */
.chart-stage {
  position: relative;
  min-height: 320px;
}
.chart-veil {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  background: color-mix(in srgb, var(--surface, #fff) 78%, transparent);
  backdrop-filter: blur(2px);
  color: var(--ink-3);
  font-size: 13px;
  z-index: 2;
}
.chart-veil-spinner {
  width: 26px;
  height: 26px;
  border: 3px solid var(--rule);
  border-top-color: var(--accent, #409eff);
  border-radius: 50%;
  animation: chart-veil-spin 0.8s linear infinite;
}
@keyframes chart-veil-spin {
  to { transform: rotate(360deg); }
}
.chart-veil-enter-active,
.chart-veil-leave-active {
  transition: opacity 0.22s ease;
}
.chart-veil-enter-from,
.chart-veil-leave-to {
  opacity: 0;
}
</style>















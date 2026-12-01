<template>
  <div class="page">
    <header class="overview-header">
      <h1>总览</h1>
      <p>当前价值、收益走势、今日账目、盈亏拆解、收益日历与持仓分布。</p>
    </header>

    <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />

    <section class="overview-metrics mb">
      <section class="card currency-card">
        <div class="currency-head">
          <div class="metric-label">当前价值（按币种）</div>
          <div class="currency-total">
            <span>折 CNY</span>
            <strong class="num">{{ summary.totalValueCny == null ? '—' : formatMoney(summary.totalValueCny, 'CNY') }}</strong>
          </div>
        </div>
        <div class="table-scroll" v-if="valuesByCurrency.length">
          <table class="data">
            <thead><tr><th>币种</th><th>现金</th><th>持仓市值</th><th>合计</th></tr></thead>
            <tbody>
              <tr v-for="row in valuesByCurrency" :key="String(row.currency)">
                <td>{{ row.currency }}</td>
                <td class="num">{{ formatNumber(row.cash) }}</td>
                <td class="num">{{ row.holdingValue == null ? '—' : formatNumber(row.holdingValue) }}</td>
                <td class="num">{{ row.totalValue == null ? '—' : formatNumber(row.totalValue) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-else class="metric-value num">—</div>
      </section>
      <MetricCard class="metric-card" label="当日盈亏（CNY）" :value="summary.dailyPnl" :formatter="value => formatMoney(value)" />
      <MetricCard class="metric-card" label="持仓盈亏（CNY）" :value="summary.holdingPnl" :formatter="value => formatMoney(value)" />
      <MetricCard class="metric-card" label="运行状态" :value="runStatus">
        <template #hint>
          {{ summary.asOf ? '数据截至 ' + formatDateTime(summary.asOf) : '等待首次估值' }}
        </template>
      </MetricCard>
    </section>

    <section class="card trend-card mb">
      <div class="chart-head">
        <div class="chart-heading">
          <h3>{{ chartTitle }}</h3>
          <p>{{ chartSubtitle }}</p>
        </div>
        <div class="chart-controls">
          <div class="control-seg" role="group" aria-label="时间区间">
            <button
              v-for="option in rangeOptions"
              :key="option.value"
              type="button"
              :aria-pressed="range === option.value ? 'true' : 'false'"
              @click="setRange(option.value)"
            >{{ option.label }}</button>
          </div>
        </div>
      </div>
      <div class="chart-toolbar">
        <div class="scope-chips" role="group" aria-label="选择组合或标的">
          <button
            type="button"
            class="scope-chip"
            :class="{ active: chartAssetId === 0 }"
            :aria-pressed="chartAssetId === 0 ? 'true' : 'false'"
            @click="chartAssetId = 0"
          >
            <span>组合</span><small>{{ assets.length }}</small>
          </button>
          <button
            v-for="chip in visibleScopeChips"
            :key="chip.id"
            type="button"
            class="scope-chip"
            :class="{ active: chartAssetId === chip.id }"
            :aria-pressed="chartAssetId === chip.id ? 'true' : 'false'"
            @click="chartAssetId = chip.id"
          >
            <span>{{ chip.name }}</span>
            <small>{{ chip.share == null ? '—' : chip.share.toFixed(1) + '%' }}</small>
          </button>
          <el-select
            v-hover-dismiss
            v-if="overflowScopeAssets.length"
            v-model="moreAssetId"
            class="scope-more"
            size="small"
            filterable
            placeholder="更多标的"
          >
            <el-option v-for="item in overflowScopeAssets" :key="String(item.id)" :value="Number(item.id)" :label="String(item.symbol)" />
          </el-select>
        </div>
        <div class="chart-view-controls">
          <label v-if="chartAssetId === 0" class="scope-currency-label">
            <span>币种</span>
            <el-select v-hover-dismiss v-model="chartCurrency" class="scope-currency" size="small">
              <el-option value="ALL" label="全部" />
              <el-option v-for="currency in curveCurrencies" :key="currency" :value="currency" :label="currency" />
            </el-select>
          </label>
          <div class="control-seg" role="group" aria-label="估值粒度">
            <button
              v-for="option in granularityOptions"
              :key="option.value"
              type="button"
              :disabled="option.disabled"
              :aria-pressed="granularity === option.value ? 'true' : 'false'"
              @click="setGranularity(option.value)"
            >{{ option.label }}</button>
          </div>
          <div v-if="chartAssetId > 0" class="control-seg" role="group" aria-label="单标的图型">
            <button
              v-for="option in metricOptions"
              :key="option.value"
              type="button"
              :aria-pressed="chartMetric === option.value ? 'true' : 'false'"
              @click="chartMetric = option.value"
            >{{ option.label }}</button>
          </div>
        </div>
      </div>
      <div v-if="!loading && !chartErrorMessage && chartAssetId > 0 && chartMetric === 'BOTH' && !showCandlestick && curveCoverage.valid >= 3" class="chart-data-note" role="status">
        <span>价格记录不足，当前显示持仓市值</span>
      </div>
      <div v-else-if="!loading && !showCandlestick && !showSparsePrice && curveCoverage.total" class="chart-data-note" role="status">
        <span>{{ curveCoverage.valid }} / {{ curveCoverage.total }} 个时点有估值</span>
        <span v-if="curveCoverage.valid < curveCoverage.total">缺失时段以虚线延续</span>
      </div>
      <div v-if="loading" class="chart-loading" role="status">正在加载走势…</div>
      <div v-else-if="chartErrorMessage" class="chart-loading chart-error" role="alert">{{ chartErrorMessage }}</div>
      <div v-else-if="showSparsePrice" class="sparse-state" role="status">
        <div class="sparse-intro">
          <span class="sparse-eyebrow">价格记录</span>
          <h4>{{ priceSamples.length ? `当前只有 ${priceSamples.length} 根 K 线` : '所选区间暂无 K 线' }}</h4>
          <p>少量价格记录按时点列出；扩大区间或切换粒度可查看更多记录。</p>
          <div class="sparse-actions">
            <button v-if="range !== 'ALL'" type="button" @click="setRange('ALL')">查看更长时间</button>
            <button v-if="granularity !== 'DAY'" type="button" @click="setGranularity('DAY')">按日查看</button>
            <button v-if="curveCoverage.valid" type="button" @click="chartMetric = 'MV'">查看持仓市值</button>
          </div>
        </div>
        <div v-if="priceSamples.length" class="sparse-samples">
          <div v-for="sample in priceSamples" :key="String(sample.bucketStart)" class="sparse-sample">
            <span>{{ formatDateTime(sample.bucketStart) }}</span>
            <strong class="num">{{ formatMoney(sample.close) }}</strong>
            <small>{{ selectedAsset?.currency ?? '报价币种' }} · 收盘价</small>
          </div>
        </div>
      </div>
      <div v-else-if="!showCandlestick && curveCoverage.valid < 3" class="sparse-state" role="status">
        <div class="sparse-intro">
          <span class="sparse-eyebrow">估值记录</span>
          <h4>{{ curveCoverage.valid ? `当前只有 ${curveCoverage.valid} 个有效时点` : '所选区间暂无估值记录' }}</h4>
          <p>{{ curveCoverage.valid ? '少量估值按时点列出；还不足以形成可信的走势。' : '可扩大时间区间或切换粒度查看已有记录。' }}</p>
          <div class="sparse-actions">
            <button v-if="range !== 'ALL'" type="button" @click="setRange('ALL')">查看全部时间</button>
            <button v-if="granularity !== 'DAY'" type="button" @click="setGranularity('DAY')">按日查看</button>
          </div>
        </div>
        <div v-if="sparseSamples.length" class="sparse-samples">
          <div v-for="sample in sparseSamples" :key="String(sample.bucketStart)" class="sparse-sample">
            <span>{{ formatDateTime(sample.bucketStart) }}</span>
            <strong class="num">{{ formatMoney(sample[curveYKey]) }}</strong>
            <small>CNY</small>
          </div>
        </div>
      </div>
      <CandlestickChart
        v-else-if="showCandlestick"
        :points="klineBars"
        :secondary-points="chartMetric === 'BOTH' ? curvePoints : []"
        secondary-y-key="value"
        :operations="chartOperations"
        @operation="openOperation"
        @bar="openOperation"
      />
      <LineChart
        v-else
        :points="curvePoints"
        :y-key="curveYKey"
        :calibrations="visibleCalibrations"
        :operations="chartOperations"
        @operation="openOperation"
        @calibration="openCalibration"
      />
      <div v-if="!loading && !chartErrorMessage && !showSparsePrice && (curveCoverage.valid >= 3 || showCandlestick)" class="chart-help">
        {{ showCandlestick && klineBars.length <= 20 ? '悬停查看明细' : '滚轮缩放 · 拖动平移 · 双击复位' }}
      </div>
    </section>

    <section class="grid grid-2 mb">
      <div class="card">
        <div class="card-title">
          <h3>今日账目</h3>
          <span class="small muted">服务端 {{ todaySummary.count ?? '—' }} 条 · 净现金 {{ formatMoney(todaySummary.netCashImpact) }}</span>
          <RouterLink to="/trades" class="small">全部流水 ›</RouterLink>
        </div>
        <div class="table-scroll">
          <table class="data">
            <thead><tr><th>时间</th><th>类型</th><th>标的/账户</th><th>金额</th><th></th></tr></thead>
            <tbody>
              <tr v-for="item in todayEntries" :key="String(item.source) + String(item.id)" :class="{ void: item.voided }">
                <td>{{ formatDateTime(item.occurredAt) }}</td>
                <td><span class="tag" :class="String(item.kind).toLowerCase()">{{ item.kind }}</span></td>
                <td>{{ item.symbol ?? item.accountName ?? '—' }}</td>
                <td class="num">{{ formatMoney(item.amount, item.currency) }}</td>
                <td><el-button text size="small" @click="openEntry(item)">详情</el-button></td>
              </tr>
              <tr v-if="!todayEntries.length"><td colspan="5" class="empty">今日暂无流水</td></tr>
            </tbody>
          </table>
        </div>
      </div>

      <div class="card">
        <div class="card-title"><h3>当日盈亏拆解</h3><span class="small muted">{{ formatDateTime(pnlBucket.bucketStart) }}</span></div>
        <div class="table-scroll">
          <table class="data">
            <thead><tr><th>标的</th><th>期初市值</th><th>期末市值</th><th>买入</th><th>卖出</th><th>汇兑</th><th>盈亏</th></tr></thead>
            <tbody>
              <tr v-for="item in pnlItems" :key="String(item.assetId)">
                <td>{{ item.symbol }}</td>
                <td class="num">{{ formatMoney(item.beginMv) }}</td>
                <td class="num">{{ formatMoney(item.endMv) }}</td>
                <td class="num">{{ formatMoney(item.buyCash) }}</td>
                <td class="num">{{ formatMoney(item.sellCash) }}</td>
                <td class="num">{{ formatMoney(item.fxPnl) }}</td>
                <td class="num" :class="pnlClass(item.pnl)">{{ formatMoney(item.pnl) }}</td>
              </tr>
              <tr v-if="!pnlItems.length"><td colspan="7" class="empty">当日暂无分项</td></tr>
            </tbody>
          </table>
        </div>
        <div class="pager">
          <span>服务端分项合计 {{ formatMoney(pnlBucket.sumItemsPnl) }} · 区间盈亏 {{ formatMoney(pnlBucket.periodPnl) }}</span>
          <span>{{ pnlBucket.passed === true ? '口径通过' : '口径不通过' }}</span>
        </div>
      </div>
    </section>

    <section class="card mb">
      <div class="card-title"><h3>收益日历</h3><span class="small muted">按财务日落格</span></div>
        <div class="calendar-head">
          <el-button size="small" @click="shiftMonth(-1)">上月</el-button>
          <strong>{{ calendarTitle }}</strong>
          <el-button size="small" @click="shiftMonth(1)">下月</el-button>
        </div>
        <div class="calendar-grid">
          <div v-for="day in 42" :key="day" class="calendar-cell" :class="{ outside: calendarCells[day - 1]?.outside }">
            <div class="small">{{ calendarCells[day - 1]?.label ?? '' }}</div>
            <strong v-if="calendarCells[day - 1]?.pnl !== undefined" class="num" :class="Number(calendarCells[day - 1]?.pnl) > 0 ? 'pos' : 'neg'">
              {{ formatMoney(calendarCells[day - 1]?.pnl) }}
            </strong>
          </div>
      </div>
    </section>

    <section class="card mt">
      <div class="card-title">
        <div>
          <h3>持仓分布</h3>
          <div class="small muted">按市值折算人民币，占比合计 100%</div>
        </div>
        <div class="dist-head">
          <button type="button" class="dist-toggle" :aria-expanded="distOpen ? 'true' : 'false'" @click="toggleDist">
            <svg viewBox="0 0 44 44" aria-hidden="true">
              <circle cx="22" cy="22" r="18" fill="none" stroke="#E6E8DF" stroke-width="6" />
              <circle v-for="seg in miniSegments" :key="seg.key" cx="22" cy="22" :r="MINI_R" fill="none"
                :stroke="seg.tone" stroke-width="6" :stroke-dasharray="seg.dash" :stroke-dashoffset="seg.off"
                :transform="'rotate(-90 22 22)'" />
            </svg>
            <span class="dist-toggle-txt">
              <b>{{ distOpen ? '收起分布' : '展开分布' }}</b>
              <span>{{ distMiniSub }}</span>
            </span>
          </button>
          <RouterLink class="dist-detail-btn" to="/assets">查看持仓明细</RouterLink>
        </div>
      </div>

      <div v-if="distOpen && distRows.length" class="dist-viz" :class="{ dim: Boolean(hoverKey) }">
        <div class="dv-ring">
          <svg viewBox="0 0 216 216" role="img" aria-label="持仓市值分布">
            <circle v-for="seg in ringSegments" :key="seg.key" class="seg" :class="{ on: seg.key === hoverKey }"
              cx="108" cy="108" :r="RING_R" fill="none" :stroke="seg.tone" stroke-width="26"
              :stroke-dasharray="seg.dash" :stroke-dashoffset="seg.off" :transform="'rotate(-90 108 108)'"
              @mouseenter="setHover(seg.key)" @mouseleave="setHover(null)" />
          </svg>
          <div class="dv-center">
            <template v-if="hoverRow">
              <span class="dv-lab">{{ hoverRow.name }}</span>
              <b>{{ formatShare(hoverRow.share) }}</b>
              <span class="dv-note">{{ hoverRow.mv == null ? '—' : formatNumber(hoverRow.mv, 0) + ' 元' }}</span>
            </template>
            <template v-else>
              <span class="dv-lab">持仓市值</span>
              <b>{{ distTotalWan }}</b>
              <span class="dv-note">共 {{ distCount }} 只标的</span>
            </template>
          </div>
        </div>
        <div class="dv-legend">
          <div v-for="row in distRows" :key="row.key" class="dv-item" :class="{ on: row.key === hoverKey }"
            @mouseenter="setHover(row.key)" @mouseleave="setHover(null)">
            <i class="dv-sw" :style="{ background: row.tone }" />
            <div class="dv-nm"><b>{{ row.name }}</b><span>{{ row.sub }}</span></div>
            <div class="dv-pct">{{ formatShare(row.share) }}</div>
            <div class="dv-track"><i :style="{ width: trackWidth(row), background: row.tone }" /></div>
          </div>
        </div>
      </div>

      <div class="table-scroll" @mouseleave="distOpen && setHover(null)">
        <table class="data">
          <thead><tr><th>资产</th><th>市值</th><th>占比</th><th>浮动盈亏</th><th>今日</th></tr></thead>
          <tbody>
            <tr v-for="row in distRows" :key="row.key"
              :class="{ 'dist-row-on': row.key === hoverKey, 'dist-row-off': Boolean(hoverKey) && row.key !== hoverKey }"
              @mouseenter="distOpen && setHover(row.key)">
              <td>
                <div class="dist-name">
                  <i class="dist-dot" :style="{ background: row.tone }" />
                  <span :class="{ muted: row.kind === 'OTHERS' }">{{ row.name }}</span>
                </div>
                <div class="dist-sub">{{ row.sub }}</div>
              </td>
              <td class="num">{{ formatMoney(row.mv) }}</td>
              <td>
                <span class="dist-bar-cell">
                  <span class="dist-bar"><i :style="{ width: barWidth(row), background: row.tone }" /></span>
                  <span>{{ formatShare(row.share) }}</span>
                </span>
              </td>
              <td class="num" :class="pnlClass(row.pnl)">{{ signedMoney(row.pnl) }}</td>
              <td class="num" :class="pnlClass(row.today)">{{ signedMoney(row.today) }}</td>
            </tr>
            <tr v-if="!distRows.length"><td colspan="5" class="empty">暂无持仓</td></tr>
          </tbody>
        </table>
      </div>
    </section>

    <EntryDetailDialog v-model="entryDialog.visible" :source="entryDialog.source" :id="entryDialog.id" @refreshed="load" />
    <CalibrationDialog v-model="calibrationDialog" @refreshed="load" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import CalibrationDialog from '../components/CalibrationDialog.vue';
import EntryDetailDialog from '../components/EntryDetailDialog.vue';
import CandlestickChart from '../components/CandlestickChart.vue';
import LineChart from '../components/LineChart.vue';
import MetricCard from '../components/MetricCard.vue';
import { assetApi, dashboardApi, ledgerApi, marketApi } from '../api/endpoints';
import {
  errorMessage as getErrorMessage,
  formatDateTime,
  formatMoney,
  formatNumber,
  localDate,
  toArray,
  toRecord
} from '../utils/format';

const range = ref('30D');
const granularity = ref('1H');
const chartAssetId = ref(0);
const chartCurrency = ref('CNY');
const chartMetric = ref<'BOTH' | 'CANDLE' | 'MV'>('BOTH');

const RANGE_OPTIONS = [
  { value: '7D', label: '7 日' },
  { value: '30D', label: '30 日' },
  { value: '90D', label: '90 日' },
  { value: '1Y', label: '1 年' },
  { value: 'ALL', label: '全部' }
] as const;
const GRANULARITY_BASE = [
  { value: '1H', label: '1 小时' },
  { value: '4H', label: '4 小时' },
  { value: 'DAY', label: '日终' }
] as const;
const METRIC_OPTIONS = [
  { value: 'BOTH', label: '价格 + 市值' },
  { value: 'CANDLE', label: '仅 K 线' },
  { value: 'MV', label: '持仓市值' }
] as const;
const rangeOptions = [...RANGE_OPTIONS];
const metricOptions = [...METRIC_OPTIONS];

/* 长窗口 + 小时桶会产生数千个稀疏点，只能压缩成右侧一条竖线；前端先阻止这种不可读组合。 */
const intradayEnabled = computed(() => range.value === '7D' || range.value === '30D');
const granularityOptions = computed(() => GRANULARITY_BASE.map(option => ({
  ...option,
  disabled: !intradayEnabled.value && option.value !== 'DAY'
})));

function setRange(value: typeof RANGE_OPTIONS[number]['value']): void {
  range.value = value;
  if (!intradayEnabled.value && granularity.value !== 'DAY') granularity.value = 'DAY';
  void loadChart();
}

function setGranularity(value: typeof GRANULARITY_BASE[number]['value']): void {
  granularity.value = value;
  void loadChart();
}
const loading = ref(false);
let loadSequence = 0;
let overviewSequence = 0;
const errorMessage = ref('');
const chartErrorMessage = ref('');
const summary = ref<Record<string, any>>({});
const curve = ref<Record<string, any>>({});
const kline = ref<Record<string, any>>({});
const pnlDetail = ref<Record<string, any>>({});
const assetsResult = ref<Record<string, any>>({});
const returnsResult = ref<Record<string, any>>({});
const todayEntriesResult = ref<Record<string, any>>({});
const operationsResult = ref<Record<string, any>>({});
const calibrationDialog = ref(false);
const calendarMonth = ref(new Date());
const entryDialog = reactive<{ visible: boolean; source: string; id?: number | null }>({
  visible: false,
  source: 'TRADE',
  id: null
});

const valuesByCurrency = computed(() => toArray<Record<string, any>>(summary.value.valuesByCurrency));
const assets = computed(() => toArray<Record<string, any>>(assetsResult.value.items));
const curveCurrencies = computed(() => valuesByCurrency.value.map(item => String(item.currency)).filter(Boolean));

/* 设计 §2.2：Top 持仓平铺为快捷筛选；剩余标的收进“更多标的”，避免横向溢出。 */
const SCOPE_VISIBLE_COUNT = 5;
const visibleScopeChips = computed(() => {
  const distributionChips = distRows.value
    .filter(row => row.kind === 'ASSET' && Number(row.key) > 0)
    .slice(0, SCOPE_VISIBLE_COUNT)
    .map(row => ({ id: Number(row.key), name: row.name, share: row.share }));
  if (distributionChips.length) return distributionChips;
  return assets.value.slice(0, SCOPE_VISIBLE_COUNT).map(item => ({
    id: Number(item.id),
    name: String(item.name ?? item.symbol ?? '—'),
    share: null as number | null
  }));
});
const overflowScopeAssets = computed(() => {
  const visibleIds = new Set(visibleScopeChips.value.map(item => item.id));
  return assets.value.filter(item => !visibleIds.has(Number(item.id)));
});
const moreAssetId = computed<number | undefined>({
  get: () => overflowScopeAssets.value.some(item => Number(item.id) === chartAssetId.value)
    ? chartAssetId.value : undefined,
  set: value => { if (value != null) chartAssetId.value = value; }
});

watch(assets, (items) => {
  if (chartAssetId.value > 0 && !items.some(item => Number(item.id) === chartAssetId.value)) {
    chartAssetId.value = 0;
  }
});
const curvePoints = computed(() => {
  if (chartAssetId.value > 0) return toArray<Record<string, any>>(curve.value.points);
  if (chartCurrency.value === 'ALL') return toArray<Record<string, any>>(curve.value.points);
  const series = toArray<Record<string, any>>(curve.value.series);
  return toArray<Record<string, any>>(series.find(item => String(item.currency) === chartCurrency.value)?.points);
});
const klineBars = computed(() => toArray<Record<string, any>>(kline.value.bars));
const priceSamples = computed(() => klineBars.value.filter(bar =>
  ['open', 'high', 'low', 'close'].every(key => bar[key] != null && Number.isFinite(Number(bar[key])))).slice(-3));
const showCandlestick = computed(() => chartAssetId.value > 0
  && chartMetric.value !== 'MV' && priceSamples.value.length >= 3);
const showSparsePrice = computed(() => chartAssetId.value > 0
  && chartMetric.value === 'CANDLE' && !showCandlestick.value);
const calibrations = computed(() => toArray<Record<string, any>>(curve.value.calibrations));
const visibleCalibrations = computed(() => calibrations.value.filter(item => item.reverted !== true));
const chartOperations = computed(() => toArray<Record<string, any>>(toRecord(operationsResult.value).items));
/* 设计 §2.2：分币种曲线画 valueCny（共用 CNY 金额轴），组合合并线与 ASSET_MV 画 value。 */
const curveYKey = computed(() => (chartAssetId.value === 0 && chartCurrency.value !== 'ALL' ? 'valueCny' : 'value'));
const selectedAsset = computed(() => assets.value.find(item => Number(item.id) === chartAssetId.value) ?? null);
const chartTitle = computed(() => {
  if (chartAssetId.value > 0) {
    const asset = selectedAsset.value;
    return asset ? `${asset.name} · ${asset.symbol}` : '单标的走势';
  }
  return chartCurrency.value === 'ALL' ? '组合累计盈亏走势' : `${chartCurrency.value} 累计盈亏走势`;
});
const curveCoverage = computed(() => {
  const points = curvePoints.value;
  const key = curveYKey.value;
  const valid = points.filter(item => {
    const raw = item[key];
    if (raw === null || raw === undefined || raw === '') return false;
    return Number.isFinite(Number(raw));
  }).length;
  return { total: points.length, valid };
});
const sparseSamples = computed(() => curvePoints.value.filter(item => {
  const raw = item[curveYKey.value];
  return raw !== null && raw !== undefined && raw !== '' && Number.isFinite(Number(raw));
}).slice(-3));
const chartSubtitle = computed(() => {
  if (chartAssetId.value > 0) {
    const priceLimitNote = range.value === 'ALL' && chartMetric.value !== 'MV' ? ' · 最多最近 500 根' : '';
    if (showSparsePrice.value) return `价格 K 线${priceLimitNote}`;
    if (chartMetric.value === 'BOTH' && !showCandlestick.value) return '价格行情不足 · 显示持仓市值';
    if (chartMetric.value === 'MV' || !showCandlestick.value) return '持仓市值 · CNY';
    if (chartMetric.value === 'CANDLE') return `价格 K 线${priceLimitNote}`;
    return `价格 K 线与持仓市值${priceLimitNote}`;
  }
  return '按估值时点折 CNY · 缺失时段以虚线延续';
});
const todayEntries = computed(() => toArray<Record<string, any>>(todayEntriesResult.value.items));
const todaySummary = computed(() => toRecord(todayEntriesResult.value.summary));
const pnlBucket = computed(() => toArray<Record<string, any>>(pnlDetail.value.buckets)[0] ?? {});
const pnlItems = computed(() => toArray<Record<string, any>>(pnlBucket.value.items));
function pnlClass(value: unknown): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed === 0) return '';
  return parsed > 0 ? 'pos' : 'neg';
}

/* 持仓分布：环形图 + 明细表，前 8 与其余项（口径同 /assets?include=distribution）。 */
const DIST_TONES = ['#E4572E', '#DFA521', '#86A831', '#2FA3A0', '#4FA8D8', '#2E7FD1', '#8B6BB1', '#D96C9B'];
const DIST_REST_TONE = '#C6C0B1';
const RING_R = 94; // (216 - 26) / 2 - 1
const MINI_R = 18; // (44 - 6) / 2 - 1

interface DistRow {
  key: string;
  kind: 'ASSET' | 'OTHERS';
  name: string;
  sub: string;
  mv: number | null;
  share: number | null;
  pnl: number | null;
  today: number | null;
  count: number;
  tone: string;
}

const distOpen = ref(true);
const hoverKey = ref<string | null>(null);

function toNumberOrNull(value: unknown): number | null {
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : null;
}

const distRows = computed<DistRow[]>(() => {
  return toArray<Record<string, any>>(assetsResult.value.distribution).map((item, index) => {
    const kind = String(item.kind ?? 'ASSET').toUpperCase() === 'OTHERS' ? 'OTHERS' : 'ASSET';
    const weight = item.weight == null ? null : toNumberOrNull(item.weight);
    const count = toNumberOrNull(item.count) ?? 1;
    return {
      key: kind === 'OTHERS' ? '__others' : String(item.assetId ?? item.symbol ?? index),
      kind,
      name: String((kind === 'OTHERS' ? item.label : item.name) ?? item.symbol ?? '—'),
      sub: kind === 'OTHERS' ? '按市值降序，不逐行列出' : String(item.symbol ?? ''),
      mv: toNumberOrNull(item.marketValueCny),
      share: weight == null ? null : weight * 100,
      pnl: toNumberOrNull(item.floatingPnlCny),
      today: toNumberOrNull(item.todayPnlCny),
      count: count > 0 ? count : 1,
      tone: kind === 'OTHERS' ? DIST_REST_TONE : (DIST_TONES[index] ?? DIST_REST_TONE)
    };
  });
});
const distTotalMv = computed(() => distRows.value.reduce((sum, row) => sum + (row.mv ?? 0), 0));
const distCount = computed(() => distRows.value.reduce((sum, row) => sum + row.count, 0));
const distTotalWan = computed(() => (distTotalMv.value / 10000).toFixed(2) + ' 万');
const distMiniSub = computed(() => (distTotalMv.value / 10000).toFixed(2) + ' 万 · ' + distCount.value + ' 只');
const hoverRow = computed(() => distRows.value.find(row => row.key === hoverKey.value) ?? null);

function buildSegments(rows: Array<{ key: string; share: number | null; tone: string }>,
                       radius: number, gap: number): Array<{ key: string; tone: string; dash: string; off: string }> {
  const circumference = 2 * Math.PI * radius;
  let acc = 0;
  return rows
    .filter(row => (row.share ?? 0) > 0)
    .map(row => {
      const length = Math.max((row.share as number) / 100 * circumference - gap, 0.5);
      const segment = {
        key: row.key,
        tone: row.tone,
        dash: length.toFixed(2) + ' ' + (circumference - length).toFixed(2),
        off: acc === 0 ? '0' : (-acc).toFixed(2)
      };
      acc += (row.share as number) / 100 * circumference;
      return segment;
    });
}

const ringSegments = computed(() => buildSegments(distRows.value, RING_R, 1.8));
const miniSegments = computed(() => {
  const rows = distRows.value.slice(0, 3).map((row, index) => ({ ...row, tone: DIST_TONES[index] ?? row.tone }));
  const restShare = distRows.value.slice(3).reduce((sum, row) => sum + (row.share ?? 0), 0);
  if (restShare > 0.01) rows.push({ ...rows[0], key: '__mini_rest', share: restShare, tone: '#C4C8BA' });
  return buildSegments(rows, MINI_R, 1.6);
});

function setHover(key: string | null): void {
  hoverKey.value = key;
}

function toggleDist(): void {
  distOpen.value = !distOpen.value;
  if (!distOpen.value) setHover(null);
}

function formatShare(share: number | null): string {
  return share == null ? '—' : share.toFixed(1) + '%';
}

function trackWidth(row: DistRow): string {
  return Math.max(row.share ?? 0, 0.6).toFixed(1) + '%';
}

function barWidth(row: DistRow): string {
  return (row.share == null ? 0 : Math.max(row.share, 0.8)).toFixed(1) + '%';
}

function signedMoney(value: unknown): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed === 0) return formatMoney(value);
  return (parsed > 0 ? '+' : '') + formatMoney(value);
}
const runStatus = computed(() => {
  const valuation = toRecord(summary.value.valuation);
  const catchup = String(valuation.catchupStatus ?? 'IDLE');
  const pending = Number(valuation.pending ?? 0);
  const failed = Number(valuation.failed ?? 0);
  if (catchup === 'PARTIAL') return '启动补偿部分完成';
  if (pending > 0) return '等待下一整点';
  if (failed > 0) return '部分取价失败';
  return catchup === 'DONE' ? '运行正常' : '尚未估值';
});
const calendarTitle = computed(() => calendarMonth.value.toLocaleDateString('zh-CN', { year: 'numeric', month: 'long' }));
const calendarCells = computed(() => {
  const first = new Date(calendarMonth.value.getFullYear(), calendarMonth.value.getMonth(), 1);
  const start = new Date(first);
  start.setDate(1 - first.getDay());
  const result: Array<{ label: number; outside: boolean; pnl?: unknown }> = [];
  const asOf = summary.value.asOf ? localDate(new Date(String(summary.value.asOf))) : localDate();
  const daily = new Map<string, unknown>();
  for (const item of toArray<Record<string, any>>(toRecord(returnsResult.value.buckets).items)) {
    const date = String(item.businessDate ?? item.bucketStart ?? '').slice(0, 10);
    if (!date || date > asOf || item.hasData !== true) continue;
    daily.set(date, item.dailyPnl);
  }
  for (let index = 0; index < 42; index += 1) {
    const date = new Date(start);
    date.setDate(start.getDate() + index);
    result.push({
      label: date.getDate(),
      outside: date.getMonth() !== first.getMonth(),
      pnl: daily.get(localDate(date))
    });
  }
  return result;
});

function shiftMonth(delta: number): void {
  const next = new Date(calendarMonth.value);
  next.setMonth(next.getMonth() + delta);
  calendarMonth.value = next;
}

async function load(): Promise<void> {
  await Promise.all([loadOverviewData(), loadChart()]);
}

async function loadOverviewData(): Promise<void> {
  const sequence = ++overviewSequence;
  errorMessage.value = '';
  const today = localDate();
  const monthStart = localDate(new Date(calendarMonth.value.getFullYear(), calendarMonth.value.getMonth(), 1));
  const monthEnd = localDate(new Date(calendarMonth.value.getFullYear(), calendarMonth.value.getMonth() + 1, 0));
  try {
    const [summaryResult, pnlResult, assetsData, returnsData, entriesResult] = await Promise.all([
      dashboardApi.summary(),
      dashboardApi.pnlDetail(today),
      assetApi.list({ include: 'distribution', status: 'ACTIVE', holding: 'RELATED', pageNo: 1, pageSize: 100 }),
      dashboardApi.returnsSummary({ from: monthStart, to: monthEnd, granularity: 'DAY', pageNo: 1, pageSize: 100 }),
      ledgerApi.entries({ from: today, to: today, limit: 20 })
    ]);
    if (sequence !== overviewSequence) return;
    summary.value = summaryResult;
    pnlDetail.value = pnlResult;
    assetsResult.value = assetsData;
    returnsResult.value = returnsData;
    todayEntriesResult.value = entriesResult;
  } catch (error) {
    if (sequence === overviewSequence) errorMessage.value = getErrorMessage(error, '总览数据加载失败');
  }
}

async function loadChart(): Promise<void> {
  const sequence = ++loadSequence;
  const assetId = chartAssetId.value;
  const selectedRange = range.value;
  const selectedGranularity = granularity.value;
  loading.value = true;
  chartErrorMessage.value = '';
  curve.value = {};
  kline.value = {};
  operationsResult.value = {};
  try {
    const curveQuery = assetId > 0
      ? { type: 'ASSET_MV', assetId, range: selectedRange, granularity: selectedGranularity }
      : {
          type: 'CUM_PNL',
          groupBy: chartCurrency.value === 'ALL' ? undefined : 'CURRENCY',
          range: selectedRange,
          granularity: selectedGranularity
        };
    const [curveResult, klineResult, operationsData] = await Promise.all([
      dashboardApi.curves(curveQuery),
      assetId > 0
        ? marketApi.kline({
            assetId,
            interval: selectedGranularity === 'DAY' ? '1D' : selectedGranularity,
            ...(selectedRange === 'ALL'
              ? { limit: 500 }
              : { from: `${operationsRangeStart(selectedRange)}T00:00:00` })
          })
        : Promise.resolve({}),
      dashboardApi.operations({
        from: operationsRangeStart(selectedRange),
        to: localDate(),
        granularity: selectedGranularity,
        types: assetId > 0 ? 'BUY,SELL' : 'BUY,SELL,DEPOSIT,WITHDRAW',
        ...(assetId > 0 ? { assetId } : {})
      })
    ]);
    if (sequence !== loadSequence) return;
    curve.value = curveResult;
    kline.value = klineResult ?? {};
    operationsResult.value = operationsData ?? {};
  } catch (error) {
    if (sequence === loadSequence) chartErrorMessage.value = getErrorMessage(error, '走势数据加载失败');
  } finally {
    if (sequence === loadSequence) loading.value = false;
  }
}

function openEntry(item: Record<string, any>): void {
  entryDialog.source = String(item.source ?? 'TRADE');
  entryDialog.id = Number(item.id);
  entryDialog.visible = true;
}

function openOperation(row: Record<string, any>): void {
  const entryId = Number(row.entryId ?? row.id);
  if (Number.isFinite(entryId) && entryId > 0) {
    entryDialog.source = String(row.source ?? 'TRADE');
    entryDialog.id = entryId;
    entryDialog.visible = true;
  }
}

function operationsRangeStart(selectedRange: string): string {
  const days = selectedRange === '7D' ? 7 : selectedRange === '30D' ? 30 : selectedRange === '90D' ? 90 : selectedRange === '1Y' ? 365 : 0;
  if (!days) return '2000-01-01';
  const start = new Date();
  start.setDate(start.getDate() - days);
  return localDate(start);
}

function openCalibration(): void {
  calibrationDialog.value = true;
}

watch(calendarMonth, () => {
  void loadOverviewData();
});

watch([chartAssetId, chartCurrency], () => {
  void loadChart();
});

onMounted(() => {
  void load();
});
</script>

<style scoped>
/* 总览顶部 · 压缩布局与指标 */
.overview-header {
  display: flex;
  align-items: baseline;
  gap: 14px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.overview-header p {
  margin: 0;
  color: var(--ink-3);
  font-size: 13px;
}
.overview-metrics {
  display: grid;
  grid-template-columns: minmax(280px, 1.45fr) repeat(3, minmax(0, 1fr));
  gap: 12px;
  align-items: stretch;
}
.overview-metrics > .card {
  display: flex;
  flex-direction: column;
  min-height: 154px;
}
.overview-metrics .currency-card {
  padding: 14px 15px;
}
.currency-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 8px;
}
.currency-head .metric-label {
  margin-bottom: 0;
}
.currency-total {
  display: flex;
  align-items: baseline;
  gap: 6px;
  color: var(--ink-3);
  font-size: 12px;
  white-space: nowrap;
}
.currency-total strong {
  color: var(--ink);
  font-size: 16px;
}
.currency-card .table-scroll {
  flex: 1;
  min-height: 0;
}
.currency-card table.data {
  font-size: 12px;
  background: #fff;
  border: 1px solid var(--rule);
  border-radius: var(--r);
  overflow: hidden;
}
.currency-card table.data th,
.currency-card table.data td {
  padding: 5px 8px;
  white-space: nowrap;
}
.currency-card table.data th:first-child,
.currency-card table.data td:first-child {
  width: 56px;
}
.currency-card table.data th:nth-child(n+2),
.currency-card table.data td:nth-child(n+2) {
  text-align: right;
}
.metric-card {
  padding: 14px 15px;
}
.metric-card :deep(.metric-label) {
  margin-bottom: 10px;
}
.metric-card :deep(.metric-value) {
  margin-top: auto;
  font-size: 28px;
  line-height: 1.1;
}
.metric-card :deep(.status-value) {
  margin-top: auto;
  font-size: 18px;
  line-height: 1.25;
  font-weight: 600;
}
.metric-card :deep(.metric-hint) {
  margin-top: 7px;
  font-size: 12px;
  line-height: 1.4;
}
.chart-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.chart-heading {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.chart-heading h3 {
  margin: 0;
  font-size: 16px;
  line-height: 1.4;
}
.chart-heading p {
  margin: 0;
  color: var(--ink-3);
  font-size: 12px;
}
.chart-controls {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 0 0 auto;
}

/* 筛选与图型各占一侧，窄屏自然换行。 */
.chart-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px 24px;
  min-width: 0;
  padding: 10px 0;
  border-top: 1px solid var(--rule);
  border-bottom: 1px solid var(--rule);
  flex-wrap: wrap;
}
.chart-view-controls {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.scope-currency-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--ink-3);
  font-size: 12px;
  white-space: nowrap;
}
.scope-currency {
  width: 96px;
  flex: 0 0 auto;
}
.scope-chips {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 2px;
  min-width: 0;
}
.scope-chip {
  display: inline-flex;
  align-items: baseline;
  gap: 5px;
  flex: 0 0 auto;
  max-width: 190px;
  padding: 6px 10px;
  border: 0;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.3;
  cursor: pointer;
  transition: border-color 0.16s ease, color 0.16s ease;
}
.scope-chip span {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.scope-chip small {
  color: inherit;
  opacity: 0.72;
  font-family: "Cascadia Mono", Consolas, monospace;
  font-size: 11px;
}
.scope-chip:hover {
  color: var(--ink);
}
.scope-chip.active {
  border-bottom-color: var(--ink);
  color: var(--ink);
  font-weight: 600;
}
.scope-more {
  width: 116px;
  flex: 0 0 auto;
}
.control-seg {
  display: inline-flex;
  overflow: hidden;
  border: 1px solid #d9dcd2;
  border-radius: 3px;
  background: #fbfbf7;
}
.control-seg button {
  padding: 5px 10px;
  border: 0;
  background: transparent;
  color: #55604f;
  font-family: "Cascadia Mono", Consolas, monospace;
  font-size: 12px;
  line-height: 1.3;
  cursor: pointer;
  transition: background-color 0.16s ease, color 0.16s ease;
}
.control-seg button + button {
  border-left: 1px solid #d9dcd2;
}
.control-seg button:hover:not(:disabled):not([aria-pressed="true"]) {
  background: #f1f2ea;
  color: #33413b;
}
.control-seg button[aria-pressed="true"] {
  background: #171a17;
  color: #f7f7f2;
  font-weight: 600;
}
.control-seg button:disabled {
  color: #a7aea3;
  background: #f3f4ef;
  cursor: not-allowed;
}
.control-seg button:focus-visible {
  outline: 2px solid #171a17;
  outline-offset: -2px;
}
.scope-chip:focus-visible {
  outline: 2px solid var(--ink);
  outline-offset: -2px;
}
.chart-data-note {
  display: flex;
  gap: 8px;
  margin: 12px 0 4px;
  color: var(--ink-3);
  font-size: 11px;
}
.chart-data-note span + span::before {
  content: '·';
  margin-right: 8px;
}
.chart-help {
  margin-top: 6px;
  color: var(--ink-3);
  font-size: 11px;
  text-align: right;
}
.chart-loading {
  display: grid;
  min-height: 180px;
  place-items: center;
  color: var(--ink-3);
  font-size: 13px;
}
.chart-error { color: var(--up); }
.sparse-state {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  min-height: 190px;
  padding: 24px;
  margin-top: 12px;
  border: 1px solid var(--rule);
  border-radius: 4px;
  background: #f7f8f2;
}
.sparse-intro { max-width: 360px; }
.sparse-eyebrow {
  color: var(--out);
  font-size: 11px;
  letter-spacing: .08em;
}
.sparse-intro h4 { margin-top: 6px; font-size: 17px; }
.sparse-intro p { margin: 6px 0 0; color: var(--ink-3); font-size: 12px; }
.sparse-actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 16px; }
.sparse-actions button {
  padding: 6px 10px;
  border: 1px solid #d9dcd2;
  border-radius: 3px;
  background: var(--sheet);
  color: var(--ink);
  font-size: 12px;
  cursor: pointer;
}
.sparse-actions button:hover { background: #ecefe5; }
.sparse-actions button:focus-visible { outline: 2px solid var(--ink); outline-offset: 2px; }
.sparse-samples { display: flex; gap: 8px; flex-wrap: wrap; justify-content: flex-end; }
.sparse-sample {
  display: grid;
  gap: 3px;
  min-width: 142px;
  padding: 11px 14px;
  border: 1px solid var(--rule);
  border-radius: 4px;
  background: var(--sheet);
}
.sparse-sample span, .sparse-sample small { color: var(--ink-3); font-size: 11px; }
.sparse-sample strong { font-size: 17px; font-weight: 600; }
@media (max-width: 760px) {
  .chart-head { gap: 12px; }
  .chart-toolbar { align-items: flex-start; }
  .scope-chips { width: 100%; }
  .chart-view-controls { width: 100%; }
  .sparse-state { align-items: flex-start; flex-direction: column; }
  .sparse-samples { justify-content: flex-start; }
}
@media (max-width: 1180px) {
  .overview-metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .overview-metrics > .card {
    min-height: 148px;
  }
}
@media (max-width: 680px) {
  .overview-metrics {
    grid-template-columns: 1fr;
  }
}

/* 收益日历 */
.calendar-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 10px;
}
.calendar-grid {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 6px;
}
.calendar-cell {
  min-height: 58px;
  padding: 6px 8px;
  border: 1px solid var(--rule);
  border-radius: var(--r);
  background: #fff;
}
.calendar-cell.outside {
  color: var(--ink-3);
  background: var(--wash);
}
.calendar-cell strong {
  display: block;
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.2;
}
/* 持仓分布 · 头部操作 */
.dist-head { display: flex; align-items: center; gap: 10px; flex: none; }
.dist-toggle {
  display: flex; align-items: center; gap: 8px; padding: 2px 8px 2px 2px;
  background: transparent; border: 1px solid transparent; border-radius: 4px; cursor: pointer;
  transition: border-color .15s ease, background .15s ease;
}
.dist-toggle:hover { border-color: var(--rule-2); background: #f6f6f0; }
.dist-toggle[aria-expanded="true"] { border-color: var(--rule-2); background: #f0f1e8; }
.dist-toggle svg { display: block; width: 40px; height: 40px; flex: none; }
.dist-toggle-txt { text-align: left; line-height: 1.32; }
.dist-toggle-txt b { display: block; font-size: 12px; font-weight: 600; color: var(--ink); letter-spacing: .02em; }
.dist-toggle-txt span { display: block; font-family: "Cascadia Mono", Consolas, monospace; font-size: 11px; color: var(--ink-3); white-space: nowrap; }
.dist-detail-btn {
  display: inline-flex; align-items: center; padding: 4px 12px; font-size: 12px; color: var(--ink-2);
  border: 1px solid var(--rule-2); border-radius: 4px; background: transparent; white-space: nowrap;
}
.dist-detail-btn:hover { color: var(--ink); border-color: var(--ink-3); }

/* 持仓分布 · 环形图与图例 */
.dist-viz {
  display: grid; grid-template-columns: 236px minmax(0, 1fr); gap: 26px; align-items: center;
  padding: 18px 0 16px; border-top: 1px solid var(--rule); margin-top: 2px;
}
.dv-ring { position: relative; width: 216px; height: 216px; justify-self: center; }
.dv-ring svg { display: block; width: 100%; height: 100%; overflow: visible; }
.dv-ring circle.seg { stroke-width: 26; transition: stroke-width .18s ease, opacity .18s ease; }
.dv-center {
  position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center;
  text-align: center; pointer-events: none; padding: 0 44px;
}
.dv-center .dv-lab {
  font-size: 11px; color: var(--ink-3); letter-spacing: .02em; line-height: 1.3;
  max-width: 100%; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}
.dv-center b { font-family: "Cascadia Mono", Consolas, monospace; font-weight: 600; font-size: 16px; font-variant-numeric: tabular-nums; margin-top: 3px; line-height: 1.2; }
.dv-center .dv-note { font-family: "Cascadia Mono", Consolas, monospace; font-size: 11px; color: var(--ink-3); margin-top: 3px; }
.dv-legend {
  display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 1px;
  background: var(--rule); border: 1px solid var(--rule); border-radius: 3px; overflow: hidden;
}
.dv-item {
  display: grid; grid-template-columns: 8px minmax(0, 1fr) auto; grid-template-rows: auto auto;
  align-items: center; gap: 2px 9px; background: var(--sheet); padding: 8px 11px 9px;
  transition: background .15s ease, opacity .15s ease;
}
.dv-sw { grid-row: 1; width: 8px; height: 8px; border-radius: 50%; }
.dv-nm { grid-row: 1; min-width: 0; line-height: 1.35; }
.dv-nm b { display: block; font-size: 12px; font-weight: 500; color: var(--ink); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.dv-nm span {
  display: block; font-family: "Cascadia Mono", Consolas, monospace; font-size: 11px; color: var(--ink-3);
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}
.dv-pct { grid-row: 1; font-family: "Cascadia Mono", Consolas, monospace; font-size: 12px; font-variant-numeric: tabular-nums; color: var(--ink-2); }
.dv-track { grid-column: 1 / -1; grid-row: 2; height: 4px; background: #f0f1e6; margin-top: 5px; overflow: hidden; }
.dv-track i { display: block; height: 100%; min-width: 3px; }
.dv-legend .dv-item:last-child:nth-child(odd) { grid-column: 1 / -1; }
.dv-item.on { background: #fff1dc; }
.dv-item.on .dv-nm b { font-weight: 600; }
.dv-item.on .dv-pct { color: var(--ink); }
.dist-viz.dim .dv-item:not(.on) { opacity: .55; }
.dist-viz.dim circle.seg:not(.on) { opacity: .82; }
.dist-viz.dim circle.seg.on { stroke-width: 30; }

/* 持仓分布 · 明细表 */
.dist-name { display: flex; align-items: center; gap: 8px; }
.dist-dot { display: inline-block; width: 7px; height: 7px; border-radius: 50%; flex: none; }
.dist-sub { font-family: "Cascadia Mono", Consolas, monospace; font-size: 11px; color: var(--ink-3); padding-left: 15px; }
.dist-bar { display: inline-block; width: 84px; height: 5px; background: #f0f1e6; border-radius: 2.5px; overflow: hidden; vertical-align: middle; }
.dist-bar i { display: block; height: 100%; min-width: 3px; border-radius: 2px; }
.dist-bar-cell { display: flex; align-items: center; gap: 9px; }
.dist-bar-cell > span:last-child { font-family: "Cascadia Mono", Consolas, monospace; font-size: 12px; color: var(--ink-2); min-width: 38px; text-align: right; }
tbody tr { transition: opacity .15s ease; }
tr.dist-row-on td { background: #fff1dc; }
tr.dist-row-off td { opacity: .5; }
</style>












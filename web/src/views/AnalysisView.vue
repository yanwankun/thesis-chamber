<template>
  <div v-loading="loading" class="page analysis-page">
    <header class="analysis-header">
      <div class="analysis-heading">
        <span class="eyebrow">PORTFOLIO / ANALYTICS</span>
        <h1>收益与资产变化</h1>
        <p>把资产规模、今日收益、小时波动和持仓贡献放在同一条时间线上。</p>
      </div>
      <div class="header-actions">
        <div class="range-switch" role="group" aria-label="趋势区间">
          <button
            v-for="option in RANGE_OPTIONS"
            :key="option.value"
            type="button"
            :aria-pressed="selectedRange === option.value"
            @click="selectedRange = option.value"
          >
            {{ option.label }}
          </button>
        </div>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </header>

    <el-alert
      v-if="errorMessage"
      type="error"
      show-icon
      :closable="false"
      :title="errorMessage"
      class="analysis-alert"
    />
    <div v-else-if="qualityNotice" class="quality-notice" role="status">
      <span class="quality-dot"></span>
      <span>{{ qualityNotice }}</span>
    </div>

    <section class="snapshot-band" aria-label="组合概览">
      <div class="snapshot-primary">
        <span class="snapshot-label">当前总资产</span>
        <strong class="snapshot-value num">{{ money(summary.totalValueCny, 'CNY') }}</strong>
        <div class="snapshot-change" :class="pnlClass(summary.dailyPnl)">
          <span>{{ signedMoney(summary.dailyPnl) }}</span>
          <span>{{ signedPercent(summary.dailyPnlRate) }}</span>
          <small>今日</small>
        </div>
        <div class="snapshot-meta">
          <span>截至 {{ formatDateTime(summary.asOf) }}</span>
          <span>{{ dataStatusLabel }}</span>
        </div>
      </div>
      <div class="snapshot-metric">
        <span>今日收益</span>
        <strong class="num" :class="pnlClass(summary.dailyPnl)">{{ signedMoney(summary.dailyPnl) }}</strong>
        <small>已剔除外部资金进出</small>
      </div>
      <div class="snapshot-metric">
        <span>今日净流入</span>
        <strong class="num">{{ signedMoney(summary.netCashFlowToday) }}</strong>
        <small>入金与出金的净额</small>
      </div>
      <div class="snapshot-metric">
        <span>持仓浮盈</span>
        <strong class="num" :class="pnlClass(summary.holdingPnl)">{{ signedMoney(summary.holdingPnl) }}</strong>
        <small>当前持仓未实现部分</small>
      </div>
    </section>

    <section class="analysis-grid">
      <article class="panel trend-panel">
        <div class="panel-head">
          <div>
            <span class="section-kicker">{{ selectedRangeLabel }}</span>
            <h2>{{ chartTitle }}</h2>
          </div>
        </div>

        <div v-if="chartSlots.length" class="bar-scroll">
          <div class="bar-chart" :style="{ minWidth: chartMinWidth }">
            <div class="bar-axis" aria-hidden="true">
              <div class="bar-axis-plot">
                <span
                  v-for="tick in axisTicks"
                  :key="tick.label"
                  class="bar-axis-tick num"
                  :style="{ top: tick.top }"
                >{{ tick.label }}</span>
              </div>
            </div>
            <div class="bar-grid" aria-hidden="true">
              <span v-for="tick in axisTicks" :key="'grid-' + tick.label" :style="{ top: tick.top }"></span>
            </div>
            <div
              v-for="(row, index) in chartSlots"
              :key="row.key"
              class="bar-item"
              :title="row.tooltip"
            >
              <span v-if="row.value != null" class="bar-tooltip num" :class="pnlClass(row.value)">
                {{ signedMoney(row.value) }}
              </span>
              <div class="bar-plot">
                <span class="bar-zero"></span>
                <span
                  v-if="row.value != null"
                  class="bar-fill"
                  :class="pnlClass(row.value)"
                  :style="{ height: barHeight(row.value) }"
                ></span>
              </div>
              <span class="bar-label">{{ shouldShowLabel(index) ? row.label : '' }}</span>
            </div>
          </div>
        </div>
        <div v-else class="panel-empty">
          <strong>所选区间还没有可用的收益时点</strong>
          <span>扩大时间范围，或查看下方今日小时数据。</span>
        </div>

        <div class="chart-total-row">
          <span>区间合计</span>
          <strong class="num" :class="pnlClass(periodPnl)">{{ signedMoney(periodPnl) }}</strong>
        </div>

        <div class="trend-foot">
          <span>{{ chartCaption }}</span>
          <span>估值覆盖 {{ coverageLabel }}</span>
          <span>对账 {{ summary.reconcileStatus ?? '—' }}</span>
        </div>
      </article>

      <aside class="panel brief-panel">
        <div class="panel-head">
          <div>
            <span class="section-kicker">自动摘要</span>
            <h2>本期发生了什么</h2>
          </div>
          <span class="mode-badge">规则生成</span>
        </div>

        <div class="brief-list">
          <div class="brief-row">
            <span>最佳时点</span>
            <strong class="num" :class="pnlClass(bestRow?.value)">{{ bestRow ? signedMoney(bestRow.value) : '—' }}</strong>
            <small>{{ bestRow?.fullLabel ?? '暂无数据' }}</small>
          </div>
          <div class="brief-row">
            <span>最大回撤时点</span>
            <strong class="num" :class="pnlClass(worstRow?.value)">{{ worstRow ? signedMoney(worstRow.value) : '—' }}</strong>
            <small>{{ worstRow?.fullLabel ?? '暂无数据' }}</small>
          </div>
          <div class="brief-row">
            <span>主要贡献</span>
            <strong>{{ topAsset?.symbol ?? '—' }}</strong>
            <small>{{ topAsset ? signedMoney(topAsset.pnl) + ' · ' + signedPercent(topAsset.pnlRate) : '暂无区间归因' }}</small>
          </div>
        </div>

        <div class="ai-context">
          <div class="ai-context-head">
            <span class="context-signal"></span>
            <strong>AI 分析上下文</strong>
          </div>
          <div class="context-grid">
            <span>资产时点<strong>{{ periodRows.length }}</strong></span>
            <span>小时记录<strong>{{ hourlyRows.length }}</strong></span>
            <span>标的归因<strong>{{ assetRows.length }}</strong></span>
          </div>
          <p>{{ contextMessage }}</p>
        </div>
      </aside>
    </section>

    <section class="detail-grid">
      <article class="panel">
        <div class="panel-head compact">
          <div>
            <span class="section-kicker">今日</span>
            <h2>小时收益</h2>
          </div>
          <span class="panel-note">{{ hourlyRows.length }} 个记录</span>
        </div>
        <div class="table-scroll hour-table">
          <table class="data">
            <thead>
              <tr><th>时间</th><th>本小时收益</th><th>外部资金</th><th>状态</th></tr>
            </thead>
            <tbody>
              <tr v-for="row in hourlyRows" :key="row.key">
                <td class="num">{{ row.time }}</td>
                <td class="num" :class="pnlClass(row.value)">
                  {{ row.value == null ? '—' : signedMoney(row.value) }}
                </td>
                <td class="num">{{ signedMoney(row.flow) }}</td>
                <td><span class="status-tag" :class="row.tone">{{ row.status }}</span></td>
              </tr>
              <tr v-if="!hourlyRows.length">
                <td colspan="4" class="empty">今日暂无小时估值记录</td>
              </tr>
            </tbody>
          </table>
        </div>
      </article>

      <article class="panel">
        <div class="panel-head compact">
          <div>
            <span class="section-kicker">{{ selectedRangeLabel }}</span>
            <h2>资产贡献</h2>
          </div>
          <RouterLink to="/returns" class="panel-link">收益明细 ›</RouterLink>
        </div>
        <div class="table-scroll asset-table">
          <table class="data">
            <thead>
              <tr><th>资产</th><th>期末市值</th><th>区间收益</th><th>收益率</th></tr>
            </thead>
            <tbody>
              <tr v-for="row in assetRows" :key="row.assetId">
                <td>
                  <RouterLink class="asset-cell" :to="'/assets/' + row.assetId">
                    <strong>{{ row.symbol }}</strong>
                    <small>{{ row.name }}</small>
                  </RouterLink>
                </td>
                <td class="num">{{ money(row.endMv, 'CNY') }}</td>
                <td class="num" :class="pnlClass(row.pnl)">{{ signedMoney(row.pnl) }}</td>
                <td class="num">{{ signedPercent(row.pnlRate) }}</td>
              </tr>
              <tr v-if="!assetRows.length">
                <td colspan="4" class="empty">所选区间暂无资产归因</td>
              </tr>
            </tbody>
          </table>
        </div>
      </article>
    </section>

    <section class="context-band">
      <div>
        <span class="section-kicker">分析数据</span>
        <h2>为后续建议准备的结构化输入</h2>
      </div>
      <div class="context-items">
        <span><i></i>交易与现金流水</span>
        <span><i></i>小时资产快照</span>
        <span><i></i>资产收益归因</span>
        <span><i></i>缺失与沿用标记</span>
      </div>
      <p>当前页面只整理事实，不生成买卖建议。</p>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { Refresh } from '@element-plus/icons-vue';
import { ApiError } from '../api/client';
import { assetApi, dashboardApi } from '../api/endpoints';
import {
  errorMessage as getErrorMessage,
  formatDate,
  formatDateTime,
  formatMoney,
  formatPercent,
  localDate,
  toArray,
  toRecord
} from '../utils/format';

type RangeKey = 'TODAY' | '7D' | '30D' | '90D';

interface ChartRow {
  key: string;
  label: string;
  fullLabel: string;
  value: number | null;
  tooltip: string;
}

interface HourRow {
  key: string;
  time: string;
  value: number | null;
  flow: number | null;
  status: string;
  tone: string;
}

interface AssetRow {
  assetId: number;
  symbol: string;
  name: string;
  endMv: number | null;
  pnl: number | null;
  pnlRate: number | null;
}

const RANGE_OPTIONS: Array<{ value: RangeKey; label: string }> = [
  { value: 'TODAY', label: '今日' },
  { value: '7D', label: '7 日' },
  { value: '30D', label: '30 日' },
  { value: '90D', label: '90 日' }
];

const selectedRange = ref<RangeKey>('7D');
const loading = ref(false);
const errorMessage = ref('');
const summary = ref<Record<string, any>>({});
const periodResult = ref<Record<string, any>>({});
const hourlyResult = ref<Record<string, any>>({});
const assetResult = ref<Record<string, any>>({});
let loadSequence = 0;
let retryTimer: number | null = null;
let retryRequested = false;

const selectedRangeLabel = computed(() =>
  RANGE_OPTIONS.find(item => item.value === selectedRange.value)?.label ?? '')
;
const periodRows = computed(() =>
  toArray<Record<string, any>>(toRecord(periodResult.value.buckets).items))
;
const hourlyRawRows = computed(() =>
  toArray<Record<string, any>>(toRecord(hourlyResult.value.buckets).items))
;
const assetRawRows = computed(() =>
  toArray<Record<string, any>>(toRecord(assetResult.value.items).items))
;

function toNumberOrNull(value: unknown): number | null {
  if (value === null || value === undefined || value === '') return null;
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : null;
}

function rangeStart(days: number): string {
  const date = new Date();
  date.setDate(date.getDate() - days + 1);
  return localDate(date);
}

function rangeQuery(): { from: string; to: string } {
  const to = localDate();
  if (selectedRange.value === 'TODAY') return { from: to, to };
  if (selectedRange.value === '7D') return { from: rangeStart(7), to };
  if (selectedRange.value === '30D') return { from: rangeStart(30), to };
  return { from: rangeStart(90), to };
}

function chartLabel(value: unknown): string {
  const date = new Date(String(value ?? ''));
  if (Number.isNaN(date.getTime())) return '—';
  if (selectedRange.value === 'TODAY') {
    return String(date.getHours()).padStart(2, '0') + ':00';
  }
  return `${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

function chartFullLabel(value: unknown): string {
  return selectedRange.value === 'TODAY' ? formatDateTime(value) : formatDate(value);
}

const chartRows = computed<ChartRow[]>(() => periodRows.value
  .map((row, index) => {
    const rawValue = selectedRange.value === 'TODAY' ? row.hourPnl : row.dailyPnl;
    const value = toNumberOrNull(rawValue);
    const bucketStart = row.bucketStart ?? row.businessDate;
    return {
      key: String(bucketStart ?? index),
      label: chartLabel(bucketStart),
      fullLabel: chartFullLabel(bucketStart),
      value,
      tooltip: `${chartFullLabel(bucketStart)} · ${value == null ? '无收益数据' : signedMoney(value)}`
    };
  })
  .filter(row => row.value != null)
);

/* 多日视图保留完整日期槽位：有数据的柱落在真实日期上，缺失日期只留空位（不补零）。
   TODAY 视图仍只画有快照的小时，不虚构休市时点。 */
const chartSlots = computed<ChartRow[]>(() => {
  if (selectedRange.value === 'TODAY') return chartRows.value;
  const byDate = new Map(chartRows.value.map(row => [String(row.key).slice(0, 10), row]));
  const range = rangeQuery();
  const cursor = new Date(range.from + 'T00:00:00');
  const end = new Date(range.to + 'T00:00:00');
  const slots: ChartRow[] = [];
  while (!Number.isNaN(cursor.getTime()) && cursor <= end) {
    const date = localDate(cursor);
    const actual = byDate.get(date);
    slots.push(actual ?? {
      key: date,
      label: chartLabel(date + 'T00:00:00'),
      fullLabel: formatDate(date + 'T00:00:00'),
      value: null,
      tooltip: `${date} · 无收益数据`
    });
    cursor.setDate(cursor.getDate() + 1);
  }
  return slots;
});

const periodPnl = computed(() => chartRows.value.reduce((sum, row) => sum + (row.value ?? 0), 0));
const bestRow = computed(() => chartRows.value.reduce<ChartRow | null>(
  (best, row) => best == null || (row.value ?? 0) > (best.value ?? 0) ? row : best, null));
const worstRow = computed(() => chartRows.value.reduce<ChartRow | null>(
  (worst, row) => worst == null || (row.value ?? 0) < (worst.value ?? 0) ? row : worst, null));
const maxAbsPnl = computed(() => Math.max(1, ...chartRows.value.map(row => Math.abs(row.value ?? 0))));
// 纵轴取“整洁”上限，柱高与刻度共用同一分母，避免刻度和图形错位。
const axisMax = computed(() => {
  const magnitude = Math.pow(10, Math.floor(Math.log10(maxAbsPnl.value)));
  const step = magnitude / 2;
  return Math.ceil(maxAbsPnl.value / step) * step;
});
const axisTicks = computed(() => [1, 0.5, 0, -0.5, -1].map(ratio => ({
  label: compactMoney(axisMax.value * ratio),
  top: (50 - ratio * 50) + '%'
})));
const chartMinWidth = computed(() => Math.max(620, chartSlots.value.length * 34) + 'px');
const chartTitle = computed(() =>
  selectedRange.value === 'TODAY' ? '今日收益节奏' : `${selectedRangeLabel.value}收益节奏`);
const chartCaption = computed(() =>
  selectedRange.value === 'TODAY' ? '按小时展示，缺失时点不补零' : '按日展示，缺失日期不补零');

function barHeight(value: number | null): string {
  if (value == null || value === 0) return '2px';
  return Math.max(1, Math.abs(value) / axisMax.value * 50) + '%';
}

function shouldShowLabel(index: number): boolean {
  const row = chartSlots.value[index];
  if (!row || row.value == null) return false;
  if (chartSlots.value.length <= 12) return true;
  const step = Math.ceil(chartSlots.value.length / 10);
  return index % step === 0 || index === chartSlots.value.length - 1;
}

const hourlyRows = computed<HourRow[]>(() => {
  const byHour = new Map<string, Record<string, any>>();
  for (const row of hourlyRawRows.value) {
    const key = String(row.bucketStart ?? '');
    if (key) byHour.set(key.slice(0, 13), row);
  }
  return [...byHour.values()]
    .sort((left, right) => String(right.bucketStart).localeCompare(String(left.bucketStart)))
    .map(row => {
      const value = toNumberOrNull(row.hourPnl);
      return {
        key: String(row.bucketStart),
        time: formatDateTime(row.bucketStart),
        value,
        flow: toNumberOrNull(row.netCashFlow),
        status: value == null ? '待补全' : '已估值',
        tone: value == null ? 'pending' : 'ready'
      };
    });
});

const assetRows = computed<AssetRow[]>(() => assetRawRows.value.map(row => ({
  assetId: Number(row.assetId),
  symbol: String(row.symbol ?? '—'),
  name: String(row.name ?? ''),
  endMv: toNumberOrNull(row.endMv ?? row.currentMarketValueCny),
  pnl: toNumberOrNull(row.pnl),
  pnlRate: toNumberOrNull(row.pnlRate)
})).filter(row => Number.isFinite(row.assetId) && row.assetId > 0));

const topAsset = computed(() => assetRows.value
  .filter(row => row.pnl != null)
  .sort((left, right) => Math.abs(right.pnl ?? 0) - Math.abs(left.pnl ?? 0))[0] ?? null);

const valuation = computed(() => toRecord(summary.value.valuation));
const valuationCoverage = computed(() => toRecord(valuation.value.coverage));
const coverageLabel = computed(() => formatPercent(valuationCoverage.value.rate));
const failedCount = computed(() => Number(valuation.value.failed ?? 0));
const pendingCount = computed(() => Number(valuation.value.pending ?? 0));
const staleAssets = computed(() => toArray(summary.value.staleAssets));

const dataStatusLabel = computed(() => {
  if (failedCount.value > 0) return '部分数据待修复';
  if (pendingCount.value > 0) return '数据正在更新';
  if (staleAssets.value.length > 0) return '含沿用价格';
  return '数据完整';
});

const qualityNotice = computed(() => {
  if (failedCount.value > 0) return `今日有 ${failedCount.value} 项估值未完成，收益可能暂不完整。`;
  if (staleAssets.value.length > 0) return `当前有 ${staleAssets.value.length} 项资产沿用最近有效价格。`;
  return '';
});

const contextMessage = computed(() => {
  const missing = failedCount.value + pendingCount.value;
  if (!chartRows.value.length) return '当前区间缺少完整的收益时点，暂时无法形成可靠摘要。';
  if (missing > 0) return '数据已可用于展示，但需要补齐缺失估值后再进入 AI 决策。';
  return '收益、资产和资金变化已按同一时间范围整理，可供后续分析使用。';
});

function compactMoney(value: unknown): string {
  const parsed = toNumberOrNull(value);
  if (parsed == null) return '—';
  const sign = parsed > 0 ? '+' : '';
  if (Math.abs(parsed) >= 10000) return sign + (parsed / 10000).toFixed(1) + '万';
  return sign + parsed.toFixed(0);
}

function money(value: unknown, currency?: string): string {
  return formatMoney(value, currency);
}

function signedMoney(value: unknown): string {
  const parsed = toNumberOrNull(value);
  if (parsed == null) return '—';
  return (parsed > 0 ? '+' : '') + formatMoney(value);
}

function signedPercent(value: unknown): string {
  const parsed = toNumberOrNull(value);
  if (parsed == null) return '—';
  return (parsed > 0 ? '+' : '') + formatPercent(value);
}

function pnlClass(value: unknown): string {
  const parsed = toNumberOrNull(value);
  if (parsed == null || parsed === 0) return '';
  return parsed > 0 ? 'positive' : 'negative';
}

function shouldRetry(error: unknown): boolean {
  if (!(error instanceof ApiError)) return true;
  return !error.isSessionError && (error.httpStatus === 0 || error.httpStatus >= 500);
}

function retryNow(): void {
  if (!retryRequested || document.visibilityState !== 'visible') return;
  if (retryTimer !== null) {
    window.clearTimeout(retryTimer);
    retryTimer = null;
  }
  void load();
}

function scheduleRetry(): void {
  if (retryTimer !== null || document.visibilityState === 'hidden') return;
  retryTimer = window.setTimeout(() => {
    retryTimer = null;
    void load();
  }, 5000);
}

async function load(): Promise<void> {
  const sequence = ++loadSequence;
  retryRequested = false;
  if (retryTimer !== null) {
    window.clearTimeout(retryTimer);
    retryTimer = null;
  }
  const range = rangeQuery();
  const granularity = selectedRange.value === 'TODAY' ? 'HOUR' : 'DAY';
  loading.value = true;
  errorMessage.value = '';
  try {
    const [summaryData, periodData, hourlyData, assetsData] = await Promise.all([
      dashboardApi.summary(),
      dashboardApi.returnsSummary({ ...range, granularity, pageNo: 1, pageSize: 100 }),
      dashboardApi.returnsSummary({ from: localDate(), to: localDate(), granularity: 'HOUR', pageNo: 1, pageSize: 100 }),
      dashboardApi.assetSummary({ ...range, pageNo: 1, pageSize: 50, sort: 'absPnl_desc' })
    ]);
    if (sequence !== loadSequence) return;
    summary.value = summaryData;
    periodResult.value = periodData;
    hourlyResult.value = hourlyData;
    assetResult.value = assetsData;
  } catch (error) {
    if (sequence === loadSequence) {
      errorMessage.value = getErrorMessage(error, '分析数据加载失败');
      if (shouldRetry(error)) {
        retryRequested = true;
        scheduleRetry();
      }
    }
  } finally {
    if (sequence === loadSequence) loading.value = false;
  }
}

watch(selectedRange, () => {
  void load();
});

onMounted(() => {
  void load();
});

document.addEventListener('visibilitychange', retryNow);

onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', retryNow);
  if (retryTimer !== null) {
    window.clearTimeout(retryTimer);
    retryTimer = null;
  }
});
</script>

<style scoped>
.analysis-page {
  --panel: #fbfbf7;
  --panel-soft: #f4f5ee;
  --accent: #b48a2d;
  --positive: #b44235;
  --negative: #2f6b55;
  max-width: 1480px;
}

.analysis-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 24px;
  margin-bottom: 20px;
  flex-wrap: wrap;
}

.analysis-heading {
  max-width: 720px;
}

.eyebrow,
.section-kicker {
  display: block;
  color: var(--accent);
  font-family: "Cascadia Mono", Consolas, monospace;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.12em;
  line-height: 1.4;
  text-transform: uppercase;
}

.analysis-heading h1 {
  margin-top: 4px;
  font-size: 28px;
  line-height: 1.2;
}

.analysis-heading p {
  margin: 7px 0 0;
  color: var(--ink-3);
  font-size: 13px;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.range-switch {
  display: inline-flex;
  overflow: hidden;
  border: 1px solid var(--rule-2);
  border-radius: 5px;
  background: var(--sheet);
}

.range-switch button {
  min-width: 56px;
  height: 34px;
  padding: 0 12px;
  border: 0;
  background: transparent;
  color: var(--ink-2);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.range-switch button + button {
  border-left: 1px solid var(--rule);
}

.range-switch button[aria-pressed="true"] {
  background: var(--ink);
  color: #fff;
  font-weight: 600;
}

.range-switch button:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: -2px;
}

.analysis-alert {
  margin-bottom: 14px;
}

.quality-notice {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 34px;
  margin-bottom: 12px;
  padding: 6px 10px;
  border-left: 2px solid var(--accent);
  background: #f6f0dd;
  color: #6d5721;
  font-size: 12px;
}

.quality-dot,
.context-signal {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--accent);
  flex: none;
}

.snapshot-band {
  display: grid;
  grid-template-columns: minmax(300px, 1.6fr) repeat(3, minmax(150px, 1fr));
  margin-bottom: 16px;
  border-top: 1px solid var(--rule-2);
  border-bottom: 1px solid var(--rule-2);
  background: var(--panel);
}

.snapshot-primary,
.snapshot-metric {
  min-width: 0;
  padding: 20px 22px;
}

.snapshot-primary {
  border-right: 1px solid var(--rule);
  background: #f8f7f0;
}

.snapshot-metric {
  display: flex;
  flex-direction: column;
  justify-content: center;
  border-right: 1px solid var(--rule);
}

.snapshot-metric:last-child {
  border-right: 0;
}

.snapshot-label,
.snapshot-metric > span {
  color: var(--ink-3);
  font-size: 12px;
}

.snapshot-value {
  display: block;
  margin-top: 7px;
  font-size: clamp(28px, 3vw, 42px);
  font-weight: 650;
  line-height: 1.08;
}

.snapshot-change {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-top: 8px;
  font-family: "Cascadia Mono", Consolas, monospace;
  font-size: 15px;
  font-weight: 600;
}

.snapshot-change small {
  color: var(--ink-3);
  font-family: inherit;
  font-size: 11px;
  font-weight: 400;
}

.snapshot-meta {
  display: flex;
  gap: 12px;
  margin-top: 14px;
  color: var(--ink-3);
  font-size: 11px;
  flex-wrap: wrap;
}

.snapshot-metric strong {
  margin-top: 10px;
  font-size: 21px;
  line-height: 1.2;
}

.snapshot-metric small {
  margin-top: 7px;
  color: var(--ink-3);
  font-size: 11px;
  line-height: 1.45;
}

.positive {
  color: var(--positive);
}

.negative {
  color: var(--negative);
}

.analysis-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(280px, 340px);
  gap: 16px;
  margin-bottom: 16px;
}

.panel {
  min-width: 0;
  border: 1px solid var(--rule);
  border-radius: 8px;
  background: var(--panel);
  padding: 18px;
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 18px;
  margin-bottom: 14px;
}

.panel-head.compact {
  align-items: center;
  margin-bottom: 10px;
}

.panel-head h2 {
  margin-top: 3px;
  font-size: 17px;
  line-height: 1.35;
}

.chart-total-row {
  display: flex;
  align-items: baseline;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 8px;
}

.chart-total-row span {
  color: var(--ink-3);
  font-size: 11px;
}

.chart-total-row strong {
  font-size: 18px;
}

.bar-scroll {
  width: 100%;
  overflow-x: auto;
  overflow-y: hidden;
  padding: 4px 0 0;
}

.bar-chart {
  --plot-top: 44px;
  --plot-bottom: 22px;
  position: relative;
  display: flex;
  align-items: flex-end;
  gap: 5px;
  height: 220px;
  padding: 20px 8px 0;
}

.bar-axis {
  position: sticky;
  left: 0;
  z-index: 2;
  display: grid;
  grid-template-rows: 18px 154px 22px;
  flex: 0 0 58px;
  width: 58px;
  background: var(--panel);
}

.bar-axis-plot {
  position: relative;
  grid-row: 2;
  border-right: 1px solid var(--rule);
}

.bar-axis-tick {
  position: absolute;
  right: 7px;
  transform: translateY(-50%);
  color: var(--ink-3);
  font-size: 10px;
  white-space: nowrap;
}

.bar-grid {
  position: absolute;
  top: var(--plot-top);
  right: 8px;
  bottom: var(--plot-bottom);
  left: 66px;
  pointer-events: none;
}

.bar-grid span {
  position: absolute;
  left: 0;
  right: 0;
  height: 1px;
  background: var(--rule);
  opacity: 0.55;
}

.bar-item {
  position: relative;
  display: grid;
  grid-template-rows: 18px 154px 22px;
  flex: 1 1 0;
  min-width: 24px;
  color: var(--ink-3);
}

.bar-tooltip {
  position: relative;
  z-index: 3;
  opacity: 0;
  align-self: start;
  padding: 1px 4px;
  border-radius: 3px;
  background: var(--sheet);
  text-align: center;
  font-size: 10px;
  transition: opacity 0.15s ease;
  white-space: nowrap;
}

.bar-item:hover .bar-tooltip {
  opacity: 1;
}

.bar-plot {
  position: relative;
  align-self: stretch;
}

.bar-zero {
  position: absolute;
  top: 50%;
  left: 0;
  right: 0;
  height: 1px;
  background: var(--rule);
}

.bar-fill {
  position: absolute;
  left: 50%;
  width: min(18px, 70%);
  min-width: 4px;
  transform: translateX(-50%);
  border-radius: 2px 2px 0 0;
  transition: height 0.2s ease, opacity 0.15s ease;
}

.bar-fill:hover {
  opacity: 0.78;
}

.bar-fill.positive {
  bottom: 50%;
  background: var(--positive);
}

.bar-fill.negative {
  top: 50%;
  background: var(--negative);
  border-radius: 0 0 2px 2px;
}

.bar-label {
  align-self: center;
  text-align: center;
  font-family: "Cascadia Mono", Consolas, monospace;
  font-size: 10px;
  white-space: nowrap;
}

.trend-foot {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--rule);
  color: var(--ink-3);
  font-size: 11px;
  flex-wrap: wrap;
}

.panel-empty {
  display: grid;
  place-content: center;
  gap: 5px;
  min-height: 204px;
  border-top: 1px solid var(--rule);
  border-bottom: 1px solid var(--rule);
  color: var(--ink-3);
  text-align: center;
}

.panel-empty strong {
  color: var(--ink-2);
  font-weight: 500;
}

.panel-empty span {
  font-size: 12px;
}

.mode-badge,
.status-tag {
  display: inline-flex;
  align-items: center;
  min-height: 22px;
  padding: 2px 7px;
  border: 1px solid var(--rule-2);
  border-radius: 3px;
  color: var(--ink-3);
  font-size: 10px;
  white-space: nowrap;
}

.brief-list {
  display: grid;
}

.brief-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 3px 12px;
  padding: 13px 0;
  border-top: 1px solid var(--rule);
}

.brief-row > span {
  color: var(--ink-3);
  font-size: 12px;
}

.brief-row strong {
  font-size: 14px;
  font-weight: 600;
  text-align: right;
}

.brief-row small {
  grid-column: 1 / -1;
  color: var(--ink-3);
  font-size: 11px;
}

.ai-context {
  margin-top: 12px;
  padding: 14px;
  border: 1px solid #d7d3c1;
  border-radius: 5px;
  background: var(--panel-soft);
}

.ai-context-head {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
}

.context-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-top: 12px;
}

.context-grid span {
  display: grid;
  gap: 2px;
  color: var(--ink-3);
  font-size: 10px;
}

.context-grid strong {
  color: var(--ink);
  font-family: "Cascadia Mono", Consolas, monospace;
  font-size: 16px;
}

.ai-context p {
  margin: 11px 0 0;
  color: var(--ink-3);
  font-size: 11px;
  line-height: 1.55;
}

.detail-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 16px;
}

.panel-note,
.panel-link {
  color: var(--ink-3);
  font-size: 11px;
}

.panel-link:hover {
  color: var(--ink);
}

.hour-table,
.asset-table {
  max-height: 360px;
}

.hour-table table,
.asset-table table {
  min-width: 500px;
}

.status-tag.ready {
  border-color: #b8cbbf;
  color: var(--negative);
}

.status-tag.pending {
  border-color: #d9c69e;
  color: #805f1d;
}

.asset-cell {
  display: grid;
  gap: 1px;
}

.asset-cell strong {
  font-size: 12px;
}

.asset-cell small {
  overflow: hidden;
  color: var(--ink-3);
  font-size: 10px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.context-band {
  display: grid;
  grid-template-columns: minmax(220px, 0.8fr) minmax(320px, 1.4fr) auto;
  align-items: center;
  gap: 24px;
  padding: 18px 20px;
  border-top: 1px solid var(--rule-2);
  border-bottom: 1px solid var(--rule-2);
  background: #eeefe7;
}

.context-band h2 {
  margin-top: 3px;
  font-size: 16px;
}

.context-items {
  display: flex;
  align-items: center;
  gap: 8px 16px;
  flex-wrap: wrap;
}

.context-items span {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  color: var(--ink-2);
  font-size: 12px;
}

.context-items i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--negative);
}

.context-band p {
  margin: 0;
  color: var(--ink-3);
  font-size: 11px;
  text-align: right;
}

@media (max-width: 1180px) {
  .snapshot-band {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .snapshot-primary,
  .snapshot-metric {
    border-bottom: 1px solid var(--rule);
  }

  .snapshot-primary,
  .snapshot-metric:nth-child(2) {
    border-right: 1px solid var(--rule);
  }

  .snapshot-metric:nth-child(3) {
    border-right: 1px solid var(--rule);
  }

  .snapshot-metric:last-child {
    border-right: 0;
  }

  .analysis-grid {
    grid-template-columns: 1fr;
  }

  .context-band {
    grid-template-columns: 1fr;
  }

  .context-band p {
    text-align: left;
  }
}

@media (max-width: 820px) {
  .analysis-heading h1 {
    font-size: 24px;
  }

  .snapshot-band,
  .detail-grid {
    grid-template-columns: 1fr;
  }

  .snapshot-primary,
  .snapshot-metric {
    border-right: 0;
  }

  .snapshot-metric {
    border-bottom: 1px solid var(--rule);
  }

  .snapshot-metric:last-child {
    border-bottom: 0;
  }
}

@media (max-width: 560px) {
  .header-actions,
  .range-switch {
    width: 100%;
  }

  .range-switch button {
    flex: 1 1 0;
    min-width: 0;
    padding: 0 8px;
  }

  .panel {
    padding: 14px;
  }

  .snapshot-primary,
  .snapshot-metric {
    padding: 16px;
  }

  .snapshot-value {
    font-size: 30px;
  }

  .panel-head {
    align-items: flex-start;
  }

  .chart-total-row strong {
    font-size: 16px;
  }

  .bar-chart {
    --plot-top: 42px;
    height: 200px;
  }

  .bar-axis,
  .bar-item {
    grid-template-rows: 18px 136px 22px;
  }
}
</style>

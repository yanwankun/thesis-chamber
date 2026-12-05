<template>
  <div
      ref="container"
      class="chart-box"
      :style="{ height: chartHeight + 'px' }"
      @dblclick="resetView"
  >
    <div v-if="!hasData" class="chart-empty">暂无 K 线数据</div>
    <svg
      v-else
      :viewBox="`0 0 ${chartWidth} ${chartHeight}`"
      :style="{ height: chartHeight + 'px' }"
      class="candlestick-svg"
      :class="{ dragging: isDragging }"
      role="application"
      aria-label="K 线图，可左右拖动、滚轮缩放、双击复位"
      tabindex="0"
      @pointerdown="startPan"
      @pointermove="movePan"
      @pointerup="endPan"
      @pointercancel="endPan"
      @pointerleave="endPan"
      @keydown.left.prevent="panBy(-1)"
      @keydown.right.prevent="panBy(1)"
    >
      <g class="grid-lines">
        <line
          v-for="tick in priceTicks"
          :key="'price-grid-' + tick.value"
          :x1="plotLeft"
          :x2="plotRight"
          :y1="tick.y"
          :y2="tick.y"
        />
      </g>

      <!-- 双轴模式：左轴价格，右轴持仓市值（CNY）；仅 K 线时价格保持在右侧 -->
      <line v-if="hasSecondary" class="axis-line" :x1="plotLeft" :x2="plotLeft" :y1="plotTop" :y2="plotBottom" />

      <line class="axis-line" :x1="plotLeft" :x2="plotRight" :y1="plotBottom" :y2="plotBottom" />

      <g
        v-for="item in plotted"
        :key="item.key"
        class="candle"
        :class="{ 'candle-live': item.raw.live === true }"
        @click.stop="handleBarClick(item.raw)"
      >
        <line
          :x1="item.x"
          :y1="item.highY"
          :x2="item.x"
          :y2="item.lowY"
          :stroke="item.color"
          stroke-width="1"
        />
        <rect
          :x="item.x - item.width / 2"
          :y="Math.min(item.openY, item.closeY)"
          :width="item.width"
          :height="Math.max(1, Math.abs(item.closeY - item.openY))"
          :fill="item.color"
          :stroke="item.color"
          stroke-width="1"
          opacity="0.88"
        />
        <g v-if="item.raw.live === true" class="live-flag" pointer-events="none">
          <circle :cx="item.x" :cy="item.closeY" r="6.5" class="live-halo" />
          <circle :cx="item.x" :cy="item.closeY" r="3.2" class="live-dot" />
          <text
            :x="item.x"
            :y="Math.min(item.highY, item.closeY) - 10"
            text-anchor="middle"
          >实时</text>
        </g>
      </g>

      <!-- 最新价/收盘价：虚线横线 + 右轴价签（交易中显示实时价，休市显示最后收盘） -->
      <g
        v-if="lastPriceInfo && lastPriceInfo.y > plotTop && lastPriceInfo.y < plotBottom"
        class="last-price-layer"
        pointer-events="none"
      >
        <line :x1="plotLeft" :x2="plotRight" :y1="lastPriceInfo.y" :y2="lastPriceInfo.y" class="last-price-line" />
        <rect
          :x="plotRight + 4"
          :y="lastPriceInfo.tagTop"
          width="76"
          :height="lastPriceInfo.tagHeight"
          rx="3"
          class="price-tag-box"
        />
        <text
          :x="plotRight + 42"
          :y="lastPriceInfo.priceY"
          text-anchor="middle"
          class="last-price-text"
        >{{ formatAxisPrice(lastPriceInfo.price) }}</text>
        <text
          v-if="lastPriceInfo.remaining"
          :x="plotRight + 42"
          :y="lastPriceInfo.tagTop + 32"
          text-anchor="middle"
          class="countdown-text"
        >{{ lastPriceInfo.remaining }}</text>
      </g>

      <!-- 操作标记：从影线端点起引，同桶最多 3 个，其余聚合成 +N -->
      <g
        v-for="mark in operationMarks"
        :key="'op-' + mark.key"
        class="op-mark"
        :class="'op-' + mark.kind.toLowerCase()"
        @click.stop="emitOperation(mark.op)"
      >
        <circle :cx="mark.x" :cy="mark.y" r="8" />
        <text :x="mark.x" :y="mark.y + 3.5" text-anchor="middle">{{ mark.label }}</text>
      </g>
      <g v-for="mark in operationAggregates" :key="'op-agg-' + mark.key" class="op-aggregate">
        <rect :x="mark.x - 14" :y="mark.y - 9" width="28" height="18" rx="2" />
        <text :x="mark.x" :y="mark.y + 3.5" text-anchor="middle">+{{ mark.count }}</text>
      </g>

      <!-- 持仓市值折线：按各自有效时刻落在同一时间轴，缺失桶虚线延续 -->
      <g v-if="hasSecondary" class="secondary-layer">
        <polyline
          v-for="(segment, index) in secondaryCarrySegments"
          :key="'sec-carry-' + index"
          :points="segment.map(point => point.x + ',' + point.y).join(' ')"
          fill="none"
          class="secondary-line secondary-carry"
        />
        <polyline
          v-for="(segment, index) in secondarySegments"
          :key="'sec-line-' + index"
          :points="segment.map(point => point.x + ',' + point.y).join(' ')"
          fill="none"
          class="secondary-line"
        />
      </g>

      <!-- 布林带：上下轨间淡填充 + 三轨线，先画避免盖住蜡烛 -->
      <g v-if="showBoll" class="boll-layer" pointer-events="none">
        <polygon
          v-for="(points, index) in bollBandPolygons"
          :key="'boll-band-' + index"
          :points="points"
          class="boll-band"
        />
        <template v-for="line in bollLines" :key="'boll-' + line.key">
          <polyline
            v-for="(segment, segmentIndex) in line.segments"
            :key="line.key + '-' + segmentIndex"
            :points="segment.map(point => point.x + ',' + point.y).join(' ')"
            fill="none"
            :stroke="line.color"
            stroke-width="1"
            stroke-linejoin="round"
            stroke-linecap="round"
            opacity="0.9"
          />
        </template>
      </g>

      <!-- 主图均线：全量序列计算后切片，缺口处自然分段 -->
      <g v-if="showMa" class="ma-layer" pointer-events="none">
        <template v-for="line in maLines" :key="'ma-' + line.key">
          <polyline
            v-for="(segment, segmentIndex) in line.segments"
            :key="line.key + '-' + segmentIndex"
            :points="segment.map(point => point.x + ',' + point.y).join(' ')"
            fill="none"
            :stroke="line.color"
            stroke-width="1.3"
            stroke-linejoin="round"
            stroke-linecap="round"
          />
        </template>
      </g>

      <!-- 主图指标图例：悬停跟随当前桶，未悬停显示最新桶 -->
      <g v-if="hasData" class="ma-legend" pointer-events="none">
        <text v-if="showMa" :x="plotLeft + 6" :y="plotTop + 15">
          <tspan
            v-for="entry in maLegend"
            :key="entry.label"
            :fill="entry.color"
          >{{ entry.label }} {{ entry.text }}</tspan>
        </text>
        <text v-if="bollLegend" :x="plotLeft + 6" :y="showMa ? plotTop + 33 : plotTop + 15">
          <tspan :fill="bollLegend.color">{{ bollLegend.label }} {{ bollLegend.text }}</tspan>
        </text>
      </g>

      <!-- 副图成交量：红涨绿跌与蜡烛一致；无量资产或开关关闭时隐藏 -->
      <g v-if="volumePane" class="volume-layer">
        <line class="pane-divider" :x1="plotLeft" :x2="plotRight" :y1="volumeTop - 10" :y2="volumeTop - 10" />
        <line class="axis-line" :x1="plotLeft" :x2="plotRight" :y1="volumeBottom" :y2="volumeBottom" />
        <text class="pane-tag" :x="plotLeft + 2" :y="volumeTop - 14">量</text>
        <rect
          v-for="bar in volumeBars"
          :key="'vol-' + bar.key"
          :x="bar.x - bar.width / 2"
          :y="bar.y"
          :width="bar.width"
          :height="bar.height"
          :fill="bar.color"
          opacity="0.85"
        />
      </g>

      <!-- 技术指标副图：MACD 柱+双线 / KDJ 三线 / RSI 单线，参考虚线随类型切换 -->
      <g v-if="subPane" class="sub-indicator-layer">
        <line class="pane-divider" :x1="plotLeft" :x2="plotRight" :y1="subPane.top - 10" :y2="subPane.top - 10" />
        <line class="axis-line" :x1="plotLeft" :x2="plotRight" :y1="subPane.bottom" :y2="subPane.bottom" />
        <text class="pane-tag" :x="plotLeft + 2" :y="subPane.top - 14">{{ subSeries?.label }}</text>
        <line
          v-for="refLine in subRefLineYs"
          :key="'sub-ref-' + refLine.value"
          class="indicator-ref-line"
          :x1="plotLeft"
          :x2="plotRight"
          :y1="refLine.y"
          :y2="refLine.y"
        />
        <line
          v-if="subZeroY != null"
          class="indicator-zero-line"
          :x1="plotLeft"
          :x2="plotRight"
          :y1="subZeroY"
          :y2="subZeroY"
        />
        <rect
          v-for="bar in subBars"
          :key="'sub-bar-' + bar.key"
          :x="bar.x - bar.width / 2"
          :y="bar.y"
          :width="bar.width"
          :height="bar.height"
          :fill="bar.color"
          opacity="0.85"
        />
        <template v-for="line in subLineSegments" :key="'sub-' + line.key">
          <polyline
            v-for="(segment, segmentIndex) in line.segments"
            :key="line.key + '-' + segmentIndex"
            :points="segment.map(point => point.x + ',' + point.y).join(' ')"
            fill="none"
            :stroke="line.color"
            stroke-width="1.2"
            stroke-linejoin="round"
            stroke-linecap="round"
          />
        </template>
        <text v-if="subLegend" :x="plotLeft + 6" :y="subPane.top + 14" class="sub-legend">
          <tspan fill="#8a9088">{{ subLegend.label }}&#160;&#160;</tspan>
          <tspan
            v-for="part in subLegend.parts"
            :key="part.label"
            :fill="part.color"
          >{{ part.label }} {{ part.text }}</tspan>
        </text>
      </g>

      <g class="axis-labels">
        <text
          v-for="tick in priceTicks"
          :key="'price-label-' + tick.value"
          :x="hasSecondary ? plotLeft - 8 : plotRight + 8"
          :y="tick.y + 4"
          :text-anchor="hasSecondary ? 'end' : 'start'"
        >
          {{ formatAxisPrice(tick.value) }}
        </text>
        <template v-if="hasSecondary">
          <text
            v-for="tick in secondaryTicks"
            :key="'secondary-label-' + tick.value"
            :x="plotRight + 8"
            :y="tick.y + 4"
            text-anchor="start"
            class="secondary-label"
          >
            {{ formatAxisAmount(tick.value) }}
          </text>
        </template>
        <template v-if="volumePane">
          <text
            v-for="tick in volumeTicks"
            :key="'volume-label-' + tick.y"
            :x="plotRight + 8"
            :y="tick.y + 4"
            text-anchor="start"
            class="volume-label"
          >
            {{ formatAxisAmount(tick.value) }}
          </text>
        </template>
        <template v-if="subPane && subTicks.length">
          <text
            v-for="tick in subTicks"
            :key="'sub-label-' + tick.y"
            :x="plotRight + 8"
            :y="tick.y + 4"
            text-anchor="start"
            class="volume-label"
          >
            {{ formatSubValue(tick.value) }}
          </text>
        </template>
        <text
          v-for="tick in timeTicks"
          :key="'time-label-' + tick.key"
          :x="tick.x"
          :y="chartHeight - 12"
          text-anchor="middle"
        >
          {{ tick.label }}
        </text>
      </g>

      <g v-if="hovered" pointer-events="none">
        <line
          class="crosshair"
          :x1="hovered.x"
          :x2="hovered.x"
          :y1="plotTop"
          :y2="crossBottom"
        />
        <line
          class="crosshair"
          :x1="plotLeft"
          :x2="plotRight"
          :y1="hovered.closeY"
          :y2="hovered.closeY"
        />
        <line
          v-if="hovered.volumeY != null"
          class="crosshair"
          :x1="plotLeft"
          :x2="plotRight"
          :y1="hovered.volumeY"
          :y2="hovered.volumeY"
        />
        <g :transform="`translate(${hovered.tooltipX}, ${hovered.tooltipY})`">
          <rect class="tooltip-bg" :width="232" :height="hovered.secondaryValue == null ? 138 : 162" rx="5" />
          <text class="tooltip-title" x="10" y="20">{{ formatTooltipTime(hovered.raw) }}</text>
          <text x="10" y="42">开 {{ formatValue(hovered.open) }}</text>
          <text x="120" y="42">高 {{ formatValue(hovered.high) }}</text>
          <text x="10" y="62">低 {{ formatValue(hovered.low) }}</text>
          <text x="120" y="62">收 {{ formatValue(hovered.close) }}</text>
          <text x="10" y="84">涨 {{ formatSigned(hovered.changeAmount) }}</text>
          <text x="120" y="84">{{ formatPercent(hovered.changeRate) }}</text>
          <text x="10" y="104">振 {{ formatPercent(hovered.amplitude) }}</text>
          <text x="120" y="104">量 {{ formatVolume(hovered.volume) }}</text>
          <text x="10" y="124">额 {{ formatAxisAmount(hovered.amount) }}</text>
          <text v-if="hovered.secondaryValue != null" x="10" y="148" class="tooltip-secondary">
            市值 {{ formatValue(hovered.secondaryValue) }} CNY
          </text>
        </g>
      </g>
    </svg>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { toArray } from '../utils/format';
import { boll, kdj, macd, rsi, sma } from '../utils/indicators';

interface Candle {
  index: number;
  key: string;
  x: number;
  width: number;
  open: number;
  high: number;
  low: number;
  close: number;
  openY: number;
  closeY: number;
  highY: number;
  lowY: number;
  color: string;
  raw: Record<string, any>;
}

interface SecondaryPoint {
  index: number;
  x: number;
  y: number;
  value: number;
  raw: Record<string, any>;
  inferred: boolean;
}

interface IndicatorOptions {
  ma?: boolean;
  boll?: boolean;
  volume?: boolean;
  sub?: 'NONE' | 'MACD' | 'KDJ' | 'RSI';
}

const props = withDefaults(defineProps<{
  points: unknown;
  interval?: string;
  openKey?: string;
  highKey?: string;
  lowKey?: string;
  closeKey?: string;
  secondaryPoints?: unknown;
  secondaryYKey?: string;
  operations?: unknown;
  indicators?: IndicatorOptions;
  hasMoreOlder?: boolean;
  hasMoreNewer?: boolean;
}>(), {
  openKey: 'open',
  highKey: 'high',
  lowKey: 'low',
  closeKey: 'close',
  secondaryPoints: () => [],
  secondaryYKey: 'value',
  operations: () => [],
  indicators: () => ({}),
  hasMoreOlder: false,
  hasMoreNewer: false
});

const emit = defineEmits<{
  (e: 'bar', row: Record<string, any>): void;
  (e: 'operation', row: Record<string, any>): void;
  (e: 'need-more', payload: { direction: 'older' | 'newer' }): void;
}>();

const container = ref<HTMLElement | null>(null);
const chartWidth = ref(1000);
/* Pane 栈布局：主图常驻 + 可选成交量 + 可选技术指标副图；总高度随配置动态。 */
const MAIN_HEIGHT = 280;
const VOLUME_HEIGHT = 88;
const INDICATOR_HEIGHT = 96;
const PANE_GAP = 14;
const TIME_AXIS_HEIGHT = 42;
const plotTop = 18;
const MIN_VIEW_BARS = 20;
const MAX_VIEW_BARS = 200;
const DEFAULT_VIEW_BARS = 80;
const viewBars = ref(DEFAULT_VIEW_BARS);
const startIndex = ref(0);
const hoverIndex = ref<number | null>(null);
const isDragging = ref(false);
const dragStartX = ref(0);
const dragStartIndex = ref(0);
const lastDragEndedAt = ref(0);
let resizeObserver: ResizeObserver | null = null;

const rows = computed(() => toArray<Record<string, any>>(props.points));
const visibleCount = computed(() => Math.min(rows.value.length, viewBars.value));
const maxStart = computed(() => Math.max(0, rows.value.length - visibleCount.value));
const visibleRows = computed(() => rows.value.slice(startIndex.value, startIndex.value + visibleCount.value));

const numeric = (row: Record<string, any>, key: string): number | null => {
  const raw = row[key];
  if (raw === null || raw === undefined || raw === '') return null;
  const value = Number(raw);
  return Number.isFinite(value) ? value : null;
};

/* ===== 主图均线：基于全量收盘序列计算，避免可视窗口边界截断 ===== */
const MA_DEFS = [
  { key: 'MA5', period: 5, color: '#d97706' },
  { key: 'MA10', period: 10, color: '#7c3aed' },
  { key: 'MA20', period: 20, color: '#2563eb' }
];

/* 派生指标只在启用时计算；关闭开关不产生计算开销。 */
const indicatorOpts = computed<Required<IndicatorOptions>>(() => ({
  ma: props.indicators?.ma !== false,
  boll: props.indicators?.boll === true,
  volume: props.indicators?.volume !== false,
  sub: props.indicators?.sub ?? 'NONE'
}));
const showMa = computed(() => indicatorOpts.value.ma);
const showBoll = computed(() => indicatorOpts.value.boll);

const closeSeries = computed(() => rows.value.map(row => numeric(row, props.closeKey)));
const highSeries = computed(() => rows.value.map(row => numeric(row, props.highKey)));
const lowSeries = computed(() => rows.value.map(row => numeric(row, props.lowKey)));

const maFull = computed(() => {
  const result: Record<string, Array<number | null>> = {};
  for (const def of MA_DEFS) result[def.key] = sma(closeSeries.value, def.period);
  return result;
});

const bollFull = computed(() => showBoll.value ? boll(closeSeries.value, 20, 2) : []);
const macdFull = computed(() => indicatorOpts.value.sub === 'MACD'
  ? macd(closeSeries.value, 12, 26, 9)
  : { dif: [], dea: [], hist: [] });
const kdjFull = computed(() => indicatorOpts.value.sub === 'KDJ'
  ? kdj(highSeries.value, lowSeries.value, closeSeries.value, 9, 3, 3)
  : { k: [], d: [], j: [] });
const rsiFull = computed(() => indicatorOpts.value.sub === 'RSI'
  ? rsi(closeSeries.value, 14)
  : []);

const bounds = computed(() => {
  const values = visibleRows.value.flatMap(row => [
    numeric(row, props.highKey),
    numeric(row, props.lowKey),
    numeric(row, props.openKey),
    numeric(row, props.closeKey)
  ]).filter((value): value is number => value !== null);
  /* 均线/布林带平滑值可能越过当根高低点，bounds 一并纳入避免裁剪。 */
  const visibleEnd = startIndex.value + visibleCount.value;
  for (const def of MA_DEFS) {
    for (const value of maFull.value[def.key].slice(startIndex.value, visibleEnd)) {
      if (value !== null) values.push(value);
    }
  }
  if (showBoll.value) {
    for (const band of bollFull.value.slice(startIndex.value, visibleEnd)) {
      if (band.upper !== null) values.push(band.upper);
      if (band.lower !== null) values.push(band.lower);
    }
  }
  if (!values.length) return null;
  const rawMin = Math.min(...values);
  const rawMax = Math.max(...values);
  const span = rawMax === rawMin ? Math.max(Math.abs(rawMax), 1) : rawMax - rawMin;
  const padding = span * 0.08;
  return { min: rawMin - padding, max: rawMax + padding };
});

const hasData = computed(() => visibleRows.value.length > 0 && bounds.value !== null);
const crossesYear = computed(() => {
  const years = new Set(visibleRows.value
    .map(row => String(row.bucketStart ?? '').slice(0, 4))
    .filter(Boolean));
  return years.size > 1;
});

/* ===== 持仓市值副轴（双轴模式）：按时间对齐到 K 线桶 ===== */
const secondaryRows = computed(() => toArray<Record<string, any>>(props.secondaryPoints));

function parseTimeMillis(value: unknown): number | null {
  const text = String(value ?? '').trim();
  const match = text.match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?/);
  if (!match) return null;
  const date = new Date(
    Number(match[1]), Number(match[2]) - 1, Number(match[3]),
    Number(match[4]), Number(match[5]), Number(match[6] ?? '0')
  );
  return Number.isNaN(date.getTime()) ? null : date.getTime();
}

/* ===== 实时桶倒计时：与 MarketView.LIVE_BUCKET_MS 同口径，按周期长度算收线剩余时间 ===== */
const INTERVAL_MS: Record<string, number> = {
  '5M': 300_000, '1H': 3_600_000, '4H': 14_400_000, '1D': 86_400_000,
  '1M': 30 * 86_400_000, '1Y': 365 * 86_400_000
};
const clockMs = ref(Date.now());
let clockTimer: number | null = null;

function remainingText(row: Record<string, any>): string | null {
  const stepMs = INTERVAL_MS[String(props.interval ?? '')];
  const start = parseTimeMillis(row.bucketStart);
  if (!stepMs || start === null) return null;
  const remainMs = start + stepMs - clockMs.value;
  if (remainMs <= 0) return '00:00';
  const totalSec = Math.floor(remainMs / 1000);
  const days = Math.floor(totalSec / 86400);
  const hours = Math.floor((totalSec % 86400) / 3600);
  const minutes = Math.floor((totalSec % 3600) / 60);
  const seconds = totalSec % 60;
  const pad = (value: number) => String(value).padStart(2, '0');
  if (days > 0) return `${days}天 ${pad(hours)}:${pad(minutes)}`;
  if (hours > 0) return `${pad(hours)}:${pad(minutes)}:${pad(seconds)}`;
  return `${pad(minutes)}:${pad(seconds)}`;
}

const hasSecondary = computed(() => secondaryRows.value
  .some(row => {
    const time = parseTimeMillis(row.bucketStart ?? row.capturedAt);
    const first = parseTimeMillis(visibleRows.value[0]?.bucketStart);
    const last = parseTimeMillis(visibleRows.value[visibleRows.value.length - 1]?.bucketStart);
    return time !== null && first !== null && last !== null
      && time >= first && time <= last && numeric(row, props.secondaryYKey) !== null;
  }));

const plotLeft = computed(() => (hasSecondary.value ? 64 : 18));
const plotRight = computed(() => chartWidth.value - (hasSecondary.value ? 100 : 96));
const plotWidth = computed(() => Math.max(1, plotRight.value - plotLeft.value));
/*
 * 币安式布局：最后一根与右轴之间保留固定像素宽度的“未来”空隙。
 * 之前按槽位数预留，K 线越少（滚轮放大后）空隙占比越大；改为固定像素后
 * 空隙宽度恒定，窄屏时按 25% 上限收缩。
 */
const RIGHT_GAP_PX = 75;
const step = computed(() => {
  const gap = Math.min(RIGHT_GAP_PX, plotWidth.value * 0.25);
  return Math.max(1, (plotWidth.value - gap) / Math.max(visibleRows.value.length, 12));
});
const contentLeft = computed(() => {
  const gap = Math.min(RIGHT_GAP_PX, plotWidth.value * 0.25);
  const width = step.value * visibleRows.value.length;
  return plotLeft.value + Math.max(0, plotWidth.value - gap - width);
});

const yForPrice = (price: number): number => {
  if (!bounds.value) return plotBottom.value;
  const span = bounds.value.max - bounds.value.min;
  return plotBottom.value - ((price - bounds.value.min) / span) * plotHeight.value;
};

/* 折线段通用构建：null 断开，缺口处不连线避免误导；y 映射由调用方决定。 */
function buildLineSegments(
  values: Array<number | null>,
  yMapper: (value: number) => number
): Array<Array<{ x: number; y: number; value: number }>> {
  const segments: Array<Array<{ x: number; y: number; value: number }>> = [];
  let current: Array<{ x: number; y: number; value: number }> = [];
  values.forEach((value, index) => {
    if (value === null || !Number.isFinite(value)) {
      if (current.length > 1) segments.push(current);
      current = [];
      return;
    }
    current.push({
      x: contentLeft.value + step.value * index + step.value / 2,
      y: yMapper(value),
      value
    });
  });
  if (current.length > 1) segments.push(current);
  return segments;
}

function buildMaSegments(values: Array<number | null>): Array<Array<{ x: number; y: number; value: number }>> {
  return buildLineSegments(values, yForPrice);
}

const maLines = computed(() => showMa.value ? MA_DEFS.map(def => ({
  key: def.key,
  color: def.color,
  segments: buildMaSegments(maFull.value[def.key]
    .slice(startIndex.value, startIndex.value + visibleCount.value))
})) : []);

/* 布林带：上下轨间淡填充 + 三轨线；任一轨缺失即断段。 */
const bollSlice = computed(() => showBoll.value
  ? bollFull.value.slice(startIndex.value, startIndex.value + visibleCount.value)
  : []);

const bollBandPolygons = computed(() => {
  const result: string[] = [];
  let upperPts: Array<{ x: number; y: number }> = [];
  let lowerPts: Array<{ x: number; y: number }> = [];
  const flush = () => {
    if (upperPts.length > 1 && lowerPts.length === upperPts.length) {
      const outline = [...upperPts, ...lowerPts.slice().reverse()];
      result.push(outline.map(point => point.x + ',' + point.y).join(' '));
    }
    upperPts = [];
    lowerPts = [];
  };
  bollSlice.value.forEach((band, index) => {
    const x = contentLeft.value + step.value * index + step.value / 2;
    if (band.upper === null || band.lower === null) {
      flush();
      return;
    }
    upperPts.push({ x, y: yForPrice(band.upper) });
    lowerPts.push({ x, y: yForPrice(band.lower) });
  });
  flush();
  return result;
});

const bollLines = computed(() => [
  { key: 'BOLL-U', color: '#64748b', field: 'upper' as const },
  { key: 'BOLL-M', color: '#94a3b8', field: 'mid' as const },
  { key: 'BOLL-L', color: '#64748b', field: 'lower' as const }
].map(def => ({
  key: def.key,
  color: def.color,
  segments: buildMaSegments(bollSlice.value.map(band => band[def.field]))
})));

const hoverGlobalIndex = computed(() => {
  const relative = hoverIndex.value === null
    ? visibleCount.value - 1
    : clampNumber(hoverIndex.value, 0, visibleCount.value - 1);
  return startIndex.value + relative;
});

const maLegend = computed(() => MA_DEFS.map(def => {
  const value = maFull.value[def.key]?.[hoverGlobalIndex.value] ?? null;
  return {
    label: def.key,
    color: def.color,
    text: (value === null ? '—' : formatAxisPrice(value)) + '\u00A0\u00A0\u00A0'
  };
}));

const bollLegend = computed(() => {
  if (!showBoll.value) return null;
  const band = bollFull.value[hoverGlobalIndex.value];
  if (!band) return { label: 'BOLL(20,2)', color: '#64748b', text: '—' };
  const fmt = (value: number | null) => value === null ? '—' : formatAxisPrice(value);
  return {
    label: 'BOLL(20,2)',
    color: '#64748b',
    text: `${fmt(band.upper)}\u00A0/\u00A0${fmt(band.mid)}\u00A0/\u00A0${fmt(band.lower)}`
  };
});

/* ===== 副图成交量：零值/缺失不画柱，整体无量时隐藏 pane ===== */
const hasVolume = computed(() => visibleRows.value.some(row => (numeric(row, 'volume') ?? 0) > 0));

const volumeBounds = computed(() => {
  if (!hasVolume.value) return null;
  const values = visibleRows.value
    .map(row => numeric(row, 'volume'))
    .filter((value): value is number => value !== null && value > 0);
  if (!values.length) return null;
  return { max: Math.max(...values) * 1.08 };
});

const yForVolume = (value: number): number => {
  const max = volumeBounds.value?.max ?? 1;
  const ratio = Math.max(0, Math.min(1, value / max));
  return volumeBottom.value - ratio * volumeHeight.value;
};

const volumeBars = computed(() => {
  if (!volumeBounds.value) return [];
  const candleWidth = Math.max(2, Math.min(56, step.value * 0.62));
  return visibleRows.value.flatMap((row, index) => {
    const volume = numeric(row, 'volume');
    if (volume === null || volume <= 0) return [];
    const open = numeric(row, props.openKey);
    const close = numeric(row, props.closeKey);
    const color = open !== null && close !== null && close < open ? '#2e6350' : '#ae3529';
    const y = yForVolume(volume);
    return [{
      key: String(row.bucketStart ?? index),
      x: contentLeft.value + step.value * index + step.value / 2,
      width: candleWidth,
      y,
      height: Math.max(1, volumeBottom.value - y),
      color
    }];
  });
});

const volumeTicks = computed(() => {
  if (!volumeBounds.value) return [];
  const count = 3;
  return Array.from({ length: count }, (_, index) => {
    const ratio = index / (count - 1);
    return { value: volumeBounds.value!.max * (1 - ratio), y: volumeTop.value + ratio * volumeHeight.value };
  });
});

/* ===== Pane 栈几何：主图常驻；成交量按开关+数据，指标副图按开关 ===== */
const showVolume = computed(() => indicatorOpts.value.volume && hasVolume.value);

const layout = computed(() => {
  const mainBottom = plotTop + MAIN_HEIGHT;
  let next = mainBottom;
  let volume: { top: number; bottom: number; height: number } | null = null;
  if (showVolume.value) {
    volume = { top: next + PANE_GAP, bottom: next + PANE_GAP + VOLUME_HEIGHT, height: VOLUME_HEIGHT };
    next = volume.bottom;
  }
  let sub: { top: number; bottom: number; height: number } | null = null;
  if (indicatorOpts.value.sub !== 'NONE') {
    sub = { top: next + PANE_GAP, bottom: next + PANE_GAP + INDICATOR_HEIGHT, height: INDICATOR_HEIGHT };
    next = sub.bottom;
  }
  return {
    main: { top: plotTop, bottom: mainBottom, height: MAIN_HEIGHT },
    volume,
    sub,
    totalHeight: next + TIME_AXIS_HEIGHT
  };
});

const plotBottom = computed(() => layout.value.main.bottom);
const plotHeight = computed(() => layout.value.main.height);
const volumePane = computed(() => layout.value.volume);
const volumeTop = computed(() => layout.value.volume?.top ?? 0);
const volumeBottom = computed(() => layout.value.volume?.bottom ?? 0);
const volumeHeight = computed(() => layout.value.volume?.height ?? 0);
const subPane = computed(() => layout.value.sub);
const chartHeight = computed(() => layout.value.totalHeight);
const crossBottom = computed(() => subPane.value?.bottom ?? volumePane.value?.bottom ?? plotBottom.value);

/* ===== 技术指标副图：MACD / KDJ / RSI 三选一，值域按可见数据自适应 ===== */
interface SubLineDef { key: string; color: string; values: Array<number | null>; }

const subSeries = computed(() => {
  const start = startIndex.value;
  const end = startIndex.value + visibleCount.value;
  const slice = (values: Array<number | null>) => values.slice(start, end);
  const kind = indicatorOpts.value.sub;
  if (kind === 'MACD') {
    return {
      kind,
      label: 'MACD (12,26,9)',
      lines: [
        { key: 'DIF', color: '#f0a30a', values: slice(macdFull.value.dif) },
        { key: 'DEA', color: '#2563eb', values: slice(macdFull.value.dea) }
      ] as SubLineDef[],
      bars: slice(macdFull.value.hist) as Array<number | null> | null,
      refs: [] as number[],
      zeroLine: true
    };
  }
  if (kind === 'KDJ') {
    return {
      kind,
      label: 'KDJ (9,3,3)',
      lines: [
        { key: 'K', color: '#2563eb', values: slice(kdjFull.value.k) },
        { key: 'D', color: '#d97706', values: slice(kdjFull.value.d) },
        { key: 'J', color: '#7c3aed', values: slice(kdjFull.value.j) }
      ] as SubLineDef[],
      bars: null,
      refs: [20, 80] as number[],
      zeroLine: false
    };
  }
  if (kind === 'RSI') {
    return {
      kind,
      label: 'RSI (14)',
      lines: [
        { key: 'RSI14', color: '#7c3aed', values: slice(rsiFull.value) }
      ] as SubLineDef[],
      bars: null,
      refs: [30, 70] as number[],
      zeroLine: false
    };
  }
  return null;
});

const subBounds = computed(() => {
  const series = subSeries.value;
  const pane = subPane.value;
  if (!series || !pane) return null;
  const values: number[] = [];
  if (series.zeroLine) values.push(0);
  for (const refValue of series.refs) values.push(refValue);
  for (const line of series.lines) {
    for (const value of line.values) if (value !== null && Number.isFinite(value)) values.push(value);
  }
  if (series.bars) {
    for (const value of series.bars) if (value !== null && Number.isFinite(value)) values.push(value);
  }
  if (!values.length) return null;
  const rawMin = Math.min(...values);
  const rawMax = Math.max(...values);
  const span = rawMax === rawMin ? Math.max(Math.abs(rawMax), 1) : rawMax - rawMin;
  const padding = span * 0.1;
  return { min: rawMin - padding, max: rawMax + padding };
});

const yForSub = (value: number): number => {
  const pane = subPane.value;
  const boundsValue = subBounds.value;
  if (!pane || !boundsValue) return pane ? pane.bottom : 0;
  const span = boundsValue.max - boundsValue.min;
  return pane.bottom - ((value - boundsValue.min) / span) * pane.height;
};

const subLineSegments = computed(() => {
  const series = subSeries.value;
  if (!series || !subBounds.value) return [];
  return series.lines.map(line => ({
    key: line.key,
    color: line.color,
    segments: buildLineSegments(line.values, yForSub)
  }));
});

const subBars = computed(() => {
  const series = subSeries.value;
  const pane = subPane.value;
  if (!series?.bars || !pane || !subBounds.value) return [];
  const width = Math.max(1.5, Math.min(56, step.value * 0.62));
  const zeroY = yForSub(0);
  return series.bars.flatMap((value, index) => {
    if (value === null || !Number.isFinite(value) || value === 0) return [];
    const yValue = yForSub(value);
    return [{
      key: index,
      x: contentLeft.value + step.value * index + step.value / 2,
      width,
      y: Math.min(yValue, zeroY),
      height: Math.max(1, Math.abs(zeroY - yValue)),
      color: value >= 0 ? '#ae3529' : '#2e6350'
    }];
  });
});

const subRefLineYs = computed(() => {
  const series = subSeries.value;
  if (!series || !subBounds.value) return [];
  return series.refs.map(value => ({ value, y: yForSub(value) }));
});

const subZeroY = computed(() => (subSeries.value?.zeroLine && subBounds.value ? yForSub(0) : null));

const subTicks = computed(() => {
  const boundsValue = subBounds.value;
  const pane = subPane.value;
  if (!boundsValue || !pane) return [];
  const count = 3;
  return Array.from({ length: count }, (_, index) => {
    const ratio = index / (count - 1);
    const value = boundsValue.max - ratio * (boundsValue.max - boundsValue.min);
    return { value, y: pane.top + ratio * pane.height };
  });
});

const subLegend = computed(() => {
  const series = subSeries.value;
  if (!series) return null;
  const relative = hoverGlobalIndex.value - startIndex.value;
  const parts = series.lines.map(line => {
    const value = line.values[relative] ?? null;
    return {
      label: line.key,
      color: line.color,
      text: (value === null ? '—' : formatSubValue(value)) + '\u00A0\u00A0\u00A0'
    };
  });
  if (series.kind === 'MACD' && series.bars) {
    const value = series.bars[relative] ?? null;
    parts.push({
      label: 'MACD',
      color: '#666b63',
      text: (value === null ? '—' : formatSubValue(value)) + '\u00A0\u00A0\u00A0'
    });
  }
  return { label: series.label, parts };
});

function formatSubValue(value: number): string {
  const abs = Math.abs(value);
  const digits = abs >= 100 ? 2 : abs >= 1 ? 3 : 4;
  return value.toLocaleString('zh-CN', { minimumFractionDigits: digits, maximumFractionDigits: digits });
}

/* 时间→x：在相邻两个 K 线桶之间线性插值；副序列各按自己的有效时刻落轴。 */
function xForTime(time: number): number | null {
  if (!visibleRows.value.length) return null;
  const times = visibleRows.value.map(row => parseTimeMillis(row.bucketStart));
  const firstIndex = times.findIndex(value => value !== null);
  if (firstIndex < 0) return null;
  const lastIndex = [...times].reverse().findIndex(value => value !== null);
  const last = times.length - 1 - lastIndex;
  if (last <= firstIndex) return time === times[firstIndex]
    ? contentLeft.value + step.value * firstIndex + step.value / 2 : null;
  // 两种序列各有自己的时间桶；视口外的估值不能挤在边缘冒充 K 线时点。
  if (time < (times[firstIndex] as number) || time > (times[last] as number)) return null;
  for (let index = firstIndex; index < last; index += 1) {
    const left = times[index];
    const right = times[index + 1];
    if (left === null || right === null) continue;
    if (time >= left && time <= right) {
      const ratio = (time - left) / Math.max(right - left, 1);
      const xLeft = contentLeft.value + step.value * index + step.value / 2;
      const xRight = contentLeft.value + step.value * (index + 1) + step.value / 2;
      return xLeft + ratio * (xRight - xLeft);
    }
  }
  return null;
}

const secondaryBounds = computed(() => {
  if (!hasSecondary.value) return null;
  const firstTime = parseTimeMillis(visibleRows.value[0]?.bucketStart);
  const lastTime = parseTimeMillis(visibleRows.value[visibleRows.value.length - 1]?.bucketStart);
  if (firstTime === null || lastTime === null) return null;
  const values = secondaryRows.value
    .filter(row => {
      const time = parseTimeMillis(row.bucketStart ?? row.capturedAt);
      return time !== null && time >= firstTime && time <= lastTime;
    })
    .map(row => numeric(row, props.secondaryYKey))
    .filter((value): value is number => value !== null);
  if (!values.length) return null;
  const min = Math.min(...values);
  const max = Math.max(...values);
  const span = max === min ? Math.max(Math.abs(max), 1) : max - min;
  const padding = span * 0.08;
  return { min: min - padding, max: max + padding, span: span + padding * 2 };
});

const yForSecondary = (value: number): number => {
  if (!secondaryBounds.value) return plotBottom.value;
  return plotBottom.value - ((value - secondaryBounds.value.min) / secondaryBounds.value.span) * plotHeight.value;
};

const secondaryMapped = computed<SecondaryPoint[]>(() => {
  if (!hasSecondary.value || !secondaryBounds.value) return [];
  const result: SecondaryPoint[] = [];
  secondaryRows.value.forEach((row, index) => {
    const value = numeric(row, props.secondaryYKey);
    if (value === null) return;
    const time = parseTimeMillis(row.bucketStart ?? row.capturedAt);
    const x = time === null ? null : xForTime(time);
    if (x === null) return;
    result.push({ index, x, y: yForSecondary(value), value, raw: row, inferred: false });
  });
  return result;
});

const secondarySegments = computed(() => {
  const result: SecondaryPoint[][] = [];
  let current: SecondaryPoint[] = [];
  for (const point of secondaryMapped.value) {
    current.push(point);
    const next = secondaryRows.value[point.index + 1];
    if (!next || numeric(next, props.secondaryYKey) === null) {
      result.push(current);
      current = [];
    }
  }
  if (current.length) result.push(current);
  return result.filter(segment => segment.length > 1);
});

// 缺失桶不插值：上一个有效值水平虚线延续，回到真实点前明确哪些不是实际估值。
const secondaryCarrySegments = computed(() => {
  if (!hasSecondary.value || !secondaryMapped.value.length) return [];
  const result: SecondaryPoint[][] = [];
  const mappedByIndex = new Map(secondaryMapped.value.map(point => [point.index, point]));
  let lastPoint: SecondaryPoint | null = null;
  let lastWasReal = false;
  secondaryRows.value.forEach((row, index) => {
    const value = numeric(row, props.secondaryYKey);
    if (value !== null) {
      const mapped = mappedByIndex.get(index);
      if (!mapped) return;
      if (lastPoint && !lastWasReal) result.push([lastPoint, mapped]);
      lastPoint = mapped;
      lastWasReal = true;
      return;
    }
    if (!lastPoint) return;
    const time = parseTimeMillis(row.bucketStart ?? row.capturedAt);
    const x = time === null ? null : xForTime(time);
    if (x === null) return;
    const carried: SecondaryPoint = { index, x, y: lastPoint.y, value: lastPoint.value, raw: row, inferred: true };
    result.push([lastPoint, carried]);
    lastPoint = carried;
    lastWasReal = false;
  });
  return result;
});

/* ===== 操作标记：按 bucketStart 对齐 K 线桶，从影线端点起引 ===== */
const OPERATION_LABELS: Record<string, string> = {
  BUY: 'B',
  SELL: 'S',
  OPEN: 'O',
  DEPOSIT: 'IN',
  WITHDRAW: 'OUT',
  REVERSE: 'R'
};

const operationGroups = computed(() => {
  const groups = new Map<number, Record<string, any>[]>();
  for (const operation of toArray<Record<string, any>>(props.operations)) {
    const kind = String(operation.kind ?? '').toUpperCase();
    if (!(kind in OPERATION_LABELS)) continue;
    const bucket = parseTimeMillis(operation.bucketStart ?? operation.occurredAt);
    if (bucket === null) continue;
    for (let index = 0; index < visibleRows.value.length; index += 1) {
      const time = parseTimeMillis(visibleRows.value[index].bucketStart);
      if (time === bucket) {
        const list = groups.get(index) ?? [];
        list.push(operation);
        groups.set(index, list);
        break;
      }
    }
  }
  return groups;
});

const operationMarks = computed(() => {
  const result: Array<{ key: string; kind: string; label: string; x: number; y: number; op: Record<string, any> }> = [];
  for (const [index, list] of operationGroups.value) {
    const candle = plotted.value.find(item => item.index === index);
    const anchorY = candle
      ? (candle.highY + candle.lowY) / 2
      : plotTop + plotHeight.value / 2;
    const direction = anchorY > plotTop + plotHeight.value / 2 ? -1 : 1;
    const edgeY = candle
      ? (direction < 0 ? candle.highY : candle.lowY)
      : anchorY;
    list.slice(0, 3).forEach((operation, position) => {
      const kind = String(operation.kind ?? '').toUpperCase();
      result.push({
        key: String(operation.id ?? operation.entryId ?? `${index}-${position}`),
        kind,
        label: OPERATION_LABELS[kind] ?? kind.slice(0, 2),
        x: candle ? candle.x : contentLeft.value + step.value * index + step.value / 2,
        y: clampNumber(edgeY + direction * (14 + position * 16), plotTop + 10, plotBottom.value - 10),
        op: operation
      });
    });
  }
  return result;
});

const operationAggregates = computed(() => {
  const result: Array<{ key: string; x: number; y: number; count: number }> = [];
  for (const [index, list] of operationGroups.value) {
    if (list.length <= 3) continue;
    const candle = plotted.value.find(item => item.index === index);
    const anchorY = candle ? (candle.highY + candle.lowY) / 2 : plotTop + plotHeight.value / 2;
    const direction = anchorY > plotTop + plotHeight.value / 2 ? -1 : 1;
    const edgeY = candle ? (direction < 0 ? candle.highY : candle.lowY) : anchorY;
    result.push({
      key: `agg-${index}`,
      x: candle ? candle.x : contentLeft.value + step.value * index + step.value / 2,
      y: clampNumber(edgeY + direction * (14 + 3 * 16), plotTop + 10, plotBottom.value - 10),
      count: list.length - 3
    });
  }
  return result;
});

const plotted = computed<Candle[]>(() => {
  if (!bounds.value) return [];
  const candleWidth = Math.max(2, Math.min(56, step.value * 0.62));
  return visibleRows.value.flatMap((row, index) => {
    const open = numeric(row, props.openKey);
    const high = numeric(row, props.highKey);
    const low = numeric(row, props.lowKey);
    const close = numeric(row, props.closeKey);
    if (open === null || high === null || low === null || close === null) return [];
    return [{
      index,
      key: String(row.bucketStart ?? startIndex.value + index),
      x: contentLeft.value + step.value * index + step.value / 2,
      width: candleWidth,
      open,
      high,
      low,
      close,
      openY: yForPrice(open),
      closeY: yForPrice(close),
      highY: yForPrice(high),
      lowY: yForPrice(low),
      color: close >= open ? '#ae3529' : '#2e6350',
      raw: row
    }];
  });
});

/*
 * 最新价：取可见最后一根有效收盘（交易中即实时进行中桶）。
 * up 以相邻前一根收盘为基准，红涨绿跌与应用配色一致。
 */
const lastPriceInfo = computed(() => {
  const rows = visibleRows.value;
  for (let index = rows.length - 1; index >= 0; index -= 1) {
    const close = numeric(rows[index], props.closeKey);
    if (close === null) continue;
    const prev = index > 0 ? numeric(rows[index - 1], props.closeKey) : null;
    const isLive = rows[index].live === true;
    const y = yForPrice(close);
    const remaining = isLive ? remainingText(rows[index]) : null;
    // 价格与倒计时合为一个标签：有倒计时时加高，整体垂直居中并夹在图内。
    const tagHeight = remaining ? 40 : 22;
    const tagTop = Math.max(
      plotTop + 2,
      Math.min(y - tagHeight / 2, plotBottom.value - tagHeight - 2)
    );
    return {
      price: close,
      live: isLive,
      up: prev === null ? true : close >= prev,
      y,
      remaining,
      tagTop,
      tagHeight,
      priceY: tagTop + (remaining ? 17 : 15)
    };
  }
  return null;
});

const priceTicks = computed(() => {
  if (!bounds.value) return [];
  const count = 5;
  return Array.from({ length: count }, (_, index) => {
    const ratio = index / (count - 1);
    const value = bounds.value!.max - ratio * (bounds.value!.max - bounds.value!.min);
    return { value, y: plotTop + ratio * plotHeight.value };
  }).filter(tick => {
    // 最新价标签附近的刻度让位，避免重叠。
    const current = lastPriceInfo.value;
    return !current || Math.abs(tick.y - current.y) > 13;
  });
});

const secondaryTicks = computed(() => {
  if (!secondaryBounds.value) return [];
  const count = 4;
  return Array.from({ length: count }, (_, index) => {
    const ratio = index / (count - 1);
    const value = secondaryBounds.value!.max - ratio * secondaryBounds.value!.span;
    return { value, y: plotTop + ratio * plotHeight.value };
  });
});

const timeTicks = computed(() => {
  if (!visibleRows.value.length) return [];
  const count = Math.min(5, visibleRows.value.length);
  const used = new Set<number>();
  const result: Array<{ key: string; x: number; label: string }> = [];
  for (let index = 0; index < count; index++) {
    const relative = count === 1 ? 0
      : Math.round(index * (visibleRows.value.length - 1) / (count - 1));
    if (used.has(relative)) continue;
    used.add(relative);
    const row = visibleRows.value[relative];
    result.push({
      key: String(row.bucketStart ?? relative),
      x: contentLeft.value + step.value * relative + step.value / 2,
      label: formatAxisTime(row, crossesYear.value)
    });
  }
  return result;
});

const hovered = computed(() => {
  if (hoverIndex.value === null || !visibleRows.value.length) return null;
  const index = Math.max(0, Math.min(visibleRows.value.length - 1, hoverIndex.value));
  const item = plotted.value.find(candle => candle.index === index);
  if (!item) return null;
  const candleTime = parseTimeMillis(item.raw.bucketStart);
  let secondaryValue: number | null = null;
  if (candleTime !== null && secondaryMapped.value.length) {
    let nearest: SecondaryPoint | null = null;
    let nearestDistance = Number.POSITIVE_INFINITY;
    for (const point of secondaryMapped.value) {
      const time = parseTimeMillis(point.raw.bucketStart ?? point.raw.capturedAt);
      if (time === null) continue;
      const distance = Math.abs(time - candleTime);
      if (distance < nearestDistance) {
        nearestDistance = distance;
        nearest = point;
      }
    }
    secondaryValue = nearest?.value ?? null;
  }
  /* 涨跌/振幅以全量序列前一根收盘为基准，跨页滚动数值连续。 */
  const globalIndex = startIndex.value + index;
  const prevClose = globalIndex > 0 ? numeric(rows.value[globalIndex - 1], props.closeKey) : null;
  const changeAmount = prevClose === null ? null : item.close - prevClose;
  const changeRate = prevClose !== null && prevClose !== 0
    ? (item.close - prevClose) / prevClose * 100
    : null;
  const amplitude = prevClose !== null && prevClose !== 0
    ? (item.high - item.low) / prevClose * 100
    : null;
  const volume = numeric(item.raw, 'volume');
  const amount = numeric(item.raw, 'amount');
  const volumeY = volume !== null && volume > 0 && volumeBounds.value ? yForVolume(volume) : null;
  return {
    ...item,
    secondaryValue,
    changeAmount,
    changeRate,
    amplitude,
    volume,
    amount,
    volumeY,
    tooltipX: Math.min(plotRight.value - 238, Math.max(plotLeft.value + 4, item.x + 12)),
    tooltipY: Math.max(plotTop + 4, item.closeY - 160)
  };
});

function formatValue(value: unknown): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) return '—';
  return parsed.toLocaleString('zh-CN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 4
  });
}

function formatAxisPrice(value: number): string {
  return value.toLocaleString('zh-CN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 3
  });
}

/* 金额轴用万位缩写：386,000.00 -> 38.6万，避免右侧轴区溢出。 */
function formatAxisAmount(value: number | null): string {
  if (value === null || !Number.isFinite(value)) return '—';
  const abs = Math.abs(value);
  if (abs >= 100000000) return `${(value / 100000000).toFixed(2)}亿`;
  if (abs >= 10000) return `${(value / 10000).toFixed(abs >= 1000000 ? 0 : 1)}万`;
  return value.toLocaleString('zh-CN', { maximumFractionDigits: 0 });
}

function formatVolume(value: unknown): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) return '—';
  return parsed.toLocaleString('zh-CN', { maximumFractionDigits: 0 });
}

function formatSigned(value: number | null): string {
  if (value === null || !Number.isFinite(value)) return '—';
  const sign = value >= 0 ? '+' : '';
  return sign + value.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 4 });
}

function formatPercent(value: number | null): string {
  if (value === null || !Number.isFinite(value)) return '—';
  return `${value >= 0 ? '+' : ''}${value.toFixed(2)}%`;
}

function formatAxisTime(row: Record<string, any>, includeYear = false): string {
  const raw = String(row.bucketStart ?? '');
  if (props.interval === '1M') return raw.slice(0, 7);
  if (props.interval === '1Y') return raw.slice(0, 4);
  const dateTime = raw.match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})/);
  if (dateTime) {
    const [, year, month, day, hour, minute] = dateTime;
    const date = includeYear ? `${year}-${month}-${day}` : `${month}-${day}`;
    return hour === '00' && minute === '00'
      ? date
      : `${date} ${hour}:${minute}`;
  }
  const date = raw.match(/^(\d{4})-(\d{2})-(\d{2})/);
  if (date) return includeYear ? `${date[1]}-${date[2]}-${date[3]}` : `${date[2]}-${date[3]}`;
  return raw.length === 7 ? raw : raw.slice(0, 7);
}

function formatTooltipTime(row: Record<string, any>): string {
  return formatAxisTime(row, true);
}

const EDGE_LOAD_THRESHOLD = 8;

function setStart(index: number): void {
  startIndex.value = Math.max(0, Math.min(maxStart.value, index));
}

/** 用未截断的目标索引判断越界，避免 clamp 后永远看不到边缘加载信号。 */
function requestMoreIfNeeded(requestedStart: number): void {
  if (requestedStart < EDGE_LOAD_THRESHOLD && props.hasMoreOlder) emit('need-more', { direction: 'older' });
  if (requestedStart > maxStart.value - EDGE_LOAD_THRESHOLD && props.hasMoreNewer) emit('need-more', { direction: 'newer' });
}

/** 前置更早数据后调用，保持原可视桶不跳位。 */
function shiftStart(count: number): void {
  setStart(startIndex.value + count);
}

function panBy(delta: number): void {
  const requested = startIndex.value + delta;
  setStart(requested);
  requestMoreIfNeeded(requested);
}

function resetView(): void {
  viewBars.value = DEFAULT_VIEW_BARS;
  setStart(Math.max(0, rows.value.length - visibleCount.value));
}

function handleWheel(event: WheelEvent): void {
  if (rows.value.length <= MIN_VIEW_BARS) return;
  event.preventDefault();
  // 滚轮缩放：正在看最新区间时固定最新一根；历史区间时固定当前视窗右端那根。
  const deltaY = event.deltaMode === 1 ? event.deltaY * 16 : event.deltaY;
  const factor = Math.exp(clampNumber(deltaY, -160, 160) * 0.0022);
  const nextBars = Math.round(clampNumber(
    viewBars.value * factor,
    MIN_VIEW_BARS,
    Math.min(MAX_VIEW_BARS, rows.value.length)
  ));
  if (nextBars === viewBars.value) return;
  const anchoredToLatest = startIndex.value >= maxStart.value;
  const currentRight = startIndex.value + visibleCount.value - 1;
  viewBars.value = nextBars;
  if (anchoredToLatest) {
    setStart(rows.value.length - visibleCount.value);
    if (nextBars >= MAX_VIEW_BARS && startIndex.value <= EDGE_LOAD_THRESHOLD && props.hasMoreOlder) {
      emit('need-more', { direction: 'older' });
    }
  } else {
    setStart(currentRight - visibleCount.value + 1);
  }
}

defineExpose({ shiftStart, resetView });

function clampNumber(value: number, minimum: number, maximum: number): number {
  return Math.min(maximum, Math.max(minimum, value));
}

function startPan(event: PointerEvent): void {
  if (maxStart.value <= 0) return;
  isDragging.value = true;
  dragStartX.value = event.clientX;
  dragStartIndex.value = startIndex.value;
  hoverIndex.value = null;
  (event.currentTarget as SVGSVGElement).setPointerCapture(event.pointerId);
  event.preventDefault();
}

function movePan(event: PointerEvent): void {
  if (isDragging.value) {
    const rect = (event.currentTarget as SVGSVGElement).getBoundingClientRect();
    if (!rect.width) return;
    const deltaX = (dragStartX.value - event.clientX) * chartWidth.value / rect.width;
    const deltaBars = Math.round(deltaX / step.value);
    const requested = dragStartIndex.value + deltaBars;
    setStart(requested);
    requestMoreIfNeeded(requested);
    return;
  }
  if (event.pointerType === 'touch') return;
  updateHover(event);
}

function endPan(event: PointerEvent): void {
  if (!isDragging.value) {
    if (event.type === 'pointerleave') hoverIndex.value = null;
    return;
  }
  isDragging.value = false;
  lastDragEndedAt.value = Date.now();
  const svg = event.currentTarget as SVGSVGElement;
  if (svg.hasPointerCapture(event.pointerId)) svg.releasePointerCapture(event.pointerId);
}

function updateHover(event: PointerEvent): void {
  const svg = event.currentTarget as SVGSVGElement;
  const rect = svg.getBoundingClientRect();
  if (!rect.width) return;
  const x = (event.clientX - rect.left) * chartWidth.value / rect.width;
  const relative = Math.floor((x - contentLeft.value) / step.value);
  hoverIndex.value = relative >= 0 && relative < visibleRows.value.length ? relative : null;
}

function handleBarClick(row: Record<string, any>): void {
  if (Date.now() - lastDragEndedAt.value < 220) return;
  emit('bar', row);
}

function emitOperation(row: Record<string, any>): void {
  if (Date.now() - lastDragEndedAt.value < 220) return;
  emit('operation', row);
}

/* 数据更新分三类：同桶价格刷新（不动视窗）、前置更早数据（平移视窗）、切换周期/最新数据（回到右端）。 */
const lastView = { first: '', last: '', length: 0, interval: '' };
let intervalResetPending = false;
watch([rows, () => props.interval], () => {
  const first = String(rows.value[0]?.bucketStart ?? '');
  const last = String(rows.value[rows.value.length - 1]?.bucketStart ?? '');
  const length = rows.value.length;
  const intervalChanged = (props.interval ?? '') !== lastView.interval;
  // 周期变化先出现在旧数据上；等新周期数据到达时仍必须强制回到右端。
  if (intervalChanged) intervalResetPending = true;
  if (!intervalChanged && !intervalResetPending
      && length === lastView.length && first === lastView.first && last === lastView.last) return;

  let addedBefore = 0;
  if (!intervalChanged && !intervalResetPending && lastView.length > 0 && first < lastView.first) {
    while (addedBefore < length && String(rows.value[addedBefore].bucketStart) < lastView.first) addedBefore += 1;
  }
  const rightmost = Math.max(0, length - Math.min(viewBars.value, length));
  if (addedBefore > 0) {
    startIndex.value = Math.min(startIndex.value + addedBefore, rightmost);
  } else if (intervalChanged || intervalResetPending
      || lastView.length === 0 || !length || last <= lastView.last) {
    setStart(rightmost);
  } else {
    // 新桶追加时：只有切换前已贴住右端才跟随最新；浏览历史区间则不跳位。
    const previousMaxStart = Math.max(0, lastView.length - Math.min(viewBars.value, lastView.length));
    const wasAnchoredToLatest = startIndex.value >= previousMaxStart;
    setStart(last > lastView.last && wasAnchoredToLatest ? rightmost : startIndex.value);
  }
  intervalResetPending = false;
  lastView.first = first;
  lastView.last = last;
  lastView.length = length;
  lastView.interval = props.interval ?? '';
  hoverIndex.value = null;
}, { flush: 'post' });

watch(() => props.secondaryPoints, () => {
  hoverIndex.value = null;
});

onMounted(() => {
  if (!container.value) return;
  resizeObserver = new ResizeObserver(entries => {
    const width = entries[0]?.contentRect.width;
    if (width) chartWidth.value = Math.max(320, width);
  });
  resizeObserver.observe(container.value);
  chartWidth.value = Math.max(320, container.value.clientWidth);
  container.value.addEventListener('wheel', handleWheel, { passive: false });
  setStart(Math.max(0, rows.value.length - visibleCount.value));
  clockMs.value = Date.now();
  clockTimer = window.setInterval(() => { clockMs.value = Date.now(); }, 1000);
});

onBeforeUnmount(() => {
  container.value?.removeEventListener('wheel', handleWheel);
  resizeObserver?.disconnect();
  if (clockTimer !== null) {
    window.clearInterval(clockTimer);
    clockTimer = null;
  }
});
</script>

<style scoped>
/* 高度由内联 style 绑定 chartHeight，覆盖 global.css 的固定 300px（与 LineChart 同一策略）。 */
.chart-box {
  width: 100%;
}

.candlestick-svg {
  display: block;
  width: 100%;
  cursor: grab;
  touch-action: pan-y;
  user-select: none;
}

.candlestick-svg.dragging {
  cursor: grabbing;
}

.grid-lines line {
  stroke: #dfe2d9;
  stroke-width: 1;
  stroke-dasharray: 3 3;
}

.axis-line {
  stroke: #b8bdb3;
  stroke-width: 1;
}

.axis-labels text {
  fill: #666b63;
  font-size: 11px;
  font-family: "Cascadia Mono", Consolas, monospace;
}

.axis-labels .secondary-label {
  fill: #8a6d3b;
}

.axis-labels .volume-label {
  fill: #666b63;
  font-size: 10px;
}

.pane-divider {
  stroke: #dfe2d9;
  stroke-width: 1;
}

.pane-tag {
  fill: #8a9088;
  font-size: 10px;
}

.volume-layer rect {
  shape-rendering: crispEdges;
}

.ma-legend text {
  font-size: 11px;
  font-weight: 600;
  font-family: "Cascadia Mono", Consolas, monospace;
}

.boll-band {
  fill: rgba(37, 99, 235, 0.06);
  stroke: none;
}

.indicator-ref-line {
  stroke: #dfe2d9;
  stroke-width: 1;
  stroke-dasharray: 4 4;
}

.indicator-zero-line {
  stroke: #b8bdb3;
  stroke-width: 1;
}

.sub-legend {
  font-size: 10px;
  font-family: "Cascadia Mono", Consolas, monospace;
}

.candle {
  cursor: pointer;
}

.op-mark {
  cursor: pointer;
}

.op-mark circle {
  fill: #f6f5ee;
  stroke: #3c637f;
  stroke-width: 1.4;
}

.op-mark text {
  fill: #33413b;
  font-size: 9px;
  font-weight: 700;
}

.op-buy circle,
.op-deposit circle {
  stroke: #2e6350;
}

.op-buy text,
.op-deposit text {
  fill: #2e6350;
}

.op-sell circle,
.op-withdraw circle {
  stroke: #ae3529;
}

.op-sell text,
.op-withdraw text {
  fill: #ae3529;
}

.op-aggregate rect {
  fill: #f6f5ee;
  stroke: #b8bdb3;
}

.op-aggregate text {
  fill: #666b63;
  font-size: 10px;
}

.secondary-line {
  stroke: #b0763a;
  stroke-width: 2;
  stroke-linejoin: round;
  stroke-linecap: round;
}

.secondary-line.secondary-carry {
  stroke-dasharray: 5 6;
  opacity: 0.75;
}

.crosshair {
  stroke: #7d8279;
  stroke-width: 1;
  stroke-dasharray: 4 3;
  pointer-events: none;
}

.tooltip-bg {
  fill: rgba(27, 30, 28, 0.94);
}

.tooltip-title {
  fill: #f2f2ec;
  font-size: 12px;
  font-weight: 600;
}

.tooltip-bg + text,
.tooltip-bg ~ text:not(.tooltip-title) {
  fill: #e7e9e2;
  font-size: 11px;
  font-family: "Cascadia Mono", Consolas, monospace;
}

.tooltip-secondary {
  fill: #e3c9a3 !important;
}
/* 进行中桶：空心体 + 虚线影线，配合呼吸点与「实时」标签，与已收盘实心桶区分。 */
.last-price-layer .last-price-line {
  stroke: #9aa19a;
  stroke-width: 1;
  stroke-dasharray: 4 4;
}

/* 最新价 + 倒计时合体标签：深色圆角框、细描边，仿交易所价签 */
.last-price-layer .price-tag-box {
  fill: #2b3139;
  stroke: #555c66;
  stroke-width: 1;
}
.last-price-layer .last-price-text {
  fill: #f5f7fa;
  font-size: 13px;
  font-weight: 600;
}
.last-price-layer .countdown-text {
  fill: #b9c0cb;
  font-size: 11px;
  font-weight: 500;
  font-family: "Cascadia Mono", Consolas, monospace;
}
.candle.candle-live rect {
  fill: #f6f5ef;
  stroke-width: 1.4;
  stroke-dasharray: 4 3;
  opacity: 1;
}

.candle.candle-live line {
  stroke-dasharray: 3 3;
  opacity: 0.75;
}

.live-flag text {
  font-size: 10px;
  font-weight: 600;
  fill: #b45309;
}

.live-dot {
  fill: #d97706;
  stroke: #fffdf6;
  stroke-width: 1;
}

.live-halo {
  fill: none;
  stroke: #d97706;
  stroke-width: 1.2;
  opacity: 0.7;
  animation: live-halo-pulse 1.8s ease-out infinite;
}

@keyframes live-halo-pulse {
  0% {
    opacity: 0.7;
    transform: scale(0.6);
  }

  70% {
    opacity: 0;
    transform: scale(1.6);
  }

  100% {
    opacity: 0;
    transform: scale(1.6);
  }
}

.live-halo {
  transform-box: fill-box;
  transform-origin: center;
}
</style>









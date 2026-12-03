<template>
  <div
      ref="container"
      class="chart-box"
      @dblclick="resetView"
  >
    <div v-if="!hasData" class="chart-empty">暂无 K 线数据</div>
    <svg
      v-else
      :viewBox="`0 0 ${chartWidth} ${chartHeight}`"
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
          :y="lastPriceInfo.y - 10"
          width="70"
          height="20"
          rx="3"
          :class="lastPriceInfo.up ? 'last-price-tag-up' : 'last-price-tag-down'"
        />
        <text
          :x="plotRight + 39"
          :y="lastPriceInfo.y + 4"
          text-anchor="middle"
          class="last-price-text"
        >{{ formatAxisPrice(lastPriceInfo.price) }}</text>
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
          :y2="plotBottom"
        />
        <line
          class="crosshair"
          :x1="plotLeft"
          :x2="plotRight"
          :y1="hovered.closeY"
          :y2="hovered.closeY"
        />
        <g :transform="`translate(${hovered.tooltipX}, ${hovered.tooltipY})`">
          <rect class="tooltip-bg" :width="216" :height="hovered.secondaryValue == null ? 104 : 124" rx="5" />
          <text class="tooltip-title" x="10" y="20">{{ formatTooltipTime(hovered.raw) }}</text>
          <text x="10" y="40">开 {{ formatValue(hovered.open) }}</text>
          <text x="116" y="40">高 {{ formatValue(hovered.high) }}</text>
          <text x="10" y="60">低 {{ formatValue(hovered.low) }}</text>
          <text x="116" y="60">收 {{ formatValue(hovered.close) }}</text>
          <text x="10" y="84">量 {{ formatVolume(hovered.raw.volume) }}</text>
          <text v-if="hovered.secondaryValue != null" x="10" y="106" class="tooltip-secondary">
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
}>(), {
  openKey: 'open',
  highKey: 'high',
  lowKey: 'low',
  closeKey: 'close',
  secondaryPoints: () => [],
  secondaryYKey: 'value',
  operations: () => []
});

const emit = defineEmits<{
  (e: 'bar', row: Record<string, any>): void;
  (e: 'operation', row: Record<string, any>): void;
}>();

const container = ref<HTMLElement | null>(null);
const chartWidth = ref(1000);
const chartHeight = 320;
const plotTop = 18;
const plotBottom = chartHeight - 42;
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

const bounds = computed(() => {
  const values = visibleRows.value.flatMap(row => [
    numeric(row, props.highKey),
    numeric(row, props.lowKey),
    numeric(row, props.openKey),
    numeric(row, props.closeKey)
  ]).filter((value): value is number => value !== null);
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
const plotHeight = plotBottom - plotTop;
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
  if (!bounds.value) return plotBottom;
  const span = bounds.value.max - bounds.value.min;
  return plotBottom - ((price - bounds.value.min) / span) * plotHeight;
};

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
  if (!secondaryBounds.value) return plotBottom;
  return plotBottom - ((value - secondaryBounds.value.min) / secondaryBounds.value.span) * plotHeight;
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
      : plotTop + plotHeight / 2;
    const direction = anchorY > plotTop + plotHeight / 2 ? -1 : 1;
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
        y: clampNumber(edgeY + direction * (14 + position * 16), plotTop + 10, plotBottom - 10),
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
    const anchorY = candle ? (candle.highY + candle.lowY) / 2 : plotTop + plotHeight / 2;
    const direction = anchorY > plotTop + plotHeight / 2 ? -1 : 1;
    const edgeY = candle ? (direction < 0 ? candle.highY : candle.lowY) : anchorY;
    result.push({
      key: `agg-${index}`,
      x: candle ? candle.x : contentLeft.value + step.value * index + step.value / 2,
      y: clampNumber(edgeY + direction * (14 + 3 * 16), plotTop + 10, plotBottom - 10),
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
    return {
      price: close,
      live: rows[index].live === true,
      up: prev === null ? true : close >= prev,
      y: yForPrice(close)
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
    return { value, y: plotTop + ratio * plotHeight };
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
    return { value, y: plotTop + ratio * plotHeight };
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
  return {
    ...item,
    secondaryValue,
    tooltipX: Math.min(plotRight.value - 222, Math.max(plotLeft.value + 4, item.x + 12)),
    tooltipY: Math.max(plotTop + 4, item.closeY - 132)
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
function formatAxisAmount(value: number): string {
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

function setStart(index: number): void {
  startIndex.value = Math.max(0, Math.min(maxStart.value, index));
}

function panBy(delta: number): void {
  setStart(startIndex.value + delta);
}

function resetView(): void {
  viewBars.value = DEFAULT_VIEW_BARS;
  setStart(Math.max(0, rows.value.length - visibleCount.value));
}

function handleWheel(event: WheelEvent): void {
  if (rows.value.length <= MIN_VIEW_BARS) return;
  event.preventDefault();
  // K 线滚轮缩放同样固定右端最新桶；放大时只移动起始索引，缩小时向左扩展。
  const deltaY = event.deltaMode === 1 ? event.deltaY * 16 : event.deltaY;
  const factor = Math.exp(clampNumber(deltaY, -160, 160) * 0.0022);
  const nextBars = Math.round(clampNumber(viewBars.value * factor, MIN_VIEW_BARS, Math.max(MAX_VIEW_BARS, rows.value.length)));
  if (nextBars === viewBars.value) return;
  viewBars.value = nextBars;
  setStart(rows.value.length - visibleCount.value);
}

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
    setStart(dragStartIndex.value + deltaBars);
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

watch(rows, () => {
  hoverIndex.value = null;
  setStart(Math.max(0, rows.value.length - visibleCount.value));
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
});

onBeforeUnmount(() => {
  container.value?.removeEventListener('wheel', handleWheel);
  resizeObserver?.disconnect();
});
</script>

<style scoped>
.chart-box {
  width: 100%;
  height: 320px;
}

.candlestick-svg {
  display: block;
  width: 100%;
  height: 320px;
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

.last-price-layer .last-price-tag-up {
  fill: #ae3529;
}

.last-price-layer .last-price-tag-down {
  fill: #2e6350;
}

.last-price-layer .last-price-text {
  fill: #fffdf6;
  font-size: 11px;
  font-weight: 600;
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









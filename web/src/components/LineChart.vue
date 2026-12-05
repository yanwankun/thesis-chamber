<template>
  <div
      ref="root"
      class="chart-box interactive"
      :class="{ dragging: isDragging }"
      :style="{ height: chartHeight + 'px' }"
      @pointerdown="onPointerDown"
      @pointermove="onPointerMove"
      @pointerup="onPointerUp"
      @pointercancel="onPointerUp"
      @dblclick="resetZoom"
      @mousemove="onHoverMove"
      @mouseleave="onHoverLeave"
  >
    <div v-if="!hasData" class="chart-empty" :style="{ height: chartHeight + 'px' }">
      暂无可绘制数据
    </div>
    <svg
      v-else
      :viewBox="`0 0 ${chartWidth} ${chartHeight}`"
      :width="chartWidth"
      :height="chartHeight"
      role="img"
      aria-label="折线图，叠加校准与操作标记"
    >
      <g class="axis-grid">
        <line
          v-for="tick in yTicks"
          :key="'grid-' + tick.value"
          :x1="plotLeft"
          :y1="tick.y"
          :x2="plotLeft + plotWidth"
          :y2="tick.y"
        />
      </g>

      <g class="y-axis-labels">
        <text
          v-for="tick in yTicks"
          :key="'ylabel-' + tick.value"
          :x="plotLeft - 10"
          :y="tick.y + 4"
          text-anchor="end"
        >{{ tick.label }}</text>
      </g>

      <g class="x-axis-labels">
        <text
          v-for="tick in xTicks"
          :key="'xlabel-' + tick.index"
          :x="tick.x"
          :y="plotTop + plotHeight + 28"
          :text-anchor="tick.anchor"
        >{{ tick.label }}</text>
      </g>

      <line
        class="axis-line"
        :x1="plotLeft"
        :y1="plotTop + plotHeight"
        :x2="plotLeft + plotWidth"
        :y2="plotTop + plotHeight"
      />

      <line
        v-if="zeroLineY !== null"
        class="zero-line"
        :x1="plotLeft"
        :y1="zeroLineY"
        :x2="plotLeft + plotWidth"
        :y2="zeroLineY"
      />

      <g :clip-path="`url(#${clipId})`">
        <path
          v-for="(segment, index) in carrySegments"
          :key="'carry-' + index"
          :d="segmentPath(segment, true)"
          fill="none"
          stroke="#3c637f"
          stroke-width="2"
          stroke-linejoin="round"
          stroke-linecap="round"
          stroke-dasharray="5 6"
          class="carry-line"
        />
        <path
          v-for="(segment, index) in segments"
          :key="'line-' + index"
          :d="segmentPath(segment)"
          fill="none"
          stroke="#3c637f"
          stroke-width="2"
          stroke-linejoin="round"
          stroke-linecap="round"
        />
        <path
          v-if="liveConnection"
          :d="segmentPath(liveConnection)"
          fill="none"
          stroke="#85500f"
          stroke-dasharray="7 5"
          stroke-width="2"
          stroke-linejoin="round"
          stroke-linecap="round"
          class="live-line"
        />
        <template v-for="point in plotted" :key="point.index">
          <circle
            :cx="point.x"
            :cy="point.y"
            :r="point.raw.live === true ? 4.5 : 3"
            :fill="point.raw.live === true ? '#fffdf6' : '#3c637f'"
            :stroke="point.raw.live === true ? '#85500f' : 'transparent'"
            stroke-width="1.8"
            :stroke-dasharray="point.raw.live === true ? '2.5 2' : undefined"
            :class="point.raw.live === true ? 'pointer live-pointer' : 'pointer'"
            @click="emitPoint(point.raw)"
          />
        </template>

        <!-- 校准标记：锚点与前一可见时点之间的红色虚线区域，点击查看校准记录 -->
        <g
          v-for="mark in calibrationMarks"
          :key="'cal-' + mark.key"
          class="cal-mark"
          @click.stop="emitCalibration(mark.raw)"
        >
          <rect
            v-if="mark.width > 1"
            class="cal-region"
            :x="mark.prevX"
            :y="plotTop"
            :width="mark.width"
            :height="plotHeight"
            rx="1"
          />
          <line
            v-else
            class="cal-region"
            :x1="mark.x"
            :y1="plotTop"
            :x2="mark.x"
            :y2="plotTop + plotHeight"
          />
          <text class="cal-label" :x="mark.labelX" :y="plotTop + 14" :text-anchor="mark.labelAnchor">{{ mark.label }}</text>
          <rect
            class="cal-hit"
            :x="Math.max(plotLeft, mark.prevX - 6)"
            :y="plotTop"
            :width="Math.max(12, mark.width + 12)"
            :height="plotHeight"
            fill="transparent"
          />
        </g>

        <!-- 操作标记：按 bucketStart 对齐，同桶最多 3 个，其余聚合成 +N -->
        <g
          v-for="mark in operationMarks"
          :key="'op-' + mark.key"
          class="op-mark"
          :class="'op-' + mark.kind.toLowerCase()"
          @click.stop="emitOperation(mark.op)"
        >
          <path
            v-if="mark.kind === 'BUY'"
            :d="`M${mark.x} ${mark.y - 5} l5.5 9 h-11 z`"
          />
          <path
            v-else-if="mark.kind === 'SELL'"
            :d="`M${mark.x} ${mark.y + 5} l5.5 -9 h-11 z`"
          />
          <circle v-else-if="mark.kind === 'DEPOSIT'" :cx="mark.x" :cy="mark.y" r="4.2" />
          <circle v-else-if="mark.kind === 'WITHDRAW'" :cx="mark.x" :cy="mark.y" r="4.2" />
          <path
            v-else
            :d="`M${mark.x - 4} ${mark.y - 4} l8 8 M${mark.x + 4} ${mark.y - 4} l-8 8`"
            fill="none"
          />
          <text
            class="op-label"
            :x="mark.flip ? mark.x - 9 : mark.x + 9"
            :y="mark.y + 3.5"
            :text-anchor="mark.flip ? 'end' : 'start'"
          >{{ mark.label }}</text>
        </g>
        <g
          v-for="mark in operationAggregates"
          :key="'op-agg-' + mark.key"
          class="op-aggregate pointer"
          @click.stop="emitOperation(mark.op)"
        >
          <rect :x="mark.x - 14" :y="mark.y - 9" width="28" height="18" rx="2" />
          <text :x="mark.x" :y="mark.y + 3.5" text-anchor="middle">+{{ mark.count }}</text>
        </g>
      </g>

      <line
        v-if="crosshairX !== null"
        class="crosshair"
        :x1="crosshairX"
        :x2="crosshairX"
        :y1="plotTop"
        :y2="plotTop + plotHeight"
      />

      <defs>
        <clipPath :id="clipId">
          <rect
            :x="plotLeft"
            :y="plotTop"
            :width="plotWidth"
            :height="plotHeight"
          />
        </clipPath>
      </defs>
    </svg>

    <!-- 富 tooltip：时间、原币/汇率/折 CNY、当日操作、校准前标注 -->
    <div
      v-if="tooltip"
      class="chart-tip"
      :style="tooltipStyle"
      @mousemove.stop
      @mouseleave.stop
    >
      <div class="tip-title">{{ tooltip.time }}</div>
      <div class="tip-value">
        <span v-if="tooltip.live" class="tip-live">实时估算</span>
        <span class="tip-caption">{{ tooltip.valueCaption }}</span>
        <b>{{ tooltip.value }}</b>
      </div>
      <div v-if="tooltip.fx" class="tip-fx">{{ tooltip.fx }}</div>
      <div v-if="tooltip.preBaseline" class="tip-frozen">校准前 · 原账记录</div>
      <template v-if="tooltip.ops.length">
        <button
          v-for="op in tooltip.ops"
          :key="'tip-op-' + op.id"
          type="button"
          class="tip-op"
          @click.stop="emitOperation(op)"
        >
          <span>{{ op.glyph }} {{ op.title }}</span>
          <span class="num">{{ op.amount }}</span>
        </button>
        <div class="tip-hint">点这一行看流水详情</div>
      </template>
      <div v-else class="tip-op tip-empty">当日无操作</div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { toArray } from '../utils/format';

interface Plotted {
  index: number;
  x: number;
  y: number;
  raw: Record<string, any>;
  inferred: boolean;
}

interface AxisTick {
  value: number;
  y: number;
  label: string;
}

interface XTick {
  index: number;
  x: number;
  label: string;
  anchor: 'start' | 'middle' | 'end';
}

interface CalibrationMark {
  key: string;
  x: number;
  prevX: number;
  width: number;
  labelX: number;
  labelAnchor: 'start' | 'end';
  label: string;
  raw: Record<string, any>;
}

interface OperationMark {
  key: string;
  kind: string;
  label: string;
  x: number;
  y: number;
  flip: boolean;
  op: Record<string, any>;
}

interface OperationAggregate {
  key: string;
  x: number;
  y: number;
  count: number;
  op: Record<string, any>;
}

let chartSequence = 0;
const clipId = `line-chart-clip-${++chartSequence}`;

const props = withDefaults(defineProps<{
  points: unknown;
  xKey?: string;
  yKey?: string;
  height?: number;
  calibrations?: unknown;
  operations?: unknown;
  curveMode?: 'line' | 'step';
}>(), {
  xKey: 'bucketStart',
  yKey: 'value',
  height: 300,
  calibrations: () => [],
  operations: () => [],
  curveMode: 'line'
});

const emit = defineEmits<{
  (e: 'point', row: Record<string, any>): void;
  (e: 'operation', row: Record<string, any>): void;
  (e: 'calibration', row: Record<string, any>): void;
}>();

const root = ref<HTMLElement | null>(null);
const chartWidth = ref(0);
const chartHeight = computed(() => Math.max(220, Number(props.height) || 300));
const plotLeft = 64;
const plotRight = 20;
const plotTop = 18;
const plotBottom = 46;
let resizeObserver: ResizeObserver | null = null;

function numericValue(value: unknown): number | null {
  if (value === null || value === undefined || value === '') return null;
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : null;
}

const rows = computed(() => toArray<Record<string, any>>(props.points));
const CARRY_FLAG = '__chartCarry';

/* 前端视窗缩放只改变可见范围，不改变接口查询范围。 */
const zoom = ref({ start: 0, end: 1 });
const MIN_VISIBLE_POINTS = 5;
const isDragging = ref(false);
let dragPointerId: number | null = null;
let dragStartClientX = 0;
let dragStartZoom = { start: 0, end: 1 };
let dragMoved = false;

const minZoomSpan = computed(() => {
  const denominator = Math.max(rows.value.length - 1, 1);
  return Math.min(1, (MIN_VISIBLE_POINTS - 1) / denominator);
});

function clampNumber(value: number, minimum: number, maximum: number): number {
  return Math.min(maximum, Math.max(minimum, value));
}

function normalizeZoom(candidate: { start: number; end: number }): { start: number; end: number } {
  const minimum = minZoomSpan.value;
  let start = Number.isFinite(candidate.start) ? candidate.start : 0;
  let end = Number.isFinite(candidate.end) ? candidate.end : 1;
  let span = clampNumber(end - start, minimum, 1);
  const center = (start + end) / 2;
  start = center - span / 2;
  end = center + span / 2;
  if (start < 0) {
    end -= start;
    start = 0;
  }
  if (end > 1) {
    start -= end - 1;
    end = 1;
  }
  return { start: clampNumber(start, 0, 1), end: clampNumber(end, 0, 1) };
}

function setZoom(candidate: { start: number; end: number }): void {
  zoom.value = normalizeZoom(candidate);
}

function resetZoom(): void {
  setZoom({ start: 0, end: 1 });
}

/*
 * 查询窗口里有大量历史缺失点时，默认全窗口会把少数真实点压缩成一条竖线。
 * 初始视窗聚焦到有效数据区间；用户仍可拖拽/滚轮回看整段。
 */
const dataSignature = computed(() => {
  const valid = rows.value
    .map((row, index) => ({ index, valid: numericValue(row[props.yKey]) !== null }))
    .filter(item => item.valid)
    .map(item => item.index);
  return `${rows.value.length}:${props.yKey}:${String(rows.value[0]?.[props.xKey])}:${String(rows.value[rows.value.length - 1]?.[props.xKey])}:${valid[0] ?? '-'}:${valid[valid.length - 1] ?? '-'}`;
});

watch(dataSignature, () => {
  const total = rows.value.length;
  const validIndexes = rows.value
    .map((row, index) => ({ row, index }))
    .filter(item => numericValue(item.row[props.yKey]) !== null)
    .map(item => item.index);
  if (total <= 1 || !validIndexes.length) {
    resetZoom();
    return;
  }
  const first = Math.max(0, validIndexes[0] - 1);
  const last = Math.min(total - 1, validIndexes[validIndexes.length - 1] + 1);
  const denominator = Math.max(total - 1, 1);
  setZoom({ start: first / denominator, end: last / denominator });
}, { immediate: true });

const visibleWindow = computed(() => {
  const total = rows.value.length;
  if (total <= 1) return { first: 0, last: Math.max(total - 1, 0) };
  const maxIndex = total - 1;
  const first = clampNumber(Math.floor(zoom.value.start * maxIndex), 0, maxIndex);
  let last = clampNumber(Math.ceil(zoom.value.end * maxIndex), 0, maxIndex);
  if (last <= first) last = Math.min(maxIndex, first + 1);
  return { first, last };
});

const visibleRows = computed(() => rows.value.slice(visibleWindow.value.first, visibleWindow.value.last + 1));

/*
 * 如果视窗左边界落在缺失段里，用前一个真实值在窗口内延续一条虚线；
 * 这个合成点只用于画线，不渲染数据圆点。
 */
const displayRows = computed<Record<string, any>[]>(() => {
  const items = visibleRows.value;
  if (!items.length) return [];
  const firstValue = numericValue(items[0][props.yKey]);
  if (firstValue !== null) return items;

  let previousValue: number | null = null;
  for (let index = visibleWindow.value.first - 1; index >= 0; index -= 1) {
    const value = numericValue(rows.value[index][props.yKey]);
    if (value !== null) {
      previousValue = value;
      break;
    }
  }
  if (previousValue === null) return items;
  return [{ ...items[0], [props.yKey]: previousValue, [CARRY_FLAG]: true }, ...items.slice(1)];
});

const boundsValues = computed(() => displayRows.value
  .map(row => numericValue(row[props.yKey]))
  .filter((value): value is number => value !== null));
const hasAnyData = computed(() => rows.value.some(row => numericValue(row[props.yKey]) !== null));
const hasData = computed(() => boundsValues.value.length > 0);

const bounds = computed(() => {
  if (!hasData.value) return { min: 0, max: 0, span: 1 };
  const min = Math.min(...boundsValues.value);
  const max = Math.max(...boundsValues.value);
  const rawSpan = max - min;
  // 窄幅恒值时按量级取 2% 余量，避免除零与恒值线贴边。
  const padding = rawSpan > 0 ? rawSpan * 0.08 : Math.max(Math.abs(max) * 0.02, 0.00000001);
  // 非负数据下界不越过 0（保留“现金余额不显示负刻度”意图）；
  // 数据远离零轴时收缩到数据区间附近，避免窄幅曲线被 0 基线压成顶部直线。
  if (rawSpan === 0) {
    const lower = min >= 0 ? Math.max(0, min - padding) : min - padding;
    // 全零数据需保证 span > 0，否则 yAt 除零。
    const upper = max <= 0 ? (min >= 0 ? Math.max(max + padding, 0.00000001) : 0) : max + padding;
    return { min: lower, max: upper, span: upper - lower };
  }
  const lower = min >= 0 ? Math.max(0, min - padding) : min - padding;
  const upper = max <= 0 ? Math.min(0, max + padding) : max + padding;
  return { min: lower, max: upper, span: upper - lower };
});

const plotWidth = computed(() => Math.max(1, chartWidth.value - plotLeft - plotRight));
const plotHeight = computed(() => Math.max(1, chartHeight.value - plotTop - plotBottom));
const hasLiveTail = computed(() => rows.value.some(row => row.live === true));
const dataPlotWidth = computed(() => Math.max(1, plotWidth.value - (hasLiveTail.value ? 80 : 0)));

function xAt(index: number): number {
  const width = Math.max(visibleRows.value.length - 1, 1);
  return plotLeft + (index / width) * dataPlotWidth.value;
}

function yAt(value: number): number {
  return plotTop + ((bounds.value.max - value) / bounds.value.span) * plotHeight.value;
}

const plotted = computed<Plotted[]>(() => {
  if (!hasData.value) return [];
  return displayRows.value.flatMap((row, index) => {
    const raw = numericValue(row[props.yKey]);
    if (raw === null || row[CARRY_FLAG] === true) return [];
    return [{ index, x: xAt(index), y: yAt(raw), raw: row, inferred: false }];
  });
});

function segmentPath(points: Plotted[], carried = false): string {
  if (!points.length) return '';
  const step = props.curveMode === 'step';
  let path = `M${points[0].x} ${points[0].y}`;
  for (let index = 1; index < points.length; index += 1) {
    const point = points[index];
    if (step) {
      // 余额按事件跳变：先维持前值，再在新时点垂直切换。
      path += ` H${point.x} V${point.y}`;
    } else {
      path += ` L${point.x} ${point.y}`;
    }
  }
  return path;
}
const livePlotted = computed(() => plotted.value.find(point => point.raw.live === true) ?? null);

const normalPlotted = computed(() => plotted.value.filter(point => point.raw.live !== true));

const liveConnection = computed<Plotted[] | null>(() => {
  if (!livePlotted.value) return null;
  const previous = [...normalPlotted.value].reverse().find(point => point.index < livePlotted.value!.index);
  if (!previous || livePlotted.value.index !== previous.index + 1) return null;
  return [previous, livePlotted.value];
});

const segments = computed(() => {
  const result: Plotted[][] = [];
  let current: Plotted[] = [];
  for (const point of normalPlotted.value) {
    current.push(point);
    const nextValue = numericValue(displayRows.value[point.index + 1]?.[props.yKey]);
    if (nextValue === null) {
      result.push(current);
      current = [];
    }
  }
  if (current.length) result.push(current);
  return result.filter(segment => segment.length > 1);
});

// 缺失桶不插值：用上一个有效值水平延续；回到下一个真实值前仍保持虚线，明确哪些点不是实际估值。
const carrySegments = computed<Plotted[][]>(() => {
  if (!hasData.value) return [];
  const result: Plotted[][] = [];
  let lastPoint: Plotted | null = null;
  let lastWasReal = false;

  displayRows.value.forEach((row, index) => {
    const raw = numericValue(row[props.yKey]);
    const synthetic = row[CARRY_FLAG] === true;
    if (raw !== null) {
      const point: Plotted = { index, x: xAt(index), y: yAt(raw), raw: row, inferred: synthetic };
      if (lastPoint && (!lastWasReal || point.inferred)) result.push([lastPoint, point]);
      lastPoint = point;
      lastWasReal = !synthetic;
      return;
    }
    if (!lastPoint) return;
    const carried: Plotted = {
      index,
      x: xAt(index),
      y: lastPoint.y,
      raw: { ...row, [props.yKey]: lastPoint.raw[props.yKey] },
      inferred: true
    };
    result.push([lastPoint, carried]);
    lastPoint = carried;
    lastWasReal = false;
  });

  return result;
});

/* ===== 校准标记（设计 §2.3）：锚点前区间红框，reverted 不渲染 ===== */
const activeCalibrations = computed(() => toArray<Record<string, any>>(props.calibrations)
  .filter(item => item.reverted !== true));

const calibrationMarks = computed<CalibrationMark[]>(() => {
  if (!displayRows.value.length) return [];
  const result: CalibrationMark[] = [];
  for (const calibration of activeCalibrations.value) {
    const baseline = parseDateValue(calibration.baselineAt);
    if (!baseline) continue;
    const index = displayRows.value.findIndex(row => {
      const time = parseDateValue(row[props.xKey]);
      return time !== null && time.getTime() >= baseline.getTime();
    });
    if (index < 0) continue;
    const x = xAt(index);
    const prevX = index > 0 ? xAt(index - 1) : x;
    const month = String(baseline.getMonth() + 1).padStart(2, '0');
    const day = String(baseline.getDate()).padStart(2, '0');
    const anchorRight = x > plotLeft + plotWidth.value - 64;
    result.push({
      key: String(calibration.batchId ?? calibration.baselineAt ?? result.length),
      x,
      prevX,
      width: x - prevX,
      labelX: anchorRight ? x - 4 : prevX,
      labelAnchor: anchorRight ? 'end' : 'start',
      label: `校准 ${month}-${day}`,
      raw: calibration
    });
  }
  return result;
});

/* ===== 图内操作标记：按 bucketStart 对齐曲线点，同桶最多 3 个 + 聚合 ===== */
const OPERATION_LABELS: Record<string, string> = {
  BUY: 'B',
  SELL: 'S',
  OPEN: 'O',
  DEPOSIT: 'IN',
  WITHDRAW: 'OUT',
  REVERSE: 'R'
};

/* bucket 时间→可见行索引：一次构建，hover/标记多次 O(1) 查找。 */
const bucketIndexByTime = computed(() => {
  const map = new Map<number, number>();
  displayRows.value.forEach((row, index) => {
    const time = parseDateValue(row[props.xKey]);
    if (time !== null) map.set(time.getTime(), index);
  });
  return map;
});

function operationBucketIndex(row: Record<string, any>): number {
  const bucket = parseDateValue(row.bucketStart ?? row.occurredAt);
  if (bucket === null) return -1;
  return bucketIndexByTime.value.get(bucket.getTime()) ?? -1;
}

const operationGroups = computed(() => {
  const groups = new Map<number, Record<string, any>[]>();
  for (const operation of toArray<Record<string, any>>(props.operations)) {
    const kind = String(operation.kind ?? '').toUpperCase();
    if (!(kind in OPERATION_LABELS)) continue;
    const index = operationBucketIndex(operation);
    if (index < 0) continue;
    const list = groups.get(index) ?? [];
    list.push(operation);
    groups.set(index, list);
  }
  return groups;
});
const operationMarks = computed<OperationMark[]>(() => {
  if (!displayRows.value.length) return [];
  const result: OperationMark[] = [];
  for (const [index, list] of operationGroups.value) {
    if (list.length !== 1) continue;
    const operation = list[0];
    const kind = String(operation.kind ?? '').toUpperCase();
    const value = numericValue(displayRows.value[index][props.yKey]);
    const anchorY = value === null ? plotTop + plotHeight.value / 2 : yAt(value);
    const direction = anchorY > plotTop + plotHeight.value / 2 ? -1 : 1;
    const y = clampNumber(anchorY + direction * 18, plotTop + 10, plotTop + plotHeight.value - 10);
    result.push({
      key: String(operation.id ?? operation.entryId ?? `${index}-single`),
      kind,
      label: OPERATION_LABELS[kind] ?? kind.slice(0, 2),
      x: xAt(index),
      y,
      flip: xAt(index) > plotLeft + plotWidth.value - 64,
      op: operation
    });
  }
  return result;
});

const operationAggregates = computed<OperationAggregate[]>(() => {
  if (!displayRows.value.length) return [];
  const result: OperationAggregate[] = [];
  for (const [index, list] of operationGroups.value) {
    if (list.length <= 1) continue;
    const value = numericValue(displayRows.value[index][props.yKey]);
    const anchorY = value === null ? plotTop + plotHeight.value / 2 : yAt(value);
    const direction = anchorY > plotTop + plotHeight.value / 2 ? -1 : 1;
    const y = clampNumber(anchorY + direction * 18, plotTop + 10, plotTop + plotHeight.value - 10);
    result.push({
      key: `agg-${index}`,
      x: xAt(index),
      y,
      count: list.length,
      op: list[0]
    });
  }
  return result;
});
/* ===== 富 tooltip：原币/汇率/折 CNY、当日操作、校准前标注 ===== */
const hoverIndex = ref<number | null>(null);
const tooltipPosition = ref({ x: 0, y: 0 });

const tooltip = computed(() => {
  if (hoverIndex.value === null || !displayRows.value.length) return null;
  const index = Math.min(hoverIndex.value, displayRows.value.length - 1);
  const row = displayRows.value[index];
  const value = numericValue(row[props.yKey]);

  const glyphs: Record<string, string> = { BUY: '买', SELL: '卖', DEPOSIT: '入', WITHDRAW: '出', REVERSE: '冲' };
  const ops = toArray<Record<string, any>>(props.operations)
    .filter(operation => operationBucketIndex(operation) === index)
    .slice(0, 5)
    .map(operation => {
      const kind = String(operation.kind ?? '').toUpperCase();
      const amount = numericValue(operation.amountCny ?? operation.amount);
      return {
        ...operation,
        id: operation.id ?? operation.entryId,
        glyph: glyphs[kind] ?? '·',
        title: String(operation.symbol ?? operation.accountName ?? operation.name ?? kind),
        amount: amount === null ? '—' : formatValueText(amount)
      };
    });

  const rowTime = parseDateValue(row[props.xKey]);
  const preBaseline = activeCalibrations.value.some(calibration => {
    const baseline = parseDateValue(calibration.baselineAt);
    return baseline !== null && rowTime !== null && rowTime.getTime() < baseline.getTime();
  });

  const showFx = props.yKey === 'valueCny'
    && row.value != null && row.currency && row.fxRateToCny != null;
  const fxText = showFx
    ? `原币 ${formatValueText(numericValue(row.value))} ${String(row.currency)} · 汇率 ${formatValueText(numericValue(row.fxRateToCny))}`
    : '';

  const tooltipTime = row.live === true && row.capturedAt
    ? row.capturedAt
    : row[props.xKey];

  return {
    time: formatDateValue(tooltipTime, true),
    valueCaption: props.yKey === 'valueCny' ? '折 CNY' : '数值',
    live: row.live === true,
    value: value === null ? '—' : formatValueText(value),
    fx: fxText,
    preBaseline,
    ops
  };
});

const tooltipStyle = computed(() => {
  const width = root.value?.clientWidth ?? chartWidth.value;
  const height = root.value?.clientHeight ?? chartHeight.value;
  const estimatedWidth = 300;
  // 覆盖标题 + 余额 + 最多 5 条操作和提示；只在可视区内定位，避免底部 tooltip 被裁剪。
  const estimatedHeight = 190;
  let left = tooltipPosition.value.x + 16;
  if (left + estimatedWidth > width - 4) {
    left = Math.max(4, tooltipPosition.value.x - estimatedWidth - 16);
  }
  let top = tooltipPosition.value.y - 12;
  if (top > height / 2) {
    top = Math.min(top, height - estimatedHeight - 8);
  }
  return {
    left: `${left}px`,
    top: `${Math.max(4, top)}px`
  };
});

const crosshairX = computed<number | null>(() => {
  if (hoverIndex.value === null || !displayRows.value.length) return null;
  const index = Math.min(hoverIndex.value, displayRows.value.length - 1);
  return xAt(index);
});

function onHoverMove(event: MouseEvent): void {
  if (isDragging.value || !hasAnyData.value) return;
  const target = event.target as Element | null;
  // 指针停在可点击的流水行上时冻结位置，否则 tooltip 会追着跑。
  if (target?.closest('.chart-tip')) return;
  const rect = root.value?.getBoundingClientRect();
  if (!rect) return;
  const x = event.clientX - rect.left;
  // 与渲染同比例：有实时尾巴时数据点只铺 dataPlotWidth，右侧 80px 属于虚线延伸区。
  const ratio = clampNumber((x - plotLeft) / dataPlotWidth.value, 0, 1);
  hoverIndex.value = Math.round(ratio * Math.max(displayRows.value.length - 1, 0));
  tooltipPosition.value = { x, y: event.clientY - rect.top };
}

function onHoverLeave(event: MouseEvent): void {
  const related = event.relatedTarget as Node | null;
  if (related && root.value?.contains(related)) return;
  hoverIndex.value = null;
}

function onPointerDown(event: PointerEvent): void {
  if (!hasAnyData.value || event.button !== 0) return;
  dragPointerId = event.pointerId;
  dragStartClientX = event.clientX;
  dragStartZoom = { ...zoom.value };
  dragMoved = false;
  root.value?.setPointerCapture(event.pointerId);
}

function onPointerMove(event: PointerEvent): void {
  if (dragPointerId !== event.pointerId) return;
  const deltaX = event.clientX - dragStartClientX;
  if (!dragMoved && Math.abs(deltaX) > 3) isDragging.value = true;
  if (!isDragging.value) return;
  dragMoved = true;
  const span = dragStartZoom.end - dragStartZoom.start;
  const offset = (deltaX / plotWidth.value) * span;
  setZoom({ start: dragStartZoom.start - offset, end: dragStartZoom.end - offset });
}

function onPointerUp(event: PointerEvent): void {
  if (dragPointerId !== event.pointerId) return;
  dragPointerId = null;
  isDragging.value = false;
}

function emitPoint(row: Record<string, any>): void {
  if (dragMoved) return;
  emit('point', row);
}

function emitOperation(row: Record<string, any>): void {
  if (dragMoved) return;
  hoverIndex.value = null;
  emit('operation', row);
}

function emitCalibration(row: Record<string, any>): void {
  if (dragMoved) return;
  emit('calibration', row);
}

function handleWheel(event: WheelEvent): void {
  if (!hasAnyData.value) return;
  event.preventDefault();
  // 滚轮缩放固定可视窗口右端：放大时左边界右移，缩小时左边界左移。
  const deltaY = event.deltaMode === 1 ? event.deltaY * 16 : event.deltaY;
  const factor = Math.exp(clampNumber(deltaY, -160, 160) * 0.0022);
  const current = zoom.value;
  const currentSpan = current.end - current.start;
  const nextSpan = clampNumber(currentSpan * factor, minZoomSpan.value, 1);
  setZoom({ start: current.end - nextSpan, end: current.end });
}

watch(() => props.points, () => {
  hoverIndex.value = null;
});

const yTicks = computed<AxisTick[]>(() => {
  if (!hasData.value) return [];
  return Array.from({ length: 4 }, (_, index) => {
    const ratio = index / 3;
    const value = bounds.value.max - bounds.value.span * ratio;
    return { value, y: plotTop + plotHeight.value * ratio, label: formatAxisValue(value) };
  });
});

const xTicks = computed<XTick[]>(() => {
  if (!hasData.value) return [];
  const times = visibleRows.value.map(row => parseDateValue(row[props.xKey]));
  const first = times[0];
  const last = times[times.length - 1];

  if (!first || !last || last.getTime() <= first.getTime() || visibleRows.value.length < 2) {
    return indexTicks();
  }

  // 时间轴按本地时间对齐；小时粒度显示 HH:mm，日期粒度只显示 MM-DD。
  const spanMs = last.getTime() - first.getTime();
  const targetCount = Math.max(4, Math.min(14, Math.floor(plotWidth.value / 90)));
  const hourMs = 60 * 60 * 1000;
  const roughStepMs = spanMs / Math.max(targetCount - 1, 1);
  const stepCandidates = [1, 2, 3, 4, 6, 8, 12, 24, 36, 48, 72, 168, 336, 720, 2160, 8760];
  const stepHours = stepCandidates.find(hours => hours * hourMs >= roughStepMs)
    ?? Math.ceil(roughStepMs / hourMs);
  const stepMs = stepHours * hourMs;
  const pointStepMs = spanMs / (visibleRows.value.length - 1);
  const firstDay = startOfDay(first);
  let cursor = firstDay + Math.ceil((first.getTime() - firstDay) / stepMs) * stepMs;
  const ticks: XTick[] = [];
  const seenIndexes = new Set<number>();

  while (cursor <= last.getTime()) {
    const rowIndex = Math.min(visibleRows.value.length - 1, Math.max(0, Math.round((cursor - first.getTime()) / pointStepMs)));
    if (!seenIndexes.has(rowIndex)) {
      seenIndexes.add(rowIndex);
      ticks.push({
        index: rowIndex,
        x: xAt(rowIndex),
        label: formatDateValue(visibleRows.value[rowIndex][props.xKey], stepHours < 24),
        anchor: 'middle'
      });
    }
    cursor += stepMs;
  }

  // 末尾通常代表最新数据点；与上一个刻度保持足够距离时单独显示。
  const lastIndex = visibleRows.value.length - 1;
  const lastTick = ticks[ticks.length - 1];
  const lastX = xAt(lastIndex);
  const lastTime: Date | null = times[lastIndex] ?? null;
  if (lastTick && !seenIndexes.has(lastIndex) && lastX - lastTick.x >= 70) {
    const latestRowTime = parseDateValue(visibleRows.value[lastIndex][props.xKey]);
    const previousRowTime = lastTime && lastTime.getTime() - 5 * hourMs >= 0
      ? new Date(lastTime.getTime() - 5 * hourMs)
      : null;
    const sameDateAsPrevious = latestRowTime !== null && previousRowTime !== null
      && startOfDay(latestRowTime) === startOfDay(previousRowTime);
    ticks.push({
      index: lastIndex,
      x: lastX,
      label: sameDateAsPrevious
        ? formatDateValue(latestRowTime, true).split(' ')[1] ?? '—'
        : formatDateValue(visibleRows.value[lastIndex][props.xKey], stepHours < 24),
      anchor: 'end'
    });
  }
  // 末尾点可能是当前小时的实时估算；与上一个常规刻度超过 4 小时时补一个中间刻度。
  if (lastTick && lastTime && lastTick.index !== lastIndex) {
    const previousTime = parseDateValue(visibleRows.value[lastTick.index][props.xKey]);
    if (previousTime && lastTime.getTime() - previousTime.getTime() >= 4 * hourMs) {
      const contextTime = new Date(lastTime.getTime() - 2 * hourMs);
      const contextIndex = Math.min(lastIndex, Math.max(0,
        Math.round((contextTime.getTime() - first.getTime()) / pointStepMs)));
      if (contextIndex > lastTick.index && contextIndex < lastIndex && !seenIndexes.has(contextIndex)) {
        const contextDate = parseDateValue(visibleRows.value[contextIndex][props.xKey]);
        const sameDayAsLast = contextDate !== null && lastTime !== null
          && startOfDay(contextDate) === startOfDay(lastTime);
        ticks.push({
          index: contextIndex,
          x: xAt(contextIndex),
          label: sameDayAsLast
            ? formatDateValue(visibleRows.value[contextIndex][props.xKey], true).split(' ')[1] ?? '—'
            : formatDateValue(visibleRows.value[contextIndex][props.xKey], stepHours < 24),
          anchor: 'end'
        });
      }
    }
  }
  // 相邻末端刻度在同一日期时只显示时间，避免完整日期把中间时间挤掉。
  if (lastTick && lastTime) {
    const lastTickTime = parseDateValue(visibleRows.value[lastTick.index][props.xKey]);
    if (lastTickTime && startOfDay(lastTickTime) === startOfDay(lastTime)
      && lastTime.getTime() - lastTickTime.getTime() <= 12 * hourMs) {
      lastTick.label = formatDateValue(lastTickTime, true).split(' ')[1] ?? '—';
    }
  }
  return spaceXTicks(ticks);
});

/** X 轴用等宽字体估算标签宽度，避免末端实时点标签和常规刻度重叠。 */
function estimateXTickWidth(label: string): number {
  return Math.max(24, label.length * 6.8 + 2);
}

function xTickBounds(tick: XTick): { start: number; end: number } {
  const width = estimateXTickWidth(tick.label);
  const startOffset = tick.anchor === 'end' ? width
    : tick.anchor === 'start' ? 0
    : width / 2;
  const endOffset = tick.anchor === 'end' ? 0
    : tick.anchor === 'start' ? width
    : width / 2;
  return { start: tick.x - startOffset, end: tick.x + endOffset };
}

function xTicksOverlap(left: XTick, right: XTick, padding = 6): boolean {
  const a = xTickBounds(left);
  const b = xTickBounds(right);
  return Math.max(a.start, b.start) < Math.min(a.end, b.end) + padding;
}

/** 末端最新时间优先保留；中间刻度与首末/已选刻度重叠时跳过。 */
function spaceXTicks(ticks: XTick[]): XTick[] {
  if (ticks.length <= 1) {
    return ticks.map(tick => ({
      ...tick,
      anchor: tick.index === 0 ? 'start' as const : 'end' as const
    }));
  }
  const sorted = [...ticks].sort((left, right) => left.x - right.x);
  const first = sorted[0];
  const last = sorted[sorted.length - 1];
  const firstOverlapLast = xTicksOverlap(first, last);
  const chosen: XTick[] = [];
  if (!firstOverlapLast) chosen.push(first);
  const reserved = firstOverlapLast ? [last] : [first, last];
  for (const tick of sorted.slice(1, -1)) {
    const conflicts = [...reserved, ...chosen].some(item => xTicksOverlap(tick, item));
    if (!conflicts) chosen.push(tick);
  }
  if (!firstOverlapLast) chosen.push(last);
  return chosen;
}

function indexTicks(): XTick[] {
  const count = Math.min(8, visibleRows.value.length);
  if (!count) return [];
  if (count === 1) {
    return [{ index: 0, x: plotLeft, label: formatDateValue(visibleRows.value[0][props.xKey], true), anchor: 'start' }];
  }
  const indexes = [...new Set(Array.from({ length: count }, (_, index) =>
    Math.round((index / (count - 1)) * (visibleRows.value.length - 1))))];
  return indexes.map((rowIndex, position) => ({
    index: rowIndex,
    x: xAt(rowIndex),
    label: formatDateValue(visibleRows.value[rowIndex][props.xKey], true),
    anchor: position === 0 ? 'start' : position === indexes.length - 1 ? 'end' : 'middle'
  }));
}

const zeroLineY = computed<number | null>(() => {
  if (!hasData.value || bounds.value.min > 0 || bounds.value.max < 0) return null;
  return plotTop + ((bounds.value.max - 0) / bounds.value.span) * plotHeight.value;
});

function formatAxisValue(value: number): string {
  const span = bounds.value.span;
  const digits = span < 0.001 ? 7 : span < 0.01 ? 6 : span < 0.1 ? 5 : span < 1 ? 4 : span < 100 ? 2 : 0;
  return value.toLocaleString('zh-CN', { minimumFractionDigits: digits, maximumFractionDigits: digits });
}

function formatValueText(value: number | null): string {
  if (value === null || !Number.isFinite(value)) return '—';
  const abs = Math.abs(value);
  const digits = abs >= 10000 ? 0 : abs >= 100 ? 2 : abs >= 1 ? 2 : 4;
  return value.toLocaleString('zh-CN', { minimumFractionDigits: digits, maximumFractionDigits: digits });
}

function parseDateValue(value: unknown): Date | null {
  if (value instanceof Date && !Number.isNaN(value.getTime())) return value;
  const text = String(value ?? '').trim();
  const localDateTime = text.match(/^(\d{4})-(\d{2})-(\d{2})(?:[ T](\d{2}):(\d{2})(?::(\d{2}))?)?/);
  if (localDateTime) {
    const [, year, month, day, hour = '0', minute = '0', second = '0'] = localDateTime;
    const date = new Date(Number(year), Number(month) - 1, Number(day), Number(hour), Number(minute), Number(second));
    return Number.isNaN(date.getTime()) ? null : date;
  }
  const parsed = new Date(text);
  return Number.isNaN(parsed.getTime()) ? null : parsed;
}

function startOfDay(date: Date | null): number {
  if (!date) return 0;

  return new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime();
}

function formatDateValue(value: unknown, includeTime = false): string {
  const date = parseDateValue(value);
  if (!date) return String(value ?? '');
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  const dateText = `${month}-${day}`;
  if (!includeTime) return dateText;
  const hour = String(date.getHours()).padStart(2, '0');
  const minute = String(date.getMinutes()).padStart(2, '0');
  return `${dateText} ${hour}:${minute}`;
}

onMounted(() => {
  const updateWidth = () => {
    chartWidth.value = Math.max(0, root.value?.clientWidth ?? 0);
  };
  updateWidth();
  resizeObserver = new ResizeObserver(updateWidth);
  if (root.value) {
    resizeObserver.observe(root.value);
    root.value.addEventListener('wheel', handleWheel, { passive: false });
  }
});

onBeforeUnmount(() => {
  root.value?.removeEventListener('wheel', handleWheel);
  resizeObserver?.disconnect();
});
</script>

<style scoped>
.chart-box {
  width: 100%;
  min-width: 0;
  overflow: hidden;
  touch-action: pan-y;
  position: relative;
}

.chart-box.interactive {
  cursor: grab;
}

.chart-box.interactive.dragging {
  cursor: grabbing;
  user-select: none;
}

.chart-box svg {
  display: block;
  width: 100%;
  height: 100%;
  overflow: hidden;
}

.axis-grid line {
  stroke: #dfe2d9;
  stroke-width: 1;
  stroke-dasharray: 4 5;
}

.axis-line,
.zero-line {
  stroke: #b8bdb3;
  stroke-width: 1;
}

.zero-line {
  stroke-dasharray: 4 5;
}

.y-axis-labels text,
.x-axis-labels text {
  fill: #666b63;
  font-family: "Cascadia Mono", Consolas, monospace;
  font-size: 11px;
}

.carry-line {
  opacity: 0.72;
}

.pointer {
  cursor: pointer;
}

.live-pointer {
  filter: drop-shadow(0 0 2px rgba(133, 80, 15, 0.28));
}

.live-line {
  opacity: 0.9;
}


.crosshair {
  stroke: #7d8279;
  stroke-width: 1;
  stroke-dasharray: 3 3;
  pointer-events: none;
}

/* 校准标记 */
.cal-mark {
  cursor: pointer;
}

.cal-region {
  fill: rgba(174, 53, 41, 0.08);
  stroke: #ae3529;
  stroke-width: 1;
  stroke-dasharray: 5 4;
}

.cal-label {
  fill: #ae3529;
  font-size: 11px;
  font-weight: 600;
}

.cal-hit {
  cursor: pointer;
}

/* 操作标记：买入/卖出用方向三角形，出入金用圆点，贴近设计稿语义。 */
.op-mark {
  cursor: pointer;
}

.op-mark path {
  stroke-width: 0;
}

.op-mark circle {
  stroke-width: 0;
}

.op-buy path {
  fill: #ae3529;
}

.op-sell path {
  fill: #2e6350;
}

.op-deposit circle {
  fill: #85500f;
}

.op-withdraw circle {
  fill: #3c637f;
}

.op-reverse path {
  stroke: #7c817a;
  stroke-width: 1.4;
  stroke-dasharray: 2 1.6;
}

.op-label {
  fill: #666b63;
  font-family: "Cascadia Mono", Consolas, monospace;
  font-size: 11px;
  letter-spacing: 0.04em;
}

.op-mark:hover .op-label {
  fill: #1b1e1c;
}

.op-aggregate rect {
  fill: #f6f5ee;
  stroke: #b8bdb3;
}

.op-aggregate text {
  fill: #666b63;
  font-size: 10px;
}

/* 富 tooltip */
.chart-tip {
  position: absolute;
  z-index: 20;
  min-width: 180px;
  max-width: 300px;
  padding: 8px 10px;
  background: rgba(27, 30, 28, 0.94);
  border-radius: 5px;
  color: #e7e9e2;
  font-size: 12px;
  line-height: 1.5;
  pointer-events: auto;
  box-shadow: 0 4px 14px rgba(0, 0, 0, 0.25);
}

.tip-title {
  color: #f2f2ec;
  font-weight: 600;
  margin-bottom: 2px;
}

.tip-value .tip-caption {
  color: #aab0a6;
  margin-right: 6px;
}

.tip-value b {
  font-family: "Cascadia Mono", Consolas, monospace;
}

.tip-live {
  display: inline-block;
  margin-right: 6px;
  padding: 1px 4px;
  border: 1px solid rgba(232, 164, 155, 0.6);
  border-radius: 3px;
  color: #f3d3b6;
  font-size: 10px;
  line-height: 1.4;
}

.tip-fx {
  color: #aab0a6;
  font-size: 11px;
}

.tip-frozen {
  margin-top: 2px;
  color: #e8a49b;
  font-size: 11px;
}

.tip-op {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  margin-top: 3px;
  padding: 2px 4px;
  background: transparent;
  border: 0;
  border-radius: 3px;
  color: #e7e9e2;
  font-size: 11px;
  text-align: left;
  cursor: pointer;
}

.tip-op:hover {
  background: rgba(255, 255, 255, 0.12);
}

.tip-op .num {
  font-family: "Cascadia Mono", Consolas, monospace;
}

.tip-empty {
  cursor: default;
  color: #aab0a6;
}

.tip-hint {
  margin-top: 2px;
  color: #8b9288;
  font-size: 10px;
}
</style>



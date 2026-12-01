<template>
  <div v-hover-dismiss="closePopover">
  <el-popover
    v-model:visible="visible"
    trigger="click"
    placement="bottom-start"
    :width="320"
    popper-class="ledger-dt-popover"
  >
    <template #reference>
      <el-input
        :model-value="displayValue"
        :placeholder="placeholder"
        :disabled="disabled"
        readonly
        class="ledger-dt-trigger"
      >
        <template #prefix>
          <el-icon><Calendar /></el-icon>
        </template>
      </el-input>
    </template>

    <div class="ledger-dt-panel">
      <div class="ledger-dt-head">
        <el-button text circle size="small" aria-label="上个月" @click="moveMonth(-1)">‹</el-button>
        <strong class="num">{{ calendarYear }} 年 {{ calendarMonth + 1 }} 月</strong>
        <el-button text circle size="small" aria-label="下个月" @click="moveMonth(1)">›</el-button>
      </div>

      <div class="ledger-dt-week">
        <span v-for="weekday in WEEKDAYS" :key="weekday">{{ weekday }}</span>
      </div>

      <div class="ledger-dt-grid">
        <button
          v-for="cell in calendarCells"
          :key="cell.key"
          type="button"
          class="ledger-dt-day"
          :class="{
            out: cell.out,
            today: cell.key === todayKey,
            on: cell.key === selectedDate
          }"
          :disabled="cell.disabled"
          @click="selectDay(cell)"
        >{{ cell.day }}</button>
      </div>

      <div class="ledger-dt-time">
        <span>时间</span>
        <el-input-number
          v-model="selectedHour"
          :min="0"
          :max="hourMax"
          :precision="0"
          size="small"
          controls-position="right"
          class="dt-unit"
          @change="commitDraft"
        />
        <span class="dt-colon">:</span>
        <el-input-number
          v-model="selectedMinute"
          :min="0"
          :max="minuteMax"
          :precision="0"
          size="small"
          controls-position="right"
          class="dt-unit"
          @change="commitDraft"
        />
      </div>

      <div class="ledger-dt-actions">
        <el-button size="small" @click="selectNow">现在</el-button>
        <el-button type="primary" size="small" @click="finish">完成</el-button>
      </div>
    </div>
  </el-popover>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { hoverDismiss } from '../directives/hoverDismiss';
import { Calendar } from '@element-plus/icons-vue';

interface CalendarCell {
  key: string;
  day: number;
  out: boolean;
  disabled: boolean;
}

const props = withDefaults(defineProps<{
  modelValue?: string;
  placeholder?: string;
  disabled?: boolean;
}>(), {
  placeholder: '选择日期和时间',
  disabled: false
});

const emit = defineEmits<{ (e: 'update:modelValue', value: string): void }>();

function closePopover(): void {
  visible.value = false;
}

const WEEKDAYS = ['一', '二', '三', '四', '五', '六', '日'];

const visible = ref(false);
const calendarYear = ref(new Date().getFullYear());
const calendarMonth = ref(new Date().getMonth());
const selectedDate = ref('');
const selectedHour = ref(0);
const selectedMinute = ref(0);

const displayValue = computed(() => props.modelValue
  ? props.modelValue.replace('T', ' ')
  : '');

const todayKey = computed(() => dateKey(new Date()));
const hourMax = computed(() => selectedDate.value === todayKey.value ? new Date().getHours() : 23);
const minuteMax = computed(() => {
  if (selectedDate.value !== todayKey.value) return 59;
  const now = new Date();
  return Number(selectedHour.value) === now.getHours() ? now.getMinutes() : 59;
});

const calendarCells = computed<CalendarCell[]>(() => {
  const first = new Date(calendarYear.value, calendarMonth.value, 1);
  const mondayOffset = (first.getDay() + 6) % 7;
  const start = new Date(calendarYear.value, calendarMonth.value, 1 - mondayOffset);
  return Array.from({ length: 42 }, (_, index) => {
    const date = new Date(start.getFullYear(), start.getMonth(), start.getDate() + index);
    const key = dateKey(date);
    return {
      key,
      day: date.getDate(),
      out: date.getMonth() !== calendarMonth.value,
      disabled: key > todayKey.value
    };
  });
});

function twoDigits(value: number): string {
  return String(value).padStart(2, '0');
}

function dateKey(date: Date): string {
  return `${date.getFullYear()}-${twoDigits(date.getMonth() + 1)}-${twoDigits(date.getDate())}`;
}

function initializeFromValue(): void {
  const matched = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?/.exec(props.modelValue ?? '');
  const date = matched
    ? new Date(Number(matched[1]), Number(matched[2]) - 1, Number(matched[3]),
      Number(matched[4]), Number(matched[5]), Number(matched[6] ?? 0))
    : new Date();
  calendarYear.value = date.getFullYear();
  calendarMonth.value = date.getMonth();
  selectedDate.value = dateKey(date);
  selectedHour.value = date.getHours();
  selectedMinute.value = date.getMinutes();
}

function selectDay(cell: CalendarCell): void {
  if (cell.disabled) return;
  selectedDate.value = cell.key;
  const date = new Date(`${cell.key}T00:00:00`);
  if (cell.out) {
    calendarYear.value = date.getFullYear();
    calendarMonth.value = date.getMonth();
  }
  clampTodayTime();
  commitDraft();
}

function commitDraft(): void {
  if (!selectedDate.value) return;
  clampTodayTime();
  emit('update:modelValue',
    `${selectedDate.value}T${twoDigits(Number(selectedHour.value))}:${twoDigits(Number(selectedMinute.value))}:00`);
}

function selectNow(): void {
  const now = new Date();
  calendarYear.value = now.getFullYear();
  calendarMonth.value = now.getMonth();
  selectedDate.value = dateKey(now);
  selectedHour.value = now.getHours();
  selectedMinute.value = now.getMinutes();
  commitDraft();
}

function finish(): void {
  if (!props.modelValue) commitDraft();
  visible.value = false;
}

function moveMonth(offset: number): void {
  const date = new Date(calendarYear.value, calendarMonth.value + offset, 1);
  calendarYear.value = date.getFullYear();
  calendarMonth.value = date.getMonth();
}

function clampTodayTime(): void {
  if (selectedDate.value !== todayKey.value) return;
  const now = new Date();
  if (Number(selectedHour.value) > now.getHours()) {
    selectedHour.value = now.getHours();
    selectedMinute.value = now.getMinutes();
  } else if (Number(selectedHour.value) === now.getHours()
      && Number(selectedMinute.value) > now.getMinutes()) {
    selectedMinute.value = now.getMinutes();
  }
}

watch(visible, value => {
  if (value) initializeFromValue();
});
</script>

<style scoped>
.ledger-dt-trigger {
  width: 100%;
}

.ledger-dt-panel {
  user-select: none;
}

.ledger-dt-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.ledger-dt-head strong {
  font-size: 13px;
}

.ledger-dt-week,
.ledger-dt-grid {
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  gap: 2px;
}

.ledger-dt-week span {
  padding: 3px 0;
  color: var(--ink-3);
  font-size: 11px;
  text-align: center;
}

.ledger-dt-day {
  height: 30px;
  padding: 0;
  border: 0;
  border-radius: 3px;
  background: transparent;
  color: var(--ink);
  font: 12px "Cascadia Mono", Consolas, monospace;
  cursor: pointer;
}

.ledger-dt-day:hover:not(:disabled) {
  background: #f0f1e8;
}

.ledger-dt-day.out {
  color: var(--ink-3);
  opacity: 0.5;
}

.ledger-dt-day.today {
  box-shadow: inset 0 0 0 1px var(--ink-3);
}

.ledger-dt-day.on {
  background: var(--ink);
  color: #f7f7f2;
  font-weight: 600;
}

.ledger-dt-day:disabled {
  opacity: 0.22;
  cursor: not-allowed;
}

.ledger-dt-time {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--rule);
}

.ledger-dt-time > span:first-child {
  margin-right: auto;
  color: var(--ink-3);
  font-size: 12px;
}

.dt-unit {
  width: 74px;
}

.dt-colon {
  color: var(--ink-3);
  font-family: "Cascadia Mono", Consolas, monospace;
}

.ledger-dt-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
</style>

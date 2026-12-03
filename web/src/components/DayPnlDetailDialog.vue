<template>
  <el-dialog
    v-model="visible"
    :title="title"
    width="880px"
    top="7vh"
    destroy-on-close
    @open="load"
  >
    <div v-if="loading" v-loading="true" class="dialog-loading" />

    <template v-else>
      <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />

      <template v-if="bucket">
        <div class="summary-grid">
          <div class="summary-card">
            <span>财务日</span>
            <strong>{{ formatDate(bucket.bucketStart) }}</strong>
          </div>
          <div class="summary-card">
            <span>当日盈亏</span>
            <strong class="num" :class="pnlClass(bucket.periodPnl)">{{ formatMoney(bucket.periodPnl) }}</strong>
          </div>
          <div class="summary-card">
            <span>分项合计</span>
            <strong class="num">{{ formatMoney(bucket.sumItemsPnl) }}</strong>
          </div>
          <div class="summary-card">
            <span>口径状态</span>
            <strong>
              <span class="status-pill" :class="isProvisional ? 'provisional' : 'final'">
                <i aria-hidden="true" />
                {{ isProvisional ? '进行中' : '已日结' }}
              </span>
            </strong>
          </div>
        </div>

        <el-alert
          v-if="isProvisional"
          type="warning"
          show-icon
          :closable="false"
          title="该财务日尚未完成 EOD 快照，金额会随后续估值变化"
          class="mb"
        />
        <el-alert
          v-if="!fromAttribution"
          type="info"
          show-icon
          :closable="false"
          title="该财务日暂无归因明细，先展示日收益汇总"
          class="mb"
        />

        <div class="table-scroll">
          <table class="data">
            <thead>
              <tr>
                <th>标的</th><th>期初市值</th><th>期末市值</th><th>买入</th><th>卖出</th><th>汇兑</th><th>盈亏</th><th>状态</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in items" :key="String(item.assetId)">
                <td>
                  <strong>{{ item.symbol ?? '—' }}</strong>
                  <small class="item-name">{{ item.name ?? '' }}</small>
                </td>
                <td class="num">{{ formatMoney(item.beginMv) }}</td>
                <td class="num">{{ formatMoney(item.endMv) }}</td>
                <td class="num">{{ formatMoney(item.buyCash) }}</td>
                <td class="num">{{ formatMoney(item.sellCash) }}</td>
                <td class="num">{{ formatMoney(item.fxPnl) }}</td>
                <td class="num" :class="pnlClass(item.pnl)">{{ formatMoney(item.pnl) }}</td>
                <td class="session-status" :class="{ ended: item.sessionEnded === true }">
                  {{ item.sessionEnded === true ? '结束' : '进行中' }}
                </td>
              </tr>
              <tr v-if="!items.length">
                <td colspan="8" class="empty">当日暂无持仓分项</td>
              </tr>
            </tbody>
          </table>
        </div>

        <div class="dialog-footer-note">
          <span v-if="!fromAttribution">主要贡献：{{ topContributors }}</span>
          <span v-else>标的 {{ items.length }} 个</span>
          <span>{{ bucket.passed === true ? '口径通过' : '口径不通过' }}</span>
        </div>
      </template>

      <div v-else class="empty">当日暂无收益数据</div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { dashboardApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, formatDate, formatMoney, toRecord } from '../utils/format';

const props = defineProps<{
  modelValue: boolean;
  date?: string | null;
  provisional?: boolean;
}>();

const emit = defineEmits<{ (event: 'update:modelValue', value: boolean): void }>();

const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value)
});

const loading = ref(false);
const errorMessage = ref('');
const bucket = ref<Record<string, any> | null>(null);
const items = ref<Record<string, any>[]>([]);
const fromAttribution = ref(true);
let requestSequence = 0;
const title = computed(() => (props.date ? `收益详情 · ${props.date}` : '收益详情'));

const isProvisional = computed(() => {
  const serverValue = toRecord(bucket.value).provisional;
  return serverValue === undefined || serverValue === null
    ? props.provisional === true
    : serverValue === true;
});

watch(
  () => [props.modelValue, props.date],
  ([visible]) => {
    if (visible) void load();
  },
  { immediate: true }
);

async function load(): Promise<void> {
  if (!props.date) return;
  const sequence = ++requestSequence;
  loading.value = true;
  errorMessage.value = '';
  try {
    const attribution = await dashboardApi.pnlDetail(props.date);
    let selected = Array.isArray(attribution.buckets) && attribution.buckets.length ? attribution.buckets[0] : null;
    fromAttribution.value = true;

    // 兼容后端还没重启到新口径的场景：日历汇总一定有值时，弹框至少不能显示“暂无收益数据”。
    if (!selected) {
      const fallback = await dashboardApi.returnsSummary({
        from: props.date,
        to: props.date,
        granularity: 'DAY',
        pageNo: 1,
        pageSize: 1
      });
      const fallbackItems = toRecord(fallback.buckets).items;
      selected = Array.isArray(fallbackItems) && fallbackItems.length ? fallbackItems[0] : null;
      fromAttribution.value = false;
    }

    if (sequence !== requestSequence) return;
    bucket.value = selected ? {
      ...selected,
      periodPnl: selected.periodPnl ?? selected.dailyPnl,
      sumItemsPnl: selected.sumItemsPnl ?? selected.dailyPnl
    } : null;
    const nextItems = toRecord(bucket.value).items;
    items.value = Array.isArray(nextItems) ? nextItems : [];
  } catch (error) {
    if (sequence === requestSequence) {
      errorMessage.value = getErrorMessage(error, '收益详情加载失败');
    }
  } finally {
    if (sequence === requestSequence) loading.value = false;
  }
}

const topContributors = computed(() => {
  const rows = toRecord(bucket.value).topContributors;
  const list = Array.isArray(rows) ? rows : [];
  if (!list.length) return '—';
  return list.slice(0, 2)
    .map(row => `${String(row.symbol ?? '—')} ${formatMoney(row.pnl)}`)
    .join('；');
});

function pnlClass(value: unknown): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed === 0) return '';
  return parsed > 0 ? 'pos' : 'neg';
}
</script>

<style scoped>
.dialog-loading {
  height: 240px;
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 16px;
}

.summary-card {
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--rule);
  border-radius: 4px;
  background: var(--sheet);
}

.summary-card span {
  display: block;
  color: var(--ink-3);
  font-size: 11px;
}

.summary-card strong {
  display: block;
  margin-top: 3px;
  font-size: 16px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
}

.status-pill i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: currentColor;
}

.status-pill.final {
  color: #3c637f;
  background: #e8f0f5;
}

.status-pill.provisional {
  color: #8a5209;
  background: #fff4e1;
}

.item-name {
  display: block;
  color: var(--ink-3);
  font-size: 11px;
}

.session-status {
  color: #976206;
  font-size: 12px;
  white-space: nowrap;
}
.session-status.ended {
  color: #3c637f;
}

.dialog-footer-note {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  margin-top: 12px;
  color: var(--ink-3);
  font-size: 12px;
}

@media (max-width: 760px) {
  .summary-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>

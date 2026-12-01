<template>
  <div class="page">
    <header class="page-header">
      <div>
        <h1>流水</h1>
        <p>买卖、红冲与出入金统一游标分页；修订、反向凭证与校准前只读状态均由服务端返回。</p>
      </div>
      <div class="flex">
        <el-button type="primary" @click="entryDialogVisible = true">记一笔</el-button>
        <el-button @click="calibrationVisible = true">账实核对</el-button>
        <el-button @click="load">刷新</el-button>
      </div>
    </header>

    <div class="card filters">
      <el-select v-hover-dismiss v-model="filters.types" clearable placeholder="流水类型" @change="resetAndLoad">
        <el-option value="BUY,SELL,REVERSE,DEPOSIT,WITHDRAW" label="全部" />
        <el-option value="BUY,SELL" label="买卖" />
        <el-option value="DEPOSIT,WITHDRAW" label="出入金" />
        <el-option value="REVERSE" label="红冲" />
      </el-select>
      <el-input v-model.number="filters.assetId" placeholder="标的 ID" clearable @change="resetAndLoad" />
      <el-input v-model.number="filters.accountId" placeholder="账户 ID" clearable @change="resetAndLoad" />
      <div class="hover-dismiss" v-hover-dismiss>
  <el-date-picker v-model="filters.from" type="date" value-format="YYYY-MM-DD" @change="resetAndLoad" />
</div>
      <div class="hover-dismiss" v-hover-dismiss>
  <el-date-picker v-model="filters.to" type="date" value-format="YYYY-MM-DD" @change="resetAndLoad" />
</div>
      <el-button type="primary" @click="resetAndLoad">查询</el-button>
    </div>

    <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />

    <section class="card mb">
      <div v-if="loading" v-loading="true" style="height: 240px"></div>
      <template v-else>
        <div class="table-scroll">
          <table class="data">
            <thead>
              <tr>
                <th>时间</th><th>类型</th><th>标的/账户</th><th>数量</th><th>价格</th>
                <th>金额</th><th>折 CNY</th><th>备注</th><th>标记</th><th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in items" :key="String(item.source) + String(item.id)" :class="{ void: item.voided, pre: item.preBaseline }">
                <td>{{ formatDateTime(item.occurredAt) }}</td>
                <td><span class="tag" :class="String(item.kind).toLowerCase()">{{ item.kind }}</span></td>
                <td>{{ item.symbol ?? item.accountName ?? '—' }}</td>
                <td class="num">{{ formatQty(item.quantity) }}</td>
                <td class="num">{{ formatMoney(item.price, item.currency) }}</td>
                <td class="num">{{ formatMoney(item.amount, item.currency) }}</td>
                <td class="num">{{ formatMoney(item.amountCny) }}</td>
                <td>{{ item.note ?? '—' }}</td>
                <td>
                  <span v-if="item.voided" class="tag void">已作废</span>
                  <span v-if="item.reverseOf" class="tag reverse">反向凭证</span>
                  <span v-if="item.revisionNo > 0" class="tag preview">已更正</span>
                  <span v-if="item.preBaseline" class="tag preview">校准前</span>
                </td>
                <td><el-button text size="small" @click="openEntry(item)">详情</el-button></td>
              </tr>
              <tr v-if="!items.length"><td colspan="10" class="empty">暂无流水</td></tr>
            </tbody>
          </table>
        </div>
        <CursorPager
          :prev-cursor="result.prevCursor"
          :next-cursor="result.nextCursor"
          :has-more="result.hasMore"
          :direction="direction"
          @prev="goPrev"
          @next="goNext"
        />
      </template>
    </section>

    <section class="grid grid-2">
      <div class="card">
        <div class="card-title"><h3>批量补录跟踪</h3></div>
        <el-form label-width="88px">
          <el-form-item label="批次 ID">
            <el-input v-model="batchId" placeholder="提交批量补录后自动带入" />
          </el-form-item>
        </el-form>
        <div class="toolbar">
          <el-button type="primary" :loading="batchLoading" @click="loadBatch">查询批次</el-button>
        </div>
        <el-alert v-if="batchError" type="error" show-icon :closable="false" :title="batchError" class="mb" />
        <el-alert v-if="batchIssue" type="warning" show-icon :closable="false" :title="batchIssue" class="mb" />
        <div v-if="batchResult" class="table-scroll">
          <table class="data">
            <tbody>
              <tr><td>状态</td><td>{{ batchResult.state }}</td></tr>
              <tr><td>操作</td><td>{{ batchResult.operation }}</td></tr>
              <tr><td>发布版本</td><td>{{ batchResult.publishedVersion ?? '—' }}</td></tr>
              <tr><td>尝试次数</td><td>{{ batchResult.attemptNo ?? '—' }}</td></tr>
              <tr><td>更新时间</td><td>{{ formatDateTime(batchResult.updatedAt) }}</td></tr>
            </tbody>
          </table>
          <pre class="small">{{ JSON.stringify(batchResult.result ?? batchResult.error, null, 2) }}</pre>
        </div>
      </div>

      <div class="card">
        <div class="card-title"><h3>流水汇总</h3><span class="small muted">服务端全区间口径</span></div>
        <div class="table-scroll">
          <table class="data">
            <tbody>
              <tr><td>笔数</td><td class="num">{{ summary.count ?? '—' }}</td></tr>
              <tr><td>净现金影响 CNY</td><td class="num">{{ formatMoney(summary.netCashImpact) }}</td></tr>
            </tbody>
          </table>
        </div>
      </div>
    </section>

    <LedgerEntryDialog v-model="entryDialogVisible" />
    <CalibrationDialog v-model="calibrationVisible" @refreshed="load" />
    <EntryDetailDialog v-model="detail.visible" :source="detail.source" :id="detail.id" @refreshed="load" />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import CalibrationDialog from '../components/CalibrationDialog.vue';
import CursorPager from '../components/CursorPager.vue';
import EntryDetailDialog from '../components/EntryDetailDialog.vue';
import LedgerEntryDialog from '../components/LedgerEntryDialog.vue';
import { ledgerApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, formatDateTime, formatMoney, formatQty, localDate, localDateDaysAgo, toArray, toRecord } from '../utils/format';
import { onLedgerRefreshed } from '../utils/events';

const loading = ref(false);
const errorMessage = ref('');
const result = ref<Record<string, any>>({});
const direction = ref<'next' | 'prev'>('next');
const entryDialogVisible = ref(false);
const calibrationVisible = ref(false);
const batchId = ref('');
const batchResult = ref<Record<string, any> | null>(null);
const batchLoading = ref(false);
const batchError = ref('');
const filters = reactive({
  types: '',
  assetId: undefined as number | undefined,
  accountId: undefined as number | undefined,
  from: localDateDaysAgo(365),
  to: localDate(),
  limit: 20,
  cursor: undefined as string | undefined
});
const detail = reactive<{ visible: boolean; source: string; id?: number | null }>({
  visible: false, source: 'TRADE', id: null
});

const items = computed(() => toArray<Record<string, any>>(result.value.items));
const summary = computed(() => toRecord(result.value.summary));
const batchIssue = computed(() => {
  if (!batchResult.value) return '';
  const error = toRecord(batchResult.value.error);
  const payload = toRecord(batchResult.value.result);
  const conflicts = toArray<Record<string, any>>(payload.conflicts);
  const failures = toArray<Record<string, any>>(payload.failures);
  if (conflicts.length) return '首条冲突：' + formatDateTime(conflicts[0].occurredAt) + ' ' + String(conflicts[0].reason ?? '');
  if (failures.length) return '首条失败：' + String(failures[0].message ?? failures[0].reason ?? JSON.stringify(failures[0]));
  if (error.message || error.reason) return '批次失败：' + String(error.message ?? error.reason);
  return '';
});

async function load(): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    result.value = await ledgerApi.entries({
      types: filters.types,
      assetId: filters.assetId,
      accountId: filters.accountId,
      from: filters.from,
      to: filters.to,
      limit: filters.limit,
      cursor: filters.cursor,
      direction: direction.value
    });
  } catch (error) {
    result.value = {};
    errorMessage.value = getErrorMessage(error, '流水加载失败');
  } finally {
    loading.value = false;
  }
}

function resetAndLoad(): void {
  filters.cursor = undefined;
  direction.value = 'next';
  void load();
}

function goNext(): void {
  filters.cursor = result.value.nextCursor == null ? undefined : String(result.value.nextCursor);
  direction.value = 'next';
  void load();
}

function goPrev(): void {
  filters.cursor = result.value.prevCursor == null ? undefined : String(result.value.prevCursor);
  direction.value = 'prev';
  void load();
}

function openEntry(item: Record<string, any>): void {
  detail.source = String(item.source ?? 'TRADE');
  detail.id = Number(item.id);
  detail.visible = true;
}

async function loadBatch(): Promise<void> {
  const id = Number(batchId.value);
  if (!Number.isFinite(id) || id <= 0) return;
  batchLoading.value = true;
  batchError.value = '';
  try {
    batchResult.value = await ledgerApi.batchResult(id);
  } catch (error) {
    batchResult.value = null;
    batchError.value = getErrorMessage(error, '批次查询失败');
  } finally {
    batchLoading.value = false;
  }
}

function handleRefresh(event: Event): void {
  const detail = (event as CustomEvent<number | string | undefined>).detail;
  if (typeof detail === 'number' || typeof detail === 'string') batchId.value = String(detail);
  resetAndLoad();
  if (batchId.value) void loadBatch();
}

function handlePendingBatch(event: Event): void {
  const id = (event as CustomEvent<number | string>).detail;
  batchId.value = String(id);
  void loadBatch();
}

onMounted(() => {
  window.addEventListener('chamber:ledger-refreshed', handleRefresh);
  window.addEventListener('chamber:ledger-batch-pending', handlePendingBatch);
  void load();
});

onBeforeUnmount(() => {
  window.removeEventListener('chamber:ledger-refreshed', handleRefresh);
  window.removeEventListener('chamber:ledger-batch-pending', handlePendingBatch);
});
</script>

<style scoped>
pre { white-space: pre-wrap; word-break: break-all; margin: 10px 0 0; color: var(--ink-2); }
</style>

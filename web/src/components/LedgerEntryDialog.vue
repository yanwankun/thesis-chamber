<template>
  <el-dialog
    v-model="visible"
    title="记一笔"
    width="780px"
    :close-on-click-modal="false"
    destroy-on-close
    @open="loadOptions"
  >
    <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />
    <el-alert
      v-if="precheckResult"
      :type="precheckValid ? 'success' : 'warning'"
      show-icon
      :closable="false"
      title="预检结果"
      class="mb"
    >
      <div>{{ precheckSummary }}</div>
    </el-alert>

    <el-tabs v-model="mode">
      <el-tab-pane label="买卖" name="TRADE">
        <el-form label-width="96px" class="form-grid">
          <el-form-item label="标的">
            <el-select
              v-hover-dismiss
              v-model="tradeAssetKey"
              filterable
              remote
              clearable
              reserve-keyword
              :remote-method="searchTradeAssets"
              :loading="searchingTradeAssets"
              placeholder="输入代码或名称搜索已支持标的"
              @change="chooseTradeAsset"
              @clear="clearTradeAssetSearch"
            >
              <el-option-group v-if="assets.length" label="已登记标的">
                <el-option
                  v-for="item in assets"
                  :key="'asset:' + item.id"
                  :value="'asset:' + item.id"
                  :label="item.symbol + ' · ' + (item.name ?? '未命名')"
                />
              </el-option-group>
              <el-option-group v-if="tradeCatalogOptions.length" label="目录候选">
                <el-option
                  v-for="item in tradeCatalogOptions"
                  :key="item.key"
                  :value="item.key"
                  :label="item.symbol + ' · ' + item.name"
                />
              </el-option-group>
            </el-select>
          </el-form-item>
          <el-form-item label="结算账户">
            <el-select v-hover-dismiss v-model="trade.cashAccountId" filterable placeholder="选择现金账户">
              <el-option
                v-for="item in accounts"
                :key="String(item.id)"
                :value="Number(item.id)"
                :label="String(item.currency) + ' · ' + String(item.accountName)"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="方向">
            <el-radio-group v-model="trade.side">
              <el-radio-button value="BUY">买入</el-radio-button>
              <el-radio-button value="SELL">卖出</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="数量">
            <el-input-number v-model="trade.qty" :min="0" :precision="6" controls-position="right" />
          </el-form-item>
          <el-form-item label="价格">
            <el-input-number v-model="trade.price" :min="0" :precision="6" controls-position="right" />
          </el-form-item>
          <el-form-item label="费用">
            <el-input-number v-model="trade.fee" :min="0" :precision="2" controls-position="right" />
          </el-form-item>
          <el-form-item label="成交时间">
            <div class="time-field">
              <LedgerDateTimePicker
                v-model="trade.tradedAt"
                placeholder="选择成交时间"
              />
              <div
                v-if="tradeKlineStatus.visible"
                class="market-hint"
                :class="'hint-' + tradeKlineStatus.state"
              >
                <span class="hint-dot"></span>
                <span>{{ tradeKlineStatus.message }}</span>
              </div>
            </div>
          </el-form-item>
          <el-form-item label="备注">
            <el-input v-model="trade.remark" maxlength="128" show-word-limit />
          </el-form-item>
        </el-form>
      </el-tab-pane>

      <el-tab-pane label="出入金" name="CASH_FLOW">
        <el-form label-width="96px" class="form-grid">
          <el-form-item label="账户">
            <el-select v-hover-dismiss v-model="cashFlow.cashAccountId" filterable placeholder="选择现金账户">
              <el-option
                v-for="item in accounts"
                :key="String(item.id)"
                :value="Number(item.id)"
                :label="String(item.currency) + ' · ' + String(item.accountName)"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="类型">
            <el-radio-group v-model="cashFlow.type">
              <el-radio-button value="DEPOSIT">入金</el-radio-button>
              <el-radio-button value="WITHDRAW">出金</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="金额">
            <el-input-number v-model="cashFlow.amount" :min="0" :precision="2" controls-position="right" />
          </el-form-item>
          <el-form-item label="发生时间">
            <LedgerDateTimePicker
              v-model="cashFlow.occurredAt"
              placeholder="选择发生时间"
            />
          </el-form-item>
          <el-form-item label="备注">
            <el-input v-model="cashFlow.remark" maxlength="128" show-word-limit />
          </el-form-item>
        </el-form>
      </el-tab-pane>

      <el-tab-pane label="批量补录" name="BATCH">
        <div class="toolbar">
          <el-button size="small" @click="addBatchEntry('TRADE')">加买卖</el-button>
          <el-button size="small" @click="addBatchEntry('CASH_FLOW')">加出入金</el-button>
          <span class="small muted">同一批次只登记一个后台任务，失败时保留本表草稿。</span>
        </div>
        <div class="table-scroll">
          <table class="data">
            <thead>
              <tr>
                <th>类型</th><th>标的</th><th>账户</th><th>方向</th>
                <th>数量/金额</th><th>价格</th><th>时间</th><th>备注</th><th></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(entry, index) in batch.entries" :key="index">
                <td>
                  <el-select v-hover-dismiss v-model="entry.type" size="small" style="width: 100px">
                    <el-option value="TRADE" label="买卖" />
                    <el-option value="CASH_FLOW" label="出入金" />
                  </el-select>
                </td>
                <td>
                  <el-select v-hover-dismiss v-if="entry.type === 'TRADE'" v-model="entry.assetId" size="small" filterable style="width: 150px">
                    <el-option v-for="item in assets" :key="String(item.id)" :value="Number(item.id)" :label="String(item.symbol)" />
                  </el-select>
                  <span v-else class="muted">—</span>
                </td>
                <td>
                  <el-select v-hover-dismiss v-model="entry.cashAccountId" size="small" filterable style="width: 150px">
                    <el-option v-for="item in accounts" :key="String(item.id)" :value="Number(item.id)" :label="String(item.accountName)" />
                  </el-select>
                </td>
                <td>
                  <el-select v-hover-dismiss v-if="entry.type === 'TRADE'" v-model="entry.side" size="small" style="width: 80px">
                    <el-option value="BUY" label="买" />
                    <el-option value="SELL" label="卖" />
                  </el-select>
                  <el-select v-hover-dismiss v-else v-model="entry.flowType" size="small" style="width: 90px">
                    <el-option value="DEPOSIT" label="入金" />
                    <el-option value="WITHDRAW" label="出金" />
                  </el-select>
                </td>
                <td>
                  <el-input-number v-model="entry.qty" v-if="entry.type === 'TRADE'" size="small" :min="0" :precision="6" controls-position="right" style="width: 120px" />
                  <el-input-number v-model="entry.amount" v-else size="small" :min="0" :precision="2" controls-position="right" style="width: 120px" />
                </td>
                <td>
                  <el-input-number v-if="entry.type === 'TRADE'" v-model="entry.price" size="small" :min="0" :precision="6" controls-position="right" style="width: 120px" />
                  <span v-else class="muted">—</span>
                </td>
                <td>
                  <div style="width: 170px">
                    <LedgerDateTimePicker
                      v-if="entry.type === 'TRADE'"
                      v-model="entry.tradedAt"
                    />
                    <LedgerDateTimePicker
                      v-else
                      v-model="entry.occurredAt"
                    />
                  </div>
                </td>
                <td><el-input v-model="entry.remark" size="small" maxlength="128" /></td>
                <td><el-button size="small" text type="danger" @click="batch.entries.splice(index, 1)">删除</el-button></td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-if="!batch.entries.length" class="empty">请添加补录条目</div>
      </el-tab-pane>
    </el-tabs>

    <template #footer>
      <span class="flex">
        <el-button :loading="checking" @click="precheck">预检</el-button>
        <el-button type="primary" :loading="saving" @click="submit">提交</el-button>
      </span>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { ApiError } from '../api/client';
import LedgerDateTimePicker from './LedgerDateTimePicker.vue';
import { assetApi, cashApi, ledgerApi, marketApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, formatDateTime, formatNumber, localDateTimeInput, toArray, toRecord } from '../utils/format';
import { trackLedgerPublication } from '../utils/ledgerPublication';

interface AssetOption { id: number; symbol: string; name?: string; currency?: string }
interface CatalogTarget {
  key: string;
  assetId?: number;
  marketCode: string;
  symbol: string;
  name: string;
  currency: string;
  meta?: string;
}
interface AccountOption { id: number; currency: string; accountName: string }
interface BatchEntry {
  type: 'TRADE' | 'CASH_FLOW';
  assetId?: number;
  cashAccountId?: number;
  side: 'BUY' | 'SELL';
  qty?: number;
  price?: number;
  fee?: number;
  tradedAt?: string;
  flowType: 'DEPOSIT' | 'WITHDRAW';
  amount?: number;
  occurredAt?: string;
  remark?: string;
}

const props = defineProps<{ modelValue: boolean }>();
const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void }>();

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value)
});

const mode = ref<'TRADE' | 'CASH_FLOW' | 'BATCH'>('TRADE');
// 幂等键在每次打开对话框时生成一次并复用；提交失败重试沿用同一键，避免重复入账。
const pendingIdempotencyKey = ref<string>('');
const assets = ref<AssetOption[]>([]);
const tradeCatalogOptions = ref<CatalogTarget[]>([]);
const tradeAssetKey = ref('');
const searchingTradeAssets = ref(false);
const accounts = ref<AccountOption[]>([]);
const checking = ref(false);
const saving = ref(false);
const errorMessage = ref('');
const precheckResult = ref<Record<string, any> | null>(null);
const tradeKlineStatus = reactive({
  visible: false,
  state: 'loading' as 'loading' | 'success' | 'warning',
  message: ''
});
let klineCheckTimer: ReturnType<typeof setTimeout> | null = null;
let klineCheckSequence = 0;
let autoFilledTradePrice: number | null = null;

const trade = reactive({
  assetId: undefined as number | undefined,
  assetKey: '' as string,
  cashAccountId: undefined as number | undefined,
  side: 'BUY' as 'BUY' | 'SELL',
  qty: undefined as number | undefined,
  price: undefined as number | undefined,
  fee: 0,
  tradedAt: '',
  remark: ''
});
const cashFlow = reactive({
  cashAccountId: undefined as number | undefined,
  type: 'DEPOSIT' as 'DEPOSIT' | 'WITHDRAW',
  amount: undefined as number | undefined,
  occurredAt: '',
  remark: ''
});
const batch = reactive<{ entries: BatchEntry[] }>({ entries: [] });

const precheckValid = computed(() => Boolean(precheckResult.value?.valid));
const precheckSummary = computed(() => {
  if (!precheckResult.value) return '';
  const conflicts = toArray(precheckResult.value.conflicts);
  const missing = toArray(precheckResult.value.missingMarketData);
  if (precheckValid.value) return '预检通过；提交后按服务端批次版本刷新账本。';
  const firstConflict = conflicts[0];
  const firstMissing = missing[0];
  const details: string[] = [];
  if (firstConflict) {
    details.push('首条冲突：' + formatDateTime(firstConflict.occurredAt) + ' ' + String(firstConflict.reason ?? ''));
  }
  if (firstMissing) details.push('首条缺行情：' + String(firstMissing));
  return '预检未通过：' + conflicts.length + ' 条冲突，' + missing.length + ' 条行情缺失。' + (details.length ? ' ' + details.join('；') : '');
});

function optionId(value: unknown): number | undefined {
  const parsed = Number(value);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : undefined;
}

async function loadOptions(): Promise<void> {
  errorMessage.value = '';
  pendingIdempotencyKey.value = crypto.randomUUID();
  try {
    const [assetResult, accountResult] = await Promise.all([
      assetApi.list({ status: 'ALL', holding: 'ALL', pageNo: 1, pageSize: 200 }),
      cashApi.list()
    ]);
    assets.value = toArray<Record<string, any>>(assetResult.items).map(item => ({
      id: Number(item.id),
      symbol: String(item.symbol ?? ''),
      name: item.name == null ? undefined : String(item.name),
      currency: item.currency == null ? undefined : String(item.currency)
    }));
    tradeCatalogOptions.value = [];
    tradeAssetKey.value = trade.assetId ? 'asset:' + trade.assetId : '';
    accounts.value = toArray<Record<string, any>>(accountResult.items).map(item => ({
      id: Number(item.id),
      currency: String(item.currency ?? ''),
      accountName: String(item.accountName ?? '')
    }));
    if (!trade.tradedAt) trade.tradedAt = localDateTimeInput();
    if (!cashFlow.occurredAt) cashFlow.occurredAt = localDateTimeInput();
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '基础数据加载失败');
  }
}

function tradeTargetKey(item: CatalogTarget): string {
  return item.assetId ? 'asset:' + item.assetId : item.key;
}

async function searchTradeAssets(query: string): Promise<void> {
  const keyword = query.trim();
  if (!keyword) {
    tradeCatalogOptions.value = [];
    return;
  }
  searchingTradeAssets.value = true;
  try {
    const result = toRecord(await marketApi.search({ keyword, limit: 20, localOnly: true }));
    const registeredIds = new Set(assets.value.map(item => item.id));
    tradeCatalogOptions.value = toArray<Record<string, any>>(result.candidates)
      .map(item => {
        const assetId = optionId(item.assetId);
        return {
          key: 'catalog:' + String(item.marketCode ?? '') + '|' + String(item.symbol ?? ''),
          assetId,
          marketCode: String(item.marketCode ?? ''),
          symbol: String(item.symbol ?? ''),
          name: String(item.name ?? ''),
          currency: String(item.currency ?? ''),
          meta: [item.marketCode, item.currency].filter(Boolean).join(' · ')
        };
      })
      .filter(item => item.marketCode && item.symbol && item.name && item.currency
        && !(item.assetId && registeredIds.has(item.assetId)));
  } catch {
    tradeCatalogOptions.value = [];
  } finally {
    searchingTradeAssets.value = false;
  }
}

function clearTradeAssetSearch(): void {
  tradeCatalogOptions.value = [];
}

async function ensureTradeTarget(item: CatalogTarget): Promise<number> {
  if (item.assetId && item.assetId > 0) return item.assetId;
  try {
    const created = toRecord(await assetApi.create({
      marketCode: item.marketCode,
      symbol: item.symbol,
      name: item.name,
      currency: item.currency
    }));
    const assetId = optionId(created.id);
    if (!assetId) throw new Error('标的登记成功但响应缺少 ID');
    item.assetId = assetId;
    return assetId;
  } catch (error) {
    if (error instanceof ApiError && error.code === 4008) {
      const assetId = optionId(toRecord(error.data).existingAssetId);
      if (assetId) {
        item.assetId = assetId;
        return assetId;
      }
    }
    throw error;
  }
}

async function chooseTradeAsset(value: string): Promise<void> {
  const key = String(value ?? '');
  if (!key) {
    trade.assetId = undefined;
    return;
  }
  if (key.startsWith('asset:')) {
    const assetId = optionId(key.slice(6));
    if (!assetId) return;
    trade.assetId = assetId;
    return;
  }
  const item = tradeCatalogOptions.value.find(row => tradeTargetKey(row) === key)
    ?? tradeCatalogOptions.value.find(row => row.key === key);
  if (!item) return;
  try {
    trade.assetId = await ensureTradeTarget(item);
    tradeAssetKey.value = 'asset:' + trade.assetId;
    if (!assets.value.some(row => row.id === trade.assetId)) {
      assets.value.unshift({
        id: trade.assetId,
        symbol: item.symbol,
        name: item.name,
        currency: item.currency
      });
    }
  } catch (error) {
    trade.assetId = undefined;
    tradeAssetKey.value = '';
    ElMessage.error(getErrorMessage(error, '标的登记失败'));
  }
}

function selectedAsset(): AssetOption | undefined {
  return assets.value.find(item => item.id === trade.assetId);
}

function scheduleTradeKlineCheck(): void {
  if (klineCheckTimer) clearTimeout(klineCheckTimer);
  const assetId = Number(trade.assetId);
  if (!Number.isFinite(assetId) || assetId <= 0 || !trade.tradedAt) {
    tradeKlineStatus.visible = false;
    return;
  }
  tradeKlineStatus.visible = true;
  tradeKlineStatus.state = 'loading';
  tradeKlineStatus.message = '正在检查该小时 1H K 线…';
  const sequence = ++klineCheckSequence;
  klineCheckTimer = setTimeout(() => {
    void checkTradeHourlyKline(assetId, trade.tradedAt, sequence);
  }, 250);
}

async function checkTradeHourlyKline(assetId: number, tradedAt: string, sequence: number): Promise<void> {
  const start = `${tradedAt.slice(0, 13)}:00:00`;
  const bucket = new Date(start);
  if (Number.isNaN(bucket.getTime())) {
    tradeKlineStatus.state = 'warning';
    tradeKlineStatus.message = '成交时间格式不完整，暂时无法检查 1H K 线';
    return;
  }
  const end = new Date(bucket.getTime() + 60 * 60 * 1000 - 1000);
  const hourLabel = `${twoDigits(bucket.getHours())}:00–${twoDigits(bucket.getHours() + 1)}:00`;
  try {
    const result = await marketApi.kline({
      assetId,
      interval: '1H',
      from: localDateTimeInput(bucket),
      to: localDateTimeInput(new Date(end.getTime() + 1000))
    });
    if (sequence !== klineCheckSequence) return;
    const bars = toArray<Record<string, any>>(result.bars);
    const bar = bars.find(item => String(item.bucketStart ?? '').startsWith(start))
      ?? bars.find(item => {
        const barStart = new Date(String(item.bucketStart ?? ''));
        return !item.closed && barStart.getTime() === bucket.getTime();
      });
    if (bar) {
      const asset = selectedAsset();
      const currency = asset?.currency ? asset.currency + ' ' : '';
      tradeKlineStatus.state = 'success';
      tradeKlineStatus.message = `${hourLabel} 1H K 线：最高 ${currency}${formatNumber(bar.high, 6)}，`
        + `最低 ${currency}${formatNumber(bar.low, 6)}，收盘 ${currency}${formatNumber(bar.close, 6)}`;

      // 当前小时内的未收盘 K 线，close 可作为最新价；只做默认值，不覆盖人工价格。
      const bucketEnd = new Date(bucket.getTime() + 60 * 60 * 1000);
      const isTradingNow = bucket.getTime() <= Date.now() && Date.now() < bucketEnd.getTime();
      const isLiveBar = bar.closed !== true;
      const currentPrice = Number(bar.close);
      const canFillPrice = trade.price == null
        || (autoFilledTradePrice !== null && Number(trade.price) === autoFilledTradePrice);
      if (isTradingNow && isLiveBar && Number.isFinite(currentPrice) && currentPrice > 0 && canFillPrice) {
        trade.price = currentPrice;
        autoFilledTradePrice = currentPrice;
        tradeKlineStatus.message += `；已预填当前价 ${currency}${formatNumber(currentPrice, 6)}`;
      }
    } else {
      tradeKlineStatus.state = 'warning';
      tradeKlineStatus.message = `${hourLabel} 暂无 1H K 线，提交不会拦截，将使用成交价作为估值价`;
    }
  } catch (error) {
    if (sequence !== klineCheckSequence) return;
    tradeKlineStatus.state = 'warning';
    tradeKlineStatus.message = `1H K 线检查失败：${getErrorMessage(error, '请以提交结果为准')}`;
  }
}

function twoDigits(value: number): string {
  return String(value).padStart(2, '0');
}

watch(
  [() => trade.assetId, () => trade.tradedAt],
  scheduleTradeKlineCheck
);

onBeforeUnmount(() => {
  if (klineCheckTimer) clearTimeout(klineCheckTimer);
});

function addBatchEntry(type: 'TRADE' | 'CASH_FLOW'): void {
  batch.entries.push({
    type,
    assetId: undefined,
    cashAccountId: undefined,
    side: 'BUY',
    qty: undefined,
    price: undefined,
    fee: 0,
    tradedAt: localDateTimeInput(),
    flowType: 'DEPOSIT',
    amount: undefined,
    occurredAt: localDateTimeInput(),
    remark: ''
  });
}

function currentBody(): Record<string, any> {
  if (mode.value === 'TRADE') return { ...trade };
  if (mode.value === 'CASH_FLOW') return { ...cashFlow };
  return {
    entries: batch.entries.map(entry => ({
      type: entry.type,
      assetId: entry.assetId,
      cashAccountId: entry.cashAccountId,
      side: entry.type === 'TRADE' ? entry.side : undefined,
      qty: entry.type === 'TRADE' ? entry.qty : undefined,
      price: entry.type === 'TRADE' ? entry.price : undefined,
      fee: entry.type === 'TRADE' ? entry.fee : undefined,
      tradedAt: entry.type === 'TRADE' ? entry.tradedAt : undefined,
      flowType: entry.type === 'CASH_FLOW' ? entry.flowType : undefined,
      amount: entry.type === 'CASH_FLOW' ? entry.amount : undefined,
      occurredAt: entry.type === 'CASH_FLOW' ? entry.occurredAt : entry.tradedAt,
      remark: entry.remark
    }))
  };
}

function currentPath(): string {
  if (mode.value === 'TRADE') return '/trades';
  if (mode.value === 'CASH_FLOW') return '/cash-flows';
  return '/ledger/entries/batch';
}

function idempotencyKey(): string {
  return pendingIdempotencyKey.value;
}

function validate(): string | null {
  if (mode.value === 'TRADE') {
    if (!trade.assetId || !trade.cashAccountId || !trade.qty || !trade.price || !trade.tradedAt) {
      return '请补全标的、账户、数量、价格和成交时间';
    }
  } else if (mode.value === 'CASH_FLOW') {
    if (!cashFlow.cashAccountId || !cashFlow.amount || !cashFlow.occurredAt) {
      return '请补全账户、金额和发生时间';
    }
  } else if (!batch.entries.length) {
    return '请至少添加一条补录条目';
  }
  return null;
}

async function precheck(): Promise<void> {
  const invalid = validate();
  if (invalid) {
    ElMessage.warning(invalid);
    return;
  }
  checking.value = true;
  errorMessage.value = '';
  try {
    precheckResult.value = await ledgerApi.precheck('POST', currentPath(), currentBody());
  } catch (error) {
    precheckResult.value = null;
    errorMessage.value = getErrorMessage(error, '预检失败');
  } finally {
    checking.value = false;
  }
}

async function submit(): Promise<void> {
  const invalid = validate();
  if (invalid) {
    ElMessage.warning(invalid);
    return;
  }
  saving.value = true;
  errorMessage.value = '';
  try {
    const key = idempotencyKey();
    let result: Record<string, any>;
    if (mode.value === 'TRADE') result = await ledgerApi.createTrade(currentBody(), key);
    else if (mode.value === 'CASH_FLOW') result = await ledgerApi.createCashFlow(currentBody(), key);
    else result = await ledgerApi.batch(currentBody(), key);

    trackLedgerPublication(result, '记账成功，账本已发布');
    visible.value = false;
    precheckResult.value = null;
    pendingIdempotencyKey.value = '';
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '提交失败，草稿已保留');
  } finally {
    saving.value = false;
  }
}
</script>

<style scoped>
.time-field {
  width: 100%;
  min-width: 0;
}

.market-hint {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.5;
}

.hint-dot {
  flex: none;
  width: 7px;
  height: 7px;
  margin-top: 6px;
  border-radius: 50%;
  background: currentColor;
}

.hint-loading {
  color: var(--ink-3);
}

.hint-success {
  color: var(--down);
}

.hint-warning {
  color: var(--in);
}
</style>


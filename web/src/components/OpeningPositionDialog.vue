<template>
  <el-dialog
    v-model="visible"
    title="录入期初持仓"
    width="min(760px, calc(100vw - 32px))"
    class="opening-position-dialog"
    align-center
    :close-on-click-modal="false"
    destroy-on-close
    @open="initialize"
  >
    <div v-if="loading" v-loading="true" style="height: 260px"></div>
    <template v-else>
      <el-alert
        v-if="errorMessage"
        type="error"
        show-icon
        :closable="false"
        :title="errorMessage"
        class="mb"
      />
      <el-alert
        type="info"
        show-icon
        :closable="false"
        title="期初持仓写入一条 OPEN 持仓流水；只建立成本，不扣减现金，也不再生成校准锚点。"
        class="mb"
      />

      <section class="opening-section">
        <div class="section-heading">
          <h3>1. 选择标的</h3>
          <p>输入代码或名称搜索已配置标的；这里用于设置期初基线，不会自动显示已登记列表。</p>
        </div>

        <el-form label-position="top">
          <el-form-item label="选择标的">
            <el-select
              v-model="selectorKey"
              class="asset-select"
              filterable
              remote
              clearable
              reserve-keyword
              :remote-method="searchAssetOptions"
              :loading="searching"
              placeholder="输入代码或名称搜索已支持标的"
              @change="chooseSelectorOption"
              @clear="clearAssetSearch"
            >
              <el-option-group v-if="poolOptions.length" label="已登记标的（可为零持仓）">
                <el-option
                  v-for="asset in poolOptions"
                  :key="assetKey(asset)"
                  :value="assetKey(asset)"
                  :label="assetOptionLabel(asset)"
                >
                  <div class="selector-option">
                    <span class="selector-title">{{ asset.symbol }} · {{ asset.name || '未命名' }}</span>
                    <span class="selector-meta">{{ asset.marketCode }} · {{ asset.currency }}</span>
                  </div>
                </el-option>
              </el-option-group>
              <el-option-group v-if="catalogOptions.length" label="已配置目录匹配">
                <el-option
                  v-for="item in catalogOptions"
                  :key="catalogKey(item)"
                  :value="catalogKey(item)"
                  :label="catalogOptionLabel(item)"
                >
                  <div class="selector-option">
                    <span class="selector-title">{{ item.symbol }} · {{ item.name || '未命名' }}</span>
                    <span class="selector-meta">{{ candidateMeta(item) }}</span>
                  </div>
                </el-option>
              </el-option-group>
            </el-select>
          </el-form-item>
        </el-form>

        <p v-if="searchMessage" class="search-message" :class="searchMessageTone">{{ searchMessage }}</p>

        <div v-if="selected" class="selected-card">
          <div>
            <strong>{{ selected.symbol }}</strong>
            <span>{{ selected.name || '未命名标的' }}</span>
          </div>
          <div class="selected-meta">
            {{ selected.marketCode || '—' }} · {{ selected.currency }}
            <span v-if="!selected.assetId"> · 尚未登记，提交时自动登记</span>
          </div>
          <div v-if="currentPosition" class="current-position">
            当前系统持仓：{{ formatQty(currentPosition.quantity) }}，均价
            {{ formatMoney(currentPosition.avgCost, currentPosition.currency) }}
          </div>
          <div v-else class="current-position muted">当前系统中尚无该标的持仓</div>
        </div>

        <div v-if="willOverwrite" class="overwrite-warning">
          该标的已有持仓。提交后会把持仓基线调整为本次填写的数量，请确认数值无误。
        </div>
      </section>

      <section class="opening-section">
        <div class="section-heading">
          <h3>2. 填写期初数量和成本</h3>
          <p>数量和成本均价均必填。成本未知时可按当前有效行情估算，并会明确标记为成本估算。</p>
        </div>

        <el-form label-position="top">
          <div class="form-grid">
            <el-form-item label="持有数量" required>
              <el-input-number
                v-model="quantity"
                class="full-width"
                :min="0"
                :max="MAX_DECIMAL"
                :precision="6"
                :controls="false"
                :disabled="saving"
                placeholder="例如 100"
              />
            </el-form-item>
            <el-form-item label="成本均价" required>
              <el-input-number
                v-model="avgCost"
                class="full-width"
                :min="0"
                :max="MAX_DECIMAL"
                :precision="6"
                :controls="false"
                :disabled="saving"
                placeholder="例如 80.25"
                @change="markCostAsManual"
              />
            </el-form-item>
          </div>

          <el-form-item label="成本来源">
            <el-radio-group
              v-model="costSource"
              :disabled="saving || !selected"
              @change="changeCostSource"
            >
              <el-radio value="manual">手工填写</el-radio>
              <el-radio value="estimate">按当前价估算</el-radio>
            </el-radio-group>
            <div v-if="quoteMessage" class="quote-message" :class="quoteMessageTone">
              {{ quoteMessage }}
            </div>
          </el-form-item>

          <el-form-item label="结算账户">
            <el-select v-hover-dismiss v-model="cashAccountId" filterable placeholder="选择同币种现金账户">
              <el-option
                v-for="item in availableAccounts"
                :key="String(item.id)"
                :value="Number(item.id)"
                :label="String(item.currency) + ' · ' + String(item.accountName)"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="记账时间">
            <LedgerDateTimePicker v-model="tradedAt" placeholder="选择期初时点" :disabled="saving" />
          </el-form-item>
          <el-form-item label="记录说明">
            <el-input
              v-model="reason"
              type="textarea"
              :rows="2"
              maxlength="255"
              show-word-limit
              :disabled="saving"
            />
          </el-form-item>
        </el-form>
      </section>
    </template>

    <template #footer>
      <div class="dialog-footer">
        <el-button @click="visible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="saving"
          :disabled="!canSubmit || saving"
          @click="submit"
        >确认写入期初持仓</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { ApiError } from '../api/client';
import LedgerDateTimePicker from './LedgerDateTimePicker.vue';
import { assetApi, cashApi, ledgerApi, marketApi } from '../api/endpoints';
import {
  localDateTimeInput,
  errorMessage as getErrorMessage,
  formatDateTime,
  formatMoney,
  formatQty,
  toArray,
  toRecord
} from '../utils/format';
import { notifyLedgerRefreshed } from '../utils/events';
import { trackLedgerPublication } from '../utils/ledgerPublication';

interface AssetOption {
  id: number;
  marketCode: string;
  symbol: string;
  name: string;
  type?: string;
  currency: string;
}

interface SearchCandidate {
  marketCode?: string;
  symbol?: string;
  name?: string;
  assetType?: string;
  currency?: string;
  unit?: string;
  provider?: string;
  assetId?: number | null;
}

interface SelectedAsset {
  assetId: number | null;
  marketCode: string;
  symbol: string;
  name: string;
  type?: string;
  currency: string;
}

interface AccountOption {
  id: number;
  currency: string;
  accountName: string;
}

const MAX_DECIMAL = 999_999_999_999.999999;
const DEFAULT_REASON = '系统启用前已有持仓';

const props = defineProps<{ modelValue: boolean }>();
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'saved'): void;
}>();

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value)
});

const loading = ref(false);
const saving = ref(false);
const searching = ref(false);
const estimating = ref(false);
const errorMessage = ref('');
const accounts = ref<AccountOption[]>([]);
const contextPositions = ref<Record<string, any>[]>([]);
const assets = ref<AssetOption[]>([]);
const poolOptions = ref<AssetOption[]>([]);
const catalogOptions = ref<SearchCandidate[]>([]);
const selected = ref<SelectedAsset | null>(null);
const selectorKey = ref('');
const cashAccountId = ref<number | undefined>(undefined);
const tradedAt = ref('');
const searchMessage = ref('');
const searchMessageTone = ref('');
let searchTimer: number | undefined;
let searchRequestId = 0;
const quantity = ref<number | undefined>(undefined);
const avgCost = ref<number | undefined>(undefined);
const costSource = ref<'manual' | 'estimate'>('manual');
const costEstimated = ref(false);
const quoteMessage = ref('');
const quoteMessageTone = ref('');
const reason = ref(DEFAULT_REASON);
const assetCreatedInFlow = ref(false);
let pendingIdempotencyKey = '';

const availableAccounts = computed(() => accounts.value.filter(
  item => !selected.value?.currency || item.currency.toUpperCase() === selected.value?.currency.toUpperCase()
));

const canSubmit = computed(() => Boolean(
  selected.value
  && cashAccountId.value
  && tradedAt.value
  && Number.isFinite(Number(quantity.value))
  && Number(quantity.value) > 0
  && Number.isFinite(Number(avgCost.value))
  && Number(avgCost.value) > 0
));
const currentPosition = computed(() => {
  const assetId = selected.value?.assetId;
  if (!assetId) return null;
  return contextPositions.value.find(item => Number(item.assetId) === assetId) ?? null;
});
const currentQuantity = computed(() => Number(currentPosition.value?.quantity ?? 0));
const willOverwrite = computed(() => Number.isFinite(currentQuantity.value) && currentQuantity.value > 0);

async function initialize(): Promise<void> {
  resetForm();
  loading.value = true;
  errorMessage.value = '';
  pendingIdempotencyKey = crypto.randomUUID();
  const [assetResult, accountResult] = await Promise.allSettled([
    assetApi.list({ status: 'ALL', holding: 'ALL', pageNo: 1, pageSize: 100 }),
    cashApi.list()
  ]);
  if (assetResult.status === 'fulfilled') {
    const items = toArray<Record<string, any>>(assetResult.value.items)
      .filter(item => String(item.status ?? 'ACTIVE').toUpperCase() === 'ACTIVE');
    assets.value = items.map(toAssetOption).filter(asset => asset.id > 0);
    contextPositions.value = items;
  } else {
    ElMessage.warning('项目池列表加载失败，仍可搜索全部支持标的');
  }
  if (accountResult.status === 'fulfilled') {
    accounts.value = toArray<Record<string, any>>(accountResult.value)
      .filter(item => String(item.status ?? 'ACTIVE').toUpperCase() === 'ACTIVE')
      .map(item => ({
        id: Number(item.id),
        currency: String(item.currency ?? ''),
        accountName: String(item.accountName ?? '')
      }))
      .filter(item => Number.isFinite(item.id) && item.id > 0);
  }
  if (!tradedAt.value) tradedAt.value = localDateTimeInput();
  errorMessage.value = '';
  loading.value = false;
}
function resetForm(): void {
  contextPositions.value = [];
  assets.value = [];
  poolOptions.value = [];
  catalogOptions.value = [];
  selected.value = null;
  selectorKey.value = '';
  searchMessage.value = '';
  searchMessageTone.value = '';
  quantity.value = undefined;
  avgCost.value = undefined;
  costSource.value = 'manual';
  costEstimated.value = false;
  quoteMessage.value = '';
  quoteMessageTone.value = '';
  reason.value = DEFAULT_REASON;
  assetCreatedInFlow.value = false;
}

watch(() => selected.value?.currency, currency => {
  const matched = cashAccountId.value && accounts.value.find(item => Number(item.id) === cashAccountId.value);
  if (matched && currency && matched.currency.toUpperCase() !== currency.toUpperCase()) {
    cashAccountId.value = undefined;
  }
});

function toAssetOption(item: Record<string, any>): AssetOption {
  return {
    id: Number(item.id ?? item.assetId),
    marketCode: String(item.marketCode ?? ''),
    symbol: String(item.symbol ?? ''),
    name: String(item.name ?? ''),
    type: item.type == null && item.assetType == null ? undefined : String(item.type ?? item.assetType),
    currency: String(item.currency ?? '')
  };
}

function assetOptionLabel(asset: AssetOption): string {
  const position = contextPositions.value.find(item => Number(item.assetId) === asset.id);
  const qty = Number(position?.quantity ?? 0);
  return `${asset.symbol} · ${asset.name || '未命名'}${qty > 0 ? '（持仓 ' + formatQty(qty) + '）' : ''}`;
}

function assetKey(asset: AssetOption): string {
  return `asset:${asset.id}`;
}

function catalogKey(item: SearchCandidate): string {
  const assetId = Number(item.assetId);
  return `catalog:${Number.isFinite(assetId) && assetId > 0 ? assetId : ''}`
    + `|${item.marketCode ?? ''}|${item.symbol ?? ''}`;
}

function catalogOptionLabel(item: SearchCandidate): string {
  return `${item.symbol ?? ''} · ${item.name || '未命名'}`;
}

function assetMatchesQuery(asset: AssetOption, query: string): boolean {
  const normalized = query.toLowerCase();
  return [asset.symbol, asset.name, asset.marketCode]
    .some(value => value.toLowerCase().includes(normalized));
}

function searchAssetOptions(query: string): void {
  if (searchTimer !== undefined) {
    window.clearTimeout(searchTimer);
    searchTimer = undefined;
  }
  const normalized = query.trim();
  if (!normalized) {
    clearAssetSearch();
    return;
  }
  searchTimer = window.setTimeout(() => {
    void runAssetSearch(normalized);
  }, 280);
}

function clearAssetSearch(): void {
  searchRequestId += 1;
  if (searchTimer !== undefined) {
    window.clearTimeout(searchTimer);
    searchTimer = undefined;
  }
  poolOptions.value = [];
  catalogOptions.value = [];
  searchMessage.value = '';
  searchMessageTone.value = '';
}

async function runAssetSearch(query: string): Promise<void> {
  const requestId = ++searchRequestId;
  searching.value = true;
  searchMessage.value = '正在检索...';
  searchMessageTone.value = 'loading';
  poolOptions.value = assets.value.filter(asset => assetMatchesQuery(asset, query));
  try {
    const result = await marketApi.search({ keyword: query, limit: 20, localOnly: true });
    if (requestId !== searchRequestId) return;
    const items = toArray<SearchCandidate>(result.candidates);
    catalogOptions.value = items.filter(item => {
      const assetId = Number(item.assetId);
      const sameAsPoolOption = poolOptions.value.some(asset =>
        (Number.isFinite(assetId) && assetId > 0 && asset.id === assetId)
        || (asset.marketCode === item.marketCode && asset.symbol === item.symbol)
      );
      return !sameAsPoolOption;
    });

    if (catalogOptions.value.length) {
      searchMessage.value = `找到 ${catalogOptions.value.length} 条目录候选`;
      searchMessageTone.value = 'success';
    } else if (result.degraded === true) {
      searchMessage.value = '目录搜索暂不可用；已加入项目池的匹配标的仍可选择';
      searchMessageTone.value = 'warning';
    } else if (poolOptions.value.length) {
      searchMessage.value = '目录没有额外候选；可从已加入项目池的匹配标的中选择';
      searchMessageTone.value = 'warning';
    } else {
      searchMessage.value = '没有匹配标的';
      searchMessageTone.value = 'warning';
    }
  } catch (error) {
    if (requestId !== searchRequestId) return;
    catalogOptions.value = [];
    searchMessage.value = poolOptions.value.length
      ? '目录检索失败；已加入项目池的匹配标的仍可选择'
      : '检索失败：' + getErrorMessage(error, '网络异常');
    searchMessageTone.value = 'error';
  } finally {
    if (requestId === searchRequestId) {
      searching.value = false;
    }
  }
}

function chooseSelectorOption(value: string): void {
  const selectedKey = String(value ?? '');
  if (!selectedKey) {
    clearSelection();
    return;
  }
  const asset = assets.value.find(item => assetKey(item) === selectedKey);
  if (asset) {
    resetEntryFields();
    selectorKey.value = assetKey(asset);
    selected.value = {
      assetId: asset.id,
      marketCode: asset.marketCode,
      symbol: asset.symbol,
      name: asset.name,
      type: asset.type,
      currency: asset.currency
    };
    return;
  }

  const item = catalogOptions.value.find(candidate => catalogKey(candidate) === selectedKey);
  if (item) {
    chooseCandidate(item);
    return;
  }
  clearSelection();
}

function clearSelection(): void {
  selectorKey.value = '';
  selected.value = null;
  resetEntryFields();
}

function resetEntryFields(): void {
  quantity.value = undefined;
  avgCost.value = undefined;
  costSource.value = 'manual';
  costEstimated.value = false;
  quoteMessage.value = '';
  quoteMessageTone.value = '';
}

function candidateMeta(item: SearchCandidate): string {
  return [item.assetType, item.marketCode, item.currency, item.unit, item.provider]
    .filter(Boolean)
    .join(' · ');
}

function chooseCandidate(item: SearchCandidate): void {
  resetEntryFields();
  const assetId = Number(item.assetId);
  const validAssetId = Number.isFinite(assetId) && assetId > 0 ? assetId : null;
  selected.value = {
    assetId: validAssetId,
    marketCode: String(item.marketCode ?? ''),
    symbol: String(item.symbol ?? ''),
    name: String(item.name ?? ''),
    type: item.assetType == null ? undefined : String(item.assetType),
    currency: String(item.currency ?? '')
  };
  selectorKey.value = catalogKey(item);
  if (validAssetId && !assets.value.some(asset => asset.id === validAssetId)) {
    assets.value.unshift({
      id: validAssetId,
      marketCode: selected.value.marketCode,
      symbol: selected.value.symbol,
      name: selected.value.name,
      type: selected.value.type,
      currency: selected.value.currency
    });
  }
}

function changeCostSource(): void {
  if (costSource.value === 'estimate') {
    void estimateCost();
  } else {
    costEstimated.value = false;
    quoteMessage.value = '';
    quoteMessageTone.value = '';
  }
}

function markCostAsManual(): void {
  if (estimating.value || costSource.value !== 'estimate') return;
  costSource.value = 'manual';
  costEstimated.value = false;
  quoteMessage.value = '成本已手工调整，提交时不再标记为估算';
  quoteMessageTone.value = 'warning';
}

async function ensureAssetId(): Promise<number> {
  const current = selected.value;
  if (!current) throw new Error('请先选择标的');
  if (current.assetId) return current.assetId;
  if (!current.marketCode || !current.symbol || !current.name || !current.currency) {
    throw new Error('标的身份字段不完整，请返回持仓页先新增标的');
  }

  try {
    const created = await assetApi.create({
      marketCode: current.marketCode.toUpperCase(),
      symbol: current.symbol.trim(),
      name: current.name.trim(),
      currency: current.currency.toUpperCase()
    });
    const assetId = Number(created.id);
    if (!Number.isFinite(assetId) || assetId <= 0) {
      throw new Error('标的创建成功，但响应缺少有效资产 ID');
    }
    adoptCreatedAsset(assetId, current, true);
    return assetId;
  } catch (error) {
    if (error instanceof ApiError && error.code === 4008) {
      const existingId = Number(toRecord(error.data).existingAssetId);
      if (Number.isFinite(existingId) && existingId > 0) {
        adoptCreatedAsset(existingId, current, false);
        return existingId;
      }
    }
    throw error;
  }
}

function adoptCreatedAsset(assetId: number, current: SelectedAsset, created: boolean): void {
  selected.value = { ...current, assetId };
  assetCreatedInFlow.value = assetCreatedInFlow.value || created;
  if (!assets.value.some(asset => asset.id === assetId)) {
    assets.value.unshift({
      id: assetId,
      marketCode: current.marketCode,
      symbol: current.symbol,
      name: current.name,
      type: current.type,
      currency: current.currency
    });
  }
}

async function estimateCost(): Promise<void> {
  if (!selected.value || estimating.value) return;
  estimating.value = true;
  quoteMessage.value = '正在获取当前有效价...';
  quoteMessageTone.value = 'loading';
  try {
    const assetId = await ensureAssetId();
    const quote = toRecord(await marketApi.liveQuote({ assetId }));
    const price = Number(quote.price);
    if (!Number.isFinite(price) || price <= 0) {
      costSource.value = 'manual';
      costEstimated.value = false;
      quoteMessage.value = assetCreatedInFlow.value
        ? '标的已创建，但当前没有有效报价；请手工填写成本后提交'
        : '当前没有有效报价，请手工填写成本；不会使用 0 元估算';
      quoteMessageTone.value = 'warning';
      return;
    }
    avgCost.value = price;
    costEstimated.value = true;
    quoteMessage.value = `已使用 ${formatDateTime(quote.capturedAt)} 的有效行情；${quote.stale === true ? '行情可能延迟' : '行情有效'}`;
    quoteMessageTone.value = quote.stale === true ? 'warning' : 'success';
  } catch (error) {
    costSource.value = 'manual';
    costEstimated.value = false;
    quoteMessage.value = (assetCreatedInFlow.value ? '标的已创建，但' : '')
      + '获取当前价失败：' + getErrorMessage(error, '请手工填写成本');
    quoteMessageTone.value = 'error';
  } finally {
    estimating.value = false;
  }
}

function validate(): string | null {
  if (!selected.value) return '请先选择标的';
  if (!cashAccountId.value) return '请选择结算账户';
  if (!tradedAt.value || new Date(tradedAt.value).getTime() > Date.now()) {
    return '记账时间必须是当前或历史时间';
  }
  const qty = Number(quantity.value);
  if (!Number.isFinite(qty) || qty <= 0) return '持有数量必须大于 0';
  if (qty > MAX_DECIMAL) return '持有数量超出系统支持范围';
  const cost = Number(avgCost.value);
  if (!Number.isFinite(cost) || cost <= 0) return '成本均价必须大于 0';
  if (cost > MAX_DECIMAL) return '成本均价超出系统支持范围';
  if (!reason.value.trim()) return '请填写记录说明';
  return null;
}

async function submit(): Promise<void> {
  if (saving.value) return;
  const invalid = validate();
  if (invalid) {
    ElMessage.warning(invalid);
    return;
  }

  if (willOverwrite.value) {
    try {
      await ElMessageBox.confirm(
        `该标的当前系统持仓为 ${formatQty(currentPosition.value?.quantity)}。提交后会追加本次期初持仓流水。确认继续？`,
        '已存在持仓',
        { type: 'warning', confirmButtonText: '继续追加', cancelButtonText: '返回检查' }
      );
    } catch {
      return;
    }
  }

  saving.value = true;
  errorMessage.value = '';
  try {
    const assetId = await ensureAssetId();
    const baseReason = reason.value.trim();
    const submissionReason = costEstimated.value && !baseReason.includes('估算')
      ? baseReason + '；成本按录入时当前价估算'
      : baseReason;
    const result = await ledgerApi.createTrade({
      assetId,
      cashAccountId: cashAccountId.value,
      side: 'OPEN',
      qty: Number(quantity.value),
      price: Number(avgCost.value),
      fee: 0,
      tradedAt: tradedAt.value,
      remark: submissionReason
    }, pendingIdempotencyKey);
    trackLedgerPublication(result, costEstimated.value
      ? '期初持仓已写入（成本为估算）'
      : '期初持仓已写入');
    pendingIdempotencyKey = '';
    notifyLedgerRefreshed();
    emit('saved');
    visible.value = false;
  } catch (error) {
    errorMessage.value = (assetCreatedInFlow.value
      ? '标的已创建，但期初持仓未写入；表单已保留，可直接重试，不会重复创建标的。原因：'
      : '期初持仓记账失败，表单已保留。原因：')
      + getErrorMessage(error, '未知错误');
  } finally {
    saving.value = false;
  }
}
</script>

<style scoped>
:global(.opening-position-dialog) {
  border: 1px solid var(--rule-2);
  border-radius: 4px;
}

:global(.opening-position-dialog .el-dialog__header) {
  margin: 0;
  padding: 14px 22px 10px;
  border-bottom: 1px solid var(--rule);
}

:global(.opening-position-dialog .el-dialog__body) {
  max-height: calc(100vh - 180px);
  padding: 16px 22px;
  overflow-y: auto;
}

:global(.opening-position-dialog .el-dialog__footer) {
  padding: 12px 22px 16px;
  border-top: 1px solid var(--rule);
}

.opening-section {
  margin-bottom: 18px;
  padding-bottom: 18px;
  border-bottom: 1px dashed var(--rule-2);
}

.opening-section:last-of-type {
  margin-bottom: 0;
  padding-bottom: 0;
  border-bottom: 0;
}

.section-heading {
  margin-bottom: 12px;
}

.section-heading h3 {
  margin: 0;
  font-size: 15px;
}

.section-heading p {
  margin: 4px 0 0;
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.6;
}

.asset-select,
.full-width {
  width: 100%;
}

.search-message {
  min-height: 20px;
  margin: 6px 0 0;
  color: var(--ink-3);
  font-size: 12px;
}

.search-message.loading {
  color: var(--ink-2);
}

.search-message.success {
  color: var(--down);
}

.search-message.warning {
  color: var(--in);
}

.search-message.error,
.quote-message.error {
  color: var(--up);
}

.selector-option {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.selector-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.selector-meta,
.selected-meta,
.current-position {
  color: var(--ink-3);
  font-size: 12px;
}

.selector-meta {
  display: block;
  margin-top: 2px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.selected-card {
  display: grid;
  gap: 4px;
  margin-top: 12px;
  padding: 11px 12px;
  border: 1px solid var(--rule);
  border-radius: 3px;
  background: #f6f6f0;
}

.selected-card strong {
  margin-right: 8px;
}

.overwrite-warning {
  margin-top: 10px;
  padding: 8px 10px;
  border-left: 3px solid var(--in);
  background: #fbf4e8;
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.6;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}

.quote-message {
  width: 100%;
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.6;
}

.quote-message.loading {
  color: var(--ink-2);
}

.quote-message.success {
  color: var(--down);
}

.quote-message.warning {
  color: var(--in);
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

:deep(.el-form-item) {
  margin-bottom: 14px;
}

:deep(.el-input-number .el-input__inner) {
  text-align: left;
}

@media (max-width: 640px) {
  .form-grid {
    grid-template-columns: minmax(0, 1fr);
  }

}
</style>

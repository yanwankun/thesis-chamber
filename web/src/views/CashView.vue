<template>
  <div class="page">
    <header class="page-header">
      <div>
        <h1>现金</h1>
        <p>同币种账户分行显示；余额曲线支持全部现金账户/币种切换，点选曲线点可查看变动原因。</p>
      </div>
      <div class="flex privacy-header">
        <el-tag :type="privacyMode ? 'success' : 'info'" size="small">
          {{ privacyMode ? '🔒 账户私密模式' : '账户模式' }}
        </el-tag>
        <el-button type="primary" @click="openCreateAccount">新建账户</el-button>
        <el-button @click="load">刷新</el-button>
      </div>
    </header>

    <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />

    <section class="card mb">
      <div class="card-title"><h3>现金账户</h3><span class="small muted">数据截至 {{ formatDateTime(accountsResult.asOf) }}</span></div>
      <div v-if="loading" v-loading="true" style="height: 200px"></div>
      <div v-else class="table-scroll">
        <table class="data">
          <thead>
            <tr><th>币种</th><th>账户</th><th>余额</th><th>折 CNY</th><th>期初余额</th><th>状态</th><th>汇率</th><th>操作</th></tr>
          </thead>
          <tbody>
            <template v-for="group in accountGroups" :key="group.currency">
              <tr v-for="item in group.items" :key="String(item.id)" :class="{ selected: selectedAccountId === Number(item.id) }">
                <td>{{ item.currency }}</td>
                <td><el-button text type="primary" @click="selectAccount(item)">{{ item.accountName }}</el-button></td>
                <td class="num">{{ formatMoney(item.balance, item.currency) }}</td>
                <td class="num">{{ formatMoney(item.balanceCny) }}</td>
                <td class="num">{{ formatMoney(item.openingBalance, item.currency) }}</td>
                <td>
                  <span class="tag" :class="String(item.status).toLowerCase()">{{ item.status }}</span>
                  <span v-if="item.locked" class="tag locked-tag">🔒 锁定</span>
                  <span v-if="item.hidden" class="tag hidden-tag">已隐藏</span>
                </td>
                <td>{{ item.fxRateToCny ? formatNumber(item.fxRateToCny, 6) : '—' }}</td>
                <td>
                  <el-button text size="small" @click="openEditAccount(item)">改名 / 校准</el-button>
                  <el-button v-if="item.locked" text size="small" type="warning" @click="openUnlockTransfer(item)">解锁转出</el-button>
                </td>
              </tr>
            </template>
            <tr v-if="!accounts.length"><td colspan="8" class="empty">暂无现金账户</td></tr>
          </tbody>
        </table>
      </div>
    </section>

    <section class="card mb">
      <div class="card-title">
        <h3>账户余额曲线（原币）</h3>
        <div class="flex">
          <el-select v-hover-dismiss
              v-model="selectedAccountId"
              class="curve-account-select"
              filterable
              @change="onSelectedAccountChange"
            >
              <el-option-group
                v-for="group in accountGroups"
                :key="group.currency"
                :label="group.currency"
              >
                <el-option
                  v-for="item in group.items"
                  :key="String(item.id)"
                  :value="Number(item.id)"
                  :label="item.accountName + ' · ' + formatMoney(item.balance, item.currency)"
                />
              </el-option-group>
          </el-select>
          <el-select v-hover-dismiss
              v-model="curveRange"
              style="width: 110px"
              @change="onCurveSettingsChange"
            >
              <el-option value="7D" label="7 天" />
              <el-option value="30D" label="30 天" />
              <el-option value="90D" label="90 天" />
              <el-option value="1Y" label="1 年" />
              <el-option value="ALL" label="全部" />
          </el-select>
          <el-select v-hover-dismiss
              v-model="curveGranularity"
              style="width: 110px"
              @change="onCurveSettingsChange"
            >
              <el-option value="1H" label="1 小时" />
              <el-option value="4H" label="4 小时" />
              <el-option value="DAY" label="按天" />
          </el-select>
        </div>
      </div>
      <LineChart
        :points="displayCurvePoints"
        :operations="curveOperations"
        :calibrations="curveCalibrations"
        curve-mode="step"
        :height="340"
        @point="onCurvePoint"
        @operation="onCurveOperation"
        @calibration="onCurveCalibration"
      />
      <div v-if="selectedCurvePoint" class="reason-panel" v-loading="pointReason.loading">
        <div class="card-title">
          <h3>变动原因</h3>
          <span class="small muted">
            {{ formatDateTime(selectedCurvePoint.bucketStart) }} ·
            余额 {{ formatMoney(selectedCurvePoint.value, selectedCurrency) }}
          </span>
        </div>
        <el-alert v-if="pointReason.error" type="error" show-icon :closable="false" :title="pointReason.error" class="mb" />
        <div class="reason-summary">
          <span>前值：<b class="num">{{ formatMoney(pointReason.previousValue, selectedCurrency) }}</b></span>
          <span>
            变动：
            <b class="num" :class="pointReason.change != null && pointReason.change > 0 ? 'pos' : pointReason.change != null && pointReason.change < 0 ? 'neg' : ''">
              {{ pointReason.change == null ? '—' : formatSigned(pointReason.change, selectedCurrency) }}
            </b>
          </span>
          <span>流水影响：<b class="num">{{ formatSigned(pointReason.eventImpact, selectedCurrency) }}</b></span>
          <span v-if="pointReason.truncated" class="muted">区间流水超过 100 条，仅显示最近 100 条</span>
        </div>
        <div class="table-scroll">
          <table class="data">
            <thead><tr><th>时间</th><th>原因</th><th>标的 / 账户</th><th>现金影响</th><th>金额</th><th>备注</th></tr></thead>
            <tbody>
              <tr v-for="row in pointReason.rows" :key="String(row.source) + String(row.id)" :class="{ void: row.voided }">
                <td>{{ formatDateTime(row.occurredAt) }}</td>
                <td>{{ reasonText(row.kind) }}</td>
                <td>{{ row.symbol || row.accountName || '—' }}</td>
                <td class="num">{{ formatSigned(row.cashImpact, selectedCurrency) }}</td>
                <td class="num">{{ formatMoney(row.amount, row.currency || selectedCurrency) }}</td>
                <td>{{ row.note || '—' }}</td>
              </tr>
              <tr v-if="!pointReason.rows.length && !pointReason.loading">
                <td colspan="6" class="empty">该区间没有有效流水</td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-if="pointReason.calibrations.length" class="reason-calibrations">
          <div v-for="row in pointReason.calibrations" :key="String(row.batchId)" class="small">
            校准：{{ formatDateTime(row.baselineAt) }} · {{ row.reason || '无说明' }}
          </div>
        </div>
      </div>
    </section>

    <section class="grid grid-2 mb">
      <div class="card">
        <div class="card-title"><h3>资金变动三段式</h3><span class="small muted">{{ flowText }}</span></div>
        <div class="toolbar">
          <div class="hover-dismiss" v-hover-dismiss>
  <el-date-picker v-model="flowRange.from" type="date" value-format="YYYY-MM-DD" @change="loadDailyFlow" />
</div>
          <div class="hover-dismiss" v-hover-dismiss>
  <el-date-picker v-model="flowRange.to" type="date" value-format="YYYY-MM-DD" @change="loadDailyFlow" />
</div>
        </div>
        <div v-if="!selectedAccountId" class="empty">暂无现金账户，请先新建账户</div>
        <div v-else class="table-scroll">
          <table class="data">
            <tbody>
              <tr><td>期初余额</td><td class="num">{{ formatMoney(dailyFlow.openingBalance, selectedCurrency) }}</td></tr>
              <tr><td>外部资金：入金</td><td class="num">{{ formatMoney(external.deposit) }}</td></tr>
              <tr><td>外部资金：出金</td><td class="num">{{ formatMoney(external.withdraw) }}</td></tr>
              <tr><td>外部资金：开户注资</td><td class="num">{{ formatMoney(external.openingFunding) }}</td></tr>
              <tr><td>交易结算：买入流出</td><td class="num">{{ formatMoney(settle.buyOutflow) }}</td></tr>
              <tr><td>交易结算：卖出流入</td><td class="num">{{ formatMoney(settle.sellInflow) }}</td></tr>
              <tr><td>交易结算：费用</td><td class="num">{{ formatMoney(settle.feeTotal) }}</td></tr>
              <tr><td>校准调整</td><td class="num">{{ formatMoney(dailyFlow.adjustment) }}</td></tr>
              <tr><td>期末余额</td><td class="num">{{ formatMoney(dailyFlow.closingBalance, selectedCurrency) }}</td></tr>
              <tr><td>勾稽</td><td>{{ check.passed === true ? '通过' : '不通过' }}（{{ check.expr }}，diff={{ check.diff ?? '—' }}）</td></tr>
            </tbody>
          </table>
        </div>
      </div>

      <div class="card">
        <div class="card-title"><h3>最近账页</h3><RouterLink to="/trades" class="small">全部流水 ›</RouterLink></div>
        <div class="table-scroll">
          <table class="data">
            <thead><tr><th>时间</th><th>类型</th><th>金额</th><th>备注</th></tr></thead>
            <tbody>
              <tr v-for="item in recentEntries" :key="String(item.id)" :class="{ void: item.voided }">
                <td>{{ formatDateTime(item.occurredAt) }}</td>
                <td>{{ item.kind }}</td>
                <td class="num">{{ formatMoney(item.amount, item.currency) }}</td>
                <td>{{ item.note ?? '—' }}</td>
              </tr>
              <tr v-if="!recentEntries.length"><td colspan="4" class="empty">暂无流水</td></tr>
            </tbody>
          </table>
        </div>
      </div>
    </section>

    <section v-if="rateCurrencyOptions.length" class="card">
      <div class="card-title">
        <h3>现金汇率曲线</h3>
        <el-select v-hover-dismiss v-model="selectedRateCurrency" style="width: 130px" @change="loadRates">
          <el-option v-for="currency in rateCurrencyOptions" :key="currency" :value="currency" :label="currency" />
        </el-select>
      </div>
      <LineChart :points="rateChartPoints" x-key="date" y-key="rate" />
      <div class="small muted mt">
        覆盖 {{ rates.coverage?.firstDate ?? '—' }} ~ {{ rates.coverage?.lastDate ?? '—' }}，
        缺失 {{ rates.coverage?.missingDays ?? '—' }} 天，沿用 {{ rates.carriedDays ?? 0 }} 天。
        停用币种历史仍可查询。
      </div>
    </section>

    <el-dialog v-model="accountDialog.visible" :title="accountDialog.editId ? '编辑现金账户' : '新建现金账户'" width="520px">
      <el-alert v-if="accountDialog.error" type="error" show-icon :closable="false" :title="accountDialog.error" class="mb" />
      <el-form label-width="100px">
        <el-form-item label="币种">
          <el-select v-hover-dismiss v-model="accountDialog.currency" :disabled="Boolean(accountDialog.editId)" filterable>
            <el-option
              v-for="item in currencyOptions"
              :key="item"
              :value="item"
              :label="item + (currencyMeta(item) ? ' · ' + currencyMeta(item) : '')"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="账户名">
          <el-input v-model="accountDialog.accountName" maxlength="32" />
        </el-form-item>
        <el-form-item label="期初余额">
          <el-input-number v-model="accountDialog.openingBalance" :precision="2" :min="0" controls-position="right" />
        </el-form-item>
        <el-form-item label="账务起始">
          <LedgerDateTimePicker v-model="accountDialog.openedAt" placeholder="选择账务起始时间" />
        </el-form-item>
        <el-form-item v-if="accountDialog.editId" label="状态">
          <el-select v-hover-dismiss v-model="accountDialog.status">
            <el-option value="ACTIVE" label="启用" />
            <el-option value="DISABLED" label="停用" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button type="primary" :loading="accountDialog.saving" @click="saveAccount">保存</el-button>
      </template>
    </el-dialog>
  </div>

    <el-dialog v-model="unlockDialog.visible" title="解锁转出" width="420px">
      <el-alert v-if="unlockDialog.error" type="error" show-icon :closable="false" :title="unlockDialog.error" class="mb" />
      <el-form label-width="90px">
        <el-form-item label="来源账户">
          <span>{{ unlockDialog.fromName }} · {{ unlockDialog.fromCurrency }} {{ unlockDialog.fromBalance }}</span>
        </el-form-item>
        <el-form-item label="目标账户">
          <el-select v-model="unlockDialog.toAccountId" placeholder="选择同币种账户" style="width: 100%">
            <el-option
              v-for="option in unlockTargetOptions"
              :key="String(option.id)"
              :value="Number(option.id)"
              :label="option.accountName + ' · ' + formatMoney(option.balance, option.currency)"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="金额">
          <el-input-number v-model="unlockDialog.amount" :min="0.01"
                           :max="unlockDialog.fromBalance" :precision="2" style="width: 100%" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="unlockDialog.remark" placeholder="选填" maxlength="100" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="unlockDialog.visible = false">取消</el-button>
        <el-button type="warning" :loading="unlockDialog.saving" @click="submitUnlockTransfer">确认解锁转出</el-button>
      </template>
    </el-dialog>

</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import LineChart from '../components/LineChart.vue';
import LedgerDateTimePicker from '../components/LedgerDateTimePicker.vue';
import { cashApi, dashboardApi, ledgerApi } from '../api/endpoints';
import { privacyStore } from '../stores/privacy';
import { errorMessage as getErrorMessage, formatDateTime, formatMoney, formatNumber, localDate, localDateDaysAgo, localDateTimeInput, toArray, toRecord } from '../utils/format';
import { notifyLedgerRefreshed, onLedgerRefreshed } from '../utils/events';

const loading = ref(false);
let unsubscribeLedgerRefresh: (() => void) | null = null;
const errorMessage = ref('');
const accountsResult = ref<Record<string, any>>({});
const currenciesResult = ref<Record<string, any>>({});
const ratesResult = ref<Record<string, any>>({});
const curve = ref<Record<string, any>>({});
const curveOperationsResult = ref<Record<string, any>>({});
const dailyFlow = ref<Record<string, any>>({});
const recentEntriesResult = ref<Record<string, any>>({});
const selectedAccountId = ref<number | null>(null);
const selectedCurrency = ref('CNY');
const selectedRateCurrency = ref('');
const curveRange = ref('7D');
const curveGranularity = ref('1H');
const selectedCurvePoint = ref<Record<string, any> | null>(null);
const pointReason = reactive({
  loading: false,
  error: '',
  previousValue: null as number | null,
  currentValue: null as number | null,
  change: null as number | null,
  eventImpact: 0,
  truncated: false,
  rows: [] as Record<string, any>[],
  calibrations: [] as Record<string, any>[]
});


const flowRange = reactive({
  from: localDateDaysAgo(30),
  to: localDate()
});
const accountDialog = reactive<{
  visible: boolean;
  editId: number | null;
  currency: string;
  accountName: string;
  openingBalance: number;
  openedAt: string;
  status: string;
  error: string;
  saving: boolean;
}>({
  visible: false, editId: null, currency: 'CNY', accountName: '', openingBalance: 0,
  openedAt: '', status: 'ACTIVE', error: '', saving: false
});
// 新建账户的幂等键：打开对话框时生成，提交失败重试复用，成功后清空。
let accountIdempotencyKey = '';

const accounts = computed(() => toArray<Record<string, any>>(accountsResult.value.items));
const accountGroups = computed(() => {
  const groups: Array<{ currency: string; items: Record<string, any>[] }> = [];
  for (const item of accounts.value) {
    const currency = String(item.currency ?? 'CNY');
    let group = groups.find(entry => entry.currency === currency);
    if (!group) {
      group = { currency, items: [] };
      groups.push(group);
    }
    group.items.push(item);
  }
  return groups;
});
const currencyOptions = computed(() => {
  const result = new Set<string>();
  for (const item of toArray<Record<string, any>>(currenciesResult.value.currencies)) {
    result.add(String(item.code));
  }
  for (const item of accounts.value) {
    if (item.currency) result.add(String(item.currency));
  }
  return [...result].sort();
});
const baseCurrencyCode = computed(() => String(currenciesResult.value.baseCurrency?.code ?? 'CNY'));
const rateCurrencyOptions = computed(() => {
  const result = new Set<string>();
  for (const item of accounts.value) {
    const currency = String(item.currency ?? '').trim().toUpperCase();
    if (currency && currency !== baseCurrencyCode.value) result.add(currency);
  }
  return [...result].sort();
});
const rateChartPoints = computed(() => {
  const rows = toArray<Record<string, any>>(ratesResult.value.items);
  if (!rows.length) return [];
  const byDate = new Map(rows.map(row => [String(row.date), row]));
  const from = new Date(String(ratesResult.value.from ?? rows[0].date) + 'T00:00:00');
  const to = new Date(String(ratesResult.value.to ?? rows[rows.length - 1].date) + 'T00:00:00');
  const result: Record<string, any>[] = [];
  for (let date = new Date(from); date <= to; date.setDate(date.getDate() + 1)) {
    const key = localDate(date);
    const row = byDate.get(key);
    result.push({ date: key, rate: row?.rate ?? null, isCarried: row?.isCarried ?? null });
  }
  return result;
});
const external = computed(() => toRecord(dailyFlow.value.external));
const settle = computed(() => toRecord(dailyFlow.value.settle));
const check = computed(() => toRecord(dailyFlow.value.check));
const rates = computed(() => ratesResult.value);
const recentEntries = computed(() => toArray<Record<string, any>>(recentEntriesResult.value.items));
const curveOperations = computed(() => toArray<Record<string, any>>(curveOperationsResult.value.items));
const curveCalibrations = computed(() => toArray<Record<string, any>>(curve.value.calibrations)
  .filter(row => String(row.subjectType) === 'CASH' && Number(row.subjectId) === Number(selectedAccountId.value)));
const displayCurvePoints = computed(() => {
  const rows = toArray<Record<string, any>>(curve.value.points);
  const validIndexes = rows
    .map((row, index) => ({ row, index }))
    .filter(item => item.row.value !== null && item.row.value !== undefined && item.row.value !== '')
    .map(item => item.index);
  if (!validIndexes.length) return [];

  const first = validIndexes[0];
  const last = validIndexes[validIndexes.length - 1];
  const start = Math.max(0, first - 1);
  const end = Math.min(rows.length - 1, last + 1);
  const focused = rows.slice(start, end + 1);
  const granularity = String(curve.value.granularity ?? 'DAY').toUpperCase();

  function bucketTime(value: unknown): Date {
    const parsed = new Date(String(value));
    if (Number.isNaN(parsed.getTime())) throw new Error('invalid bucket');
    return parsed;
  }

  function bucketKey(date: Date): string {
    const pad = (value: number, length = 2) => String(value).padStart(length, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
  }

  function paddedBucket(value: unknown, direction: -1 | 1): Record<string, any> {
    const bucket = bucketTime(value);
    const step = granularity === '1H' ? 3600_000
      : granularity === '4H' ? 4 * 3600_000
      : granularity === 'DAY' ? 24 * 3600_000
      : 24 * 3600_000;
    return {
      bucketStart: bucketKey(new Date(bucket.getTime() + direction * step)),
      capturedAt: null,
      value: null,
      dailyPnl: null,
      netCashFlow: null,
      isEod: false,
      preBaseline: false
    };
  }

  if (first === 0) focused.unshift(paddedBucket(focused[0].bucketStart, -1));
  if (last === rows.length - 1) focused.push(paddedBucket(focused[focused.length - 1].bucketStart, 1));
  return focused;
});
const flowText = computed(() => {
  if (dailyFlow.value.provisional === true) return '区间为临时口径，正式发布后以服务端为准';
  return '外部资金 + 交易结算 + 校准调整 = 期末 - 期初';
});

function currencyMeta(code: string): string {
  const row = toArray<Record<string, any>>(currenciesResult.value.currencies).find(item => String(item.code) === code);
  return row?.name == null ? '' : String(row.name);
}

function preferredAccount(items: Record<string, any>[]): Record<string, any> | undefined {
  return items.find(item => String(item.currency ?? '').toUpperCase() === baseCurrencyCode.value) ?? items[0];
}

function resetCurveReason(): void {
  selectedCurvePoint.value = null;
  pointReason.loading = false;
  pointReason.error = '';
  pointReason.previousValue = null;
  pointReason.currentValue = null;
  pointReason.change = null;
  pointReason.eventImpact = 0;
  pointReason.truncated = false;
  pointReason.rows = [];
  pointReason.calibrations = [];
}

async function load(): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    await privacyStore.refresh();
    const [accountResult, currencyResult] = await Promise.all([
      cashApi.list(),
      cashApi.currencies()
    ]);
    accountsResult.value = accountResult;
    currenciesResult.value = currencyResult;
    const items = toArray<Record<string, any>>(accountResult.items);
    const preferred = preferredAccount(items);
    ensureRateCurrency(preferred?.currency == null ? undefined : String(preferred.currency));
    const currentExists = items.some(item => Number(item.id) === Number(selectedAccountId.value));
    if (!currentExists && preferred) {
      selectedAccountId.value = Number(preferred.id);
      selectedCurrency.value = String(preferred.currency ?? baseCurrencyCode.value);
      ensureRateCurrency(selectedCurrency.value);
    }
    await Promise.all([loadCurveBundle(false), loadDailyFlow(), loadRates(), loadRecentEntries()]);
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '现金数据加载失败');
  } finally {
    loading.value = false;
  }
}

async function selectAccount(item: Record<string, any>): Promise<void> {
  selectedAccountId.value = Number(item.id);
  selectedCurrency.value = String(item.currency ?? 'CNY');
  ensureRateCurrency(selectedCurrency.value);
  await Promise.all([loadCurveBundle(false), loadDailyFlow(), loadRates(), loadRecentEntries()]);
}

async function onSelectedAccountChange(): Promise<void> {
  const current = accounts.value.find(item => Number(item.id) === Number(selectedAccountId.value));
  selectedCurrency.value = String(current?.currency ?? selectedCurrency.value);
  ensureRateCurrency(selectedCurrency.value);
  await Promise.all([loadCurveBundle(false), loadDailyFlow(), loadRates(), loadRecentEntries()]);
}

async function onCurveSettingsChange(): Promise<void> {
  await loadCurveBundle(true);
}

async function loadCurveBundle(clearSelection: boolean): Promise<void> {
  if (clearSelection) resetCurveReason();
  await Promise.allSettled([loadCurve(), loadCurveOperations()]);
}

async function loadCurve(): Promise<void> {
  if (!selectedAccountId.value) {
    curve.value = {};
    return;
  }
  curve.value = await dashboardApi.curves({
    type: 'CASH',
    cashAccountId: selectedAccountId.value,
    range: curveRange.value,
    granularity: curveGranularity.value
  });
}

async function loadCurveOperations(): Promise<void> {
  if (!selectedAccountId.value) {
    curveOperationsResult.value = {};
    return;
  }
  const rangeDays = curveRange.value === '7D' ? 7
    : curveRange.value === '90D' ? 90
    : curveRange.value === '1Y' ? 365
    : curveRange.value === 'ALL' ? 3650 : 30;
  curveOperationsResult.value = await dashboardApi.operations({
    from: localDateDaysAgo(rangeDays),
    to: localDate(),
    granularity: curveGranularity.value,
    bucketMode: 'VALUATION',
    accountId: selectedAccountId.value
  });
}

async function loadDailyFlow(): Promise<void> {
  if (!selectedAccountId.value) {
    dailyFlow.value = {};
    return;
  }
  dailyFlow.value = await cashApi.dailyFlow(selectedAccountId.value, { from: flowRange.from, to: flowRange.to });
}

async function loadRecentEntries(): Promise<void> {
  if (!selectedAccountId.value) {
    recentEntriesResult.value = {};
    return;
  }
  recentEntriesResult.value = await ledgerApi.entries({ accountId: selectedAccountId.value, limit: 20 });
}

async function loadRates(): Promise<void> {
  if (!selectedRateCurrency.value || !rateCurrencyOptions.value.includes(selectedRateCurrency.value)) {
    ratesResult.value = {};
    return;
  }
  ratesResult.value = await cashApi.rates({ currency: selectedRateCurrency.value });
}

function numericValue(value: unknown): number | null {
  if (value === null || value === undefined || value === '') return null;
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : null;
}

function parseTime(value: unknown): Date | null {
  if (value === null || value === undefined || value === '') return null;
  const parsed = new Date(String(value));
  return Number.isNaN(parsed.getTime()) ? null : parsed;
}

function formatSigned(value: unknown, currency?: unknown): string {
  const parsed = Number(value ?? 0);
  const safe = Number.isFinite(parsed) ? parsed : 0;
  return (safe > 0 ? '+' : '') + formatMoney(safe, currency);
}

function reasonText(kind: unknown): string {
  const map: Record<string, string> = {
    BUY: '买入资产',
    SELL: '卖出资产',
    DEPOSIT: '入金',
    WITHDRAW: '出金',
    REVERSE: '红冲凭证',
    OPENING: '开户注资'
  };
  return map[String(kind ?? '').toUpperCase()] ?? String(kind ?? '—');
}

function curvePointIndex(row: Record<string, any>): number {
  const target = parseTime(row.bucketStart ?? row.baselineAt);
  if (!target) return -1;
  const points = toArray<Record<string, any>>(curve.value.points);
  let exact = points.findIndex(point => parseTime(point.bucketStart)?.getTime() === target.getTime());
  if (exact >= 0) return exact;
  exact = points.findIndex(point => {
    const bucketStart = parseTime(point.bucketStart);
    return bucketStart != null && bucketStart.getTime() >= target.getTime();
  });
  return exact;
}

async function onCurvePoint(row: Record<string, any>): Promise<void> {
  selectedCurvePoint.value = row;
  await loadCurveReason(row);
}

function onCurveOperation(row: Record<string, any>): void {
  const index = curvePointIndex(row);
  const point = toArray<Record<string, any>>(curve.value.points)[index];
  if (point) void onCurvePoint(point);
}

function onCurveCalibration(row: Record<string, any>): void {
  const index = curvePointIndex(row);
  const point = toArray<Record<string, any>>(curve.value.points)[index];
  if (point) void onCurvePoint(point);
}

async function loadCurveReason(row: Record<string, any>): Promise<void> {
  if (!selectedAccountId.value || !row) return;
  const points = toArray<Record<string, any>>(curve.value.points);
  const index = points.findIndex(point => String(point.bucketStart) === String(row.bucketStart));
  if (index < 0) return;
  const current = points[index];
  const previous = index > 0 ? points[index - 1] : null;
  const bucketStart = parseTime(current.bucketStart);
  const bucketEnd = parseTime(current.bucketEnd ?? current.capturedAt ?? current.bucketStart);
  if (!bucketStart || !bucketEnd) return;
  const currentValue = numericValue(current.value);
  const previousValue = previous == null ? null : numericValue(previous.value);
  pointReason.loading = true;
  pointReason.error = '';
  pointReason.previousValue = previousValue;
  pointReason.currentValue = currentValue;
  pointReason.change = previousValue == null || currentValue == null ? null : currentValue - previousValue;
  try {
    const result = await ledgerApi.entries({
      accountId: selectedAccountId.value,
      from: localDate(bucketStart),
      to: localDate(bucketEnd),
      limit: 100,
      direction: 'next'
    });
    const rows = toArray<Record<string, any>>(result.items).filter(item => {
      if (item.voided === true) return false;
      const occurredAt = parseTime(item.occurredAt);
      return occurredAt != null && occurredAt.getTime() > bucketStart.getTime()
        && occurredAt.getTime() <= bucketEnd.getTime();
    });
    pointReason.rows = rows;
    pointReason.eventImpact = rows.reduce((sum, item) => sum + (numericValue(item.cashImpact) ?? 0), 0);
    pointReason.truncated = result.hasMore === true;
    pointReason.calibrations = curveCalibrations.value.filter(item => {
      if (item.reverted === true) return false;
      const baselineAt = parseTime(item.baselineAt);
      return baselineAt != null && baselineAt.getTime() > bucketStart.getTime()
        && baselineAt.getTime() <= bucketEnd.getTime();
    });
  } catch (error) {
    pointReason.rows = [];
    pointReason.calibrations = [];
    pointReason.eventImpact = 0;
    pointReason.error = getErrorMessage(error, '变动原因加载失败');
  } finally {
    pointReason.loading = false;
  }
}

function ensureRateCurrency(preferred?: string): void {
  const normalized = preferred?.trim().toUpperCase();
  if (normalized && normalized !== baseCurrencyCode.value
      && rateCurrencyOptions.value.includes(normalized)) {
    selectedRateCurrency.value = normalized;
    return;
  }
  if (!rateCurrencyOptions.value.includes(selectedRateCurrency.value)) {
    selectedRateCurrency.value = rateCurrencyOptions.value[0] ?? '';
  }
}

function openCreateAccount(): void {
  accountDialog.visible = true;
  accountDialog.editId = null;
  accountDialog.currency = currencyOptions.value[0] ?? 'CNY';
  accountDialog.accountName = '';
  accountDialog.openingBalance = 0;
  accountDialog.openedAt = localDateTimeInput();
  accountDialog.status = 'ACTIVE';
  accountDialog.error = '';
  accountIdempotencyKey = crypto.randomUUID();
}

function openEditAccount(item: Record<string, any>): void {
  accountDialog.visible = true;
  accountIdempotencyKey = '';
  accountDialog.editId = Number(item.id);
  accountDialog.currency = String(item.currency ?? 'CNY');
  accountDialog.accountName = String(item.accountName ?? '');
  accountDialog.openingBalance = Number(item.openingBalance ?? 0);
  accountDialog.openedAt = '';
  accountDialog.status = String(item.status ?? 'ACTIVE');
  accountDialog.error = '';
}

async function saveAccount(): Promise<void> {
  if (!accountDialog.accountName.trim()) {
    accountDialog.error = '账户名不能为空';
    return;
  }
  accountDialog.saving = true;
  accountDialog.error = '';
  try {
    if (accountDialog.editId) {
      await cashApi.update(accountDialog.editId, {
        accountName: accountDialog.accountName.trim(),
        openingBalance: accountDialog.openingBalance,
        status: accountDialog.status
      });
    } else {
      if (!accountDialog.openedAt) {
        accountDialog.error = '账务起始时间不能为空';
        return;
      }
      await cashApi.create({
        currency: accountDialog.currency,
        accountName: accountDialog.accountName.trim(),
        openingBalance: accountDialog.openingBalance,
        openedAt: accountDialog.openedAt
      }, accountIdempotencyKey);
      notifyLedgerRefreshed();
    }
    ElMessage.success('现金账户已保存');
    accountDialog.visible = false;
    accountIdempotencyKey = '';
    await load();
  } catch (error) {
    accountDialog.error = getErrorMessage(error, '保存失败，表单已保留');
  } finally {
    accountDialog.saving = false;
  }
}

onMounted(() => {
  unsubscribeLedgerRefresh = onLedgerRefreshed(() => {
    void load();
  });
  void load();
});

onBeforeUnmount(() => {
  unsubscribeLedgerRefresh?.();
});

// ---- 锁定 / 隐藏 / 解锁转出 ----
const unlockDialog = reactive<{
  visible: boolean;
  fromId: number | null;
  fromName: string;
  fromCurrency: string;
  fromBalance: number;
  toAccountId: number | null;
  amount: number;
  remark: string;
  saving: boolean;
  error: string;
}>({
  visible: false, fromId: null, fromName: '', fromCurrency: 'CNY', fromBalance: 0,
  toAccountId: null, amount: 0, remark: '', saving: false, error: ''
});
let unlockIdempotencyKey = '';

const { privacyMode } = privacyStore;

function openUnlockTransfer(item: Record<string, any>): void {
  unlockDialog.visible = true;
  unlockDialog.fromId = Number(item.id);
  unlockDialog.fromName = String(item.accountName ?? '');
  unlockDialog.fromCurrency = String(item.currency ?? 'CNY');
  unlockDialog.fromBalance = Number(item.balance ?? 0);
  unlockDialog.toAccountId = null;
  unlockDialog.amount = 0;
  unlockDialog.remark = '';
  unlockDialog.error = '';
  unlockIdempotencyKey = crypto.randomUUID();
}

const unlockTargetOptions = computed(() =>
  accounts.value.filter(item =>
    String(item.currency) === unlockDialog.fromCurrency
    && Number(item.id) !== unlockDialog.fromId
  )
);

async function submitUnlockTransfer(): Promise<void> {
  if (!unlockDialog.fromId || !unlockDialog.toAccountId) {
    unlockDialog.error = '请选择目标账户';
    return;
  }
  if (!(unlockDialog.amount > 0) || unlockDialog.amount > unlockDialog.fromBalance) {
    unlockDialog.error = '金额必须大于 0 且不超过来源账户余额';
    return;
  }
  unlockDialog.saving = true;
  unlockDialog.error = '';
  try {
    await cashApi.unlockTransfer(unlockDialog.fromId, {
      toAccountId: unlockDialog.toAccountId,
      amount: unlockDialog.amount,
      remark: unlockDialog.remark
    }, unlockIdempotencyKey);
    ElMessage.success('解锁转出成功');
    unlockDialog.visible = false;
    unlockIdempotencyKey = '';
    notifyLedgerRefreshed();
    await load();
  } catch (error) {
    unlockDialog.error = getErrorMessage(error, '解锁转出失败');
  } finally {
    unlockDialog.saving = false;
  }
}

</script>

<style scoped>
tr.selected td { background: #edf2f7; }
.locked-tag { background: #fef3c7; color: #92400e; }
.hidden-tag { background: #e5e7eb; color: #4b5563; }
.privacy-header { gap: 8px; }
.curve-account-select { width: 280px; }
.reason-panel {
  margin-top: 14px;
  padding: 14px;
  border: 1px solid var(--rule);
  border-radius: var(--r);
  background: var(--wash);
}
.reason-summary {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 20px;
  margin-bottom: 10px;
  color: var(--ink-2);
}
.reason-calibrations {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--rule-2);
  color: var(--ink-2);
}
</style>

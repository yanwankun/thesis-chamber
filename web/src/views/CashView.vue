<template>
  <div class="page">
    <header class="page-header">
      <div>
        <h1>现金</h1>
        <p>同币种账户分行显示；切换账户时余额曲线、三段式账页与最近流水均按独立 accountId 查询。</p>
      </div>
      <div class="flex">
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
                <td><span class="tag" :class="String(item.status).toLowerCase()">{{ item.status }}</span></td>
                <td>{{ item.fxRateToCny ? formatNumber(item.fxRateToCny, 6) : '—' }}</td>
                <td>
                  <el-button text size="small" @click="openEditAccount(item)">改名 / 校准</el-button>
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
              v-model="curveRange"
              style="width: 110px"
              @change="loadCurve"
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
              @change="loadCurve"
            >
              <el-option value="1H" label="1 小时" />
              <el-option value="4H" label="4 小时" />
              <el-option value="DAY" label="按天" />
          </el-select>
        </div>
      </div>
      <LineChart :points="curve.points" />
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
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { ElMessage } from 'element-plus';
import LineChart from '../components/LineChart.vue';
import LedgerDateTimePicker from '../components/LedgerDateTimePicker.vue';
import { cashApi, dashboardApi, ledgerApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, formatDateTime, formatMoney, formatNumber, localDate, localDateDaysAgo, localDateTimeInput, toArray, toRecord } from '../utils/format';
import { notifyLedgerRefreshed, onLedgerRefreshed } from '../utils/events';

const loading = ref(false);
let unsubscribeLedgerRefresh: (() => void) | null = null;
const errorMessage = ref('');
const accountsResult = ref<Record<string, any>>({});
const currenciesResult = ref<Record<string, any>>({});
const ratesResult = ref<Record<string, any>>({});
const curve = ref<Record<string, any>>({});
const dailyFlow = ref<Record<string, any>>({});
const recentEntriesResult = ref<Record<string, any>>({});
const selectedAccountId = ref<number | null>(null);
const selectedCurrency = ref('CNY');
const selectedRateCurrency = ref('');
const curveRange = ref('30D');
const curveGranularity = ref('DAY');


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
const flowText = computed(() => {
  if (dailyFlow.value.provisional === true) return '区间为临时口径，正式发布后以服务端为准';
  return '外部资金 + 交易结算 + 校准调整 = 期末 - 期初';
});

function currencyMeta(code: string): string {
  const row = toArray<Record<string, any>>(currenciesResult.value.currencies).find(item => String(item.code) === code);
  return row?.name == null ? '' : String(row.name);
}

async function load(): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    const [accountResult, currencyResult] = await Promise.all([
      cashApi.list(),
      cashApi.currencies()
    ]);
    accountsResult.value = accountResult;
    currenciesResult.value = currencyResult;
    const first = toArray<Record<string, any>>(accountResult.items)[0];
    ensureRateCurrency(first?.currency == null ? undefined : String(first.currency));
    if (selectedAccountId.value === null && first) selectAccount(first);
    else {
      await Promise.all([loadCurve(), loadDailyFlow(), loadRates(), loadRecentEntries()]);
    }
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
  await Promise.all([loadCurve(), loadDailyFlow(), loadRates(), loadRecentEntries()]);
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
}

function openEditAccount(item: Record<string, any>): void {
  accountDialog.visible = true;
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
      }, crypto.randomUUID());
      notifyLedgerRefreshed();
    }
    ElMessage.success('现金账户已保存');
    accountDialog.visible = false;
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
</script>

<style scoped>
tr.selected td { background: #edf2f7; }
</style>

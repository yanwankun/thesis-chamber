<template>
  <el-dialog v-model="visible" title="账实核对与仓位校准" width="860px" top="6vh" destroy-on-close @open="load">
    <div v-if="loading" v-loading="true" style="height: 240px"></div>
    <template v-else>
      <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />
      <el-alert
        v-if="context && !context.canCalibrate"
        type="warning"
        show-icon
        :closable="false"
        title="校准冻结：当日已有记账或正额开户，不能覆盖会改变财务日口径"
        class="mb"
      />

      <el-alert
        type="info"
        show-icon
        :closable="false"
        title="锚点为当日 00:00；锚点前流水冻结只读，校准后新版本从锚点重放"
        class="mb"
      />

      <h3>持仓系统值与真实值</h3>
      <div class="table-scroll">
        <table class="data">
          <thead>
            <tr><th>标的</th><th>系统数量</th><th>真实数量</th><th>系统均价</th><th>真实均价</th><th>币种</th></tr>
          </thead>
          <tbody>
            <tr v-for="item in positions" :key="String(item.assetId)">
              <td>{{ item.symbol }} · {{ item.name ?? '—' }}</td>
              <td class="num">{{ formatQty(item.quantity) }}</td>
              <td><el-input-number v-model="item.inputQty" size="small" :precision="6" :disabled="frozen" /></td>
              <td class="num">{{ formatMoney(item.avgCost, item.currency) }}</td>
              <td><el-input-number v-model="item.inputAvgCost" size="small" :precision="6" :disabled="frozen" /></td>
              <td>{{ item.currency }}</td>
            </tr>
            <tr v-if="!positions.length"><td colspan="6" class="empty">暂无可校准持仓</td></tr>
          </tbody>
        </table>
      </div>

      <h3 class="mt">现金系统值与真实值</h3>
      <div class="table-scroll">
        <table class="data">
          <thead><tr><th>账户</th><th>系统余额</th><th>真实余额</th><th>币种</th></tr></thead>
          <tbody>
            <tr v-for="item in cashAccounts" :key="String(item.cashAccountId)">
              <td>{{ item.accountName }}</td>
              <td class="num">{{ formatMoney(item.balance, item.currency) }}</td>
              <td><el-input-number v-model="item.inputBalance" size="small" :precision="2" :disabled="frozen" /></td>
              <td>{{ item.currency }}</td>
            </tr>
            <tr v-if="!cashAccounts.length"><td colspan="4" class="empty">暂无可校准账户</td></tr>
          </tbody>
        </table>
      </div>

      <el-form class="mt" label-width="88px">
        <el-form-item label="原因">
          <el-input v-model="reason" maxlength="255" show-word-limit :disabled="frozen" />
        </el-form-item>
      </el-form>
      <div class="toolbar">
        <el-button type="primary" :disabled="frozen" :loading="saving" @click="submit">提交校准</el-button>
        <el-button :loading="loading" @click="load">刷新系统值</el-button>
      </div>

      <h3 class="mt">校准记录</h3>
      <div class="table-scroll">
        <table class="data">
          <thead><tr><th>批次</th><th>锚点</th><th>状态</th><th>版本</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="item in records" :key="String(item.batchId)">
              <td>{{ item.batchId }}</td>
              <td>{{ formatDateTime(item.baselineAt) }}</td>
              <td><span class="tag" :class="String(item.state).toLowerCase()">{{ item.state }}</span></td>
              <td>{{ item.ledgerVersion ?? '—' }}</td>
              <td>
                <el-button
                  v-if="item.batchId === latestBatchId"
                  size="small"
                  type="danger"
                  plain
                  :loading="saving"
                  @click="revert(item.batchId)"
                >撤销最新</el-button>
                <span v-else class="muted">只读</span>
              </td>
            </tr>
            <tr v-if="!records.length"><td colspan="5" class="empty">暂无校准记录</td></tr>
          </tbody>
        </table>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { dashboardApi, ledgerApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, formatDateTime, formatMoney, formatQty, toArray, toRecord } from '../utils/format';
import { notifyLedgerRefreshed } from '../utils/events';

interface PositionRow extends Record<string, any> {
  assetId: number;
  symbol: string;
  name?: string;
  currency: string;
  quantity: string;
  avgCost?: string;
  inputQty: number;
  inputAvgCost: number;
}
interface CashRow extends Record<string, any> {
  cashAccountId: number;
  accountName: string;
  currency: string;
  balance: string;
  inputBalance: number;
}
interface CalibrationRecord {
  batchId: number;
  baselineAt: unknown;
  state: string;
  ledgerVersion?: string | number;
}

const props = defineProps<{ modelValue: boolean }>();
const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void; (e: 'refreshed'): void }>();
const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value)
});

const loading = ref(false);
const saving = ref(false);
const errorMessage = ref('');
const context = ref<Record<string, any> | null>(null);
const positions = ref<PositionRow[]>([]);
const cashAccounts = ref<CashRow[]>([]);
const records = ref<CalibrationRecord[]>([]);
const reason = ref('');
// 校准/撤销的幂等键：每次打开对话框生成一次，失败重试复用，避免重复校准。
let pendingIdempotencyKey = '';

const frozen = computed(() => !context.value?.canCalibrate);
const latestBatchId = computed(() => records.value[0]?.batchId ?? null);

async function load(): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  pendingIdempotencyKey = crypto.randomUUID();
  try {
    const [contextResult, curveResult] = await Promise.all([
      ledgerApi.calibrationContext(),
      dashboardApi.curves({ type: 'CUM_PNL', range: 'ALL', granularity: 'DAY' })
    ]);
    context.value = contextResult;
    positions.value = toArray<Record<string, any>>(contextResult.positions).map(item => ({
      ...item,
      assetId: Number(item.assetId),
      symbol: String(item.symbol ?? ''),
      name: item.name == null ? undefined : String(item.name),
      currency: String(item.currency ?? ''),
      quantity: String(item.quantity ?? '0'),
      avgCost: item.avgCost == null ? undefined : String(item.avgCost),
      inputQty: Number(item.quantity ?? 0),
      inputAvgCost: Number(item.avgCost ?? 0)
    })) as PositionRow[];
    cashAccounts.value = toArray<Record<string, any>>(contextResult.cashAccounts).map(item => ({
      ...item,
      cashAccountId: Number(item.cashAccountId),
      accountName: String(item.accountName ?? ''),
      currency: String(item.currency ?? ''),
      balance: String(item.balance ?? '0'),
      inputBalance: Number(item.balance ?? 0)
    })) as CashRow[];

    const unique = new Map<number, unknown>();
    for (const calibration of toArray<Record<string, any>>(curveResult.calibrations)) {
      const batchId = Number(calibration.batchId);
      if (Number.isFinite(batchId) && batchId > 0 && !unique.has(batchId)) {
        unique.set(batchId, calibration);
      }
    }
    const batchIds = [...unique.keys()].slice(0, 20);
    const calibrationRows = batchIds.map(id => toRecord(unique.get(id)));
    const details = await Promise.all(batchIds.map(id => ledgerApi.batchResult(id)));
    records.value = details.map((detail, index) => ({
      batchId: batchIds[index],
      baselineAt: calibrationRows[index].baselineAt,
      state: String(detail.state ?? 'PENDING'),
      ledgerVersion: Number(detail.publishedVersion ?? detail.ledgerVersion ?? 0) || undefined
    }));
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '校准上下文加载失败');
  } finally {
    loading.value = false;
  }
}

async function submit(): Promise<void> {
  if (frozen.value) return;
  if (!reason.value.trim()) {
    ElMessage.warning('请填写校准原因');
    return;
  }
  saving.value = true;
  errorMessage.value = '';
  try {
    // 只提交实际修改的主体；未修改的持仓/账户不参与 4027 冲突检查。
    const changedPositions = positions.value.filter(item =>
      Number(item.inputQty) !== Number(item.quantity)
      || Number(item.inputAvgCost) !== Number(item.avgCost ?? 0)
    );
    const changedCashAccounts = cashAccounts.value.filter(item =>
      Number(item.inputBalance) !== Number(item.balance)
    );
    if (!changedPositions.length && !changedCashAccounts.length) {
      ElMessage.warning('请先修改至少一个持仓或现金余额');
      return;
    }

    await ledgerApi.calibrate({
      reason: reason.value,
      baselineAt: null,
      positions: changedPositions.map(item => ({
        assetId: item.assetId,
        qty: item.inputQty,
        avgCost: Number(item.inputQty) === 0 ? null : item.inputAvgCost
      })),
      cashAccounts: changedCashAccounts.map(item => ({
        cashAccountId: item.cashAccountId,
        balance: item.inputBalance
      }))
    }, pendingIdempotencyKey, String(context.value?.ledgerVersion ?? ''));
    ElMessage.success('校准已发布');
    pendingIdempotencyKey = '';
    notifyLedgerRefreshed();
    emit('refreshed');
    await load();
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '校准失败，表单已保留');
  } finally {
    saving.value = false;
  }
}

async function revert(batchId: number): Promise<void> {
  try {
    await ElMessageBox.confirm('撤销最新校准会把锚点后账本恢复到校准前版本。确认撤销？', '二次确认', { type: 'warning' });
  } catch {
    return;
  }
  saving.value = true;
  errorMessage.value = '';
  try {
    await ledgerApi.revertCalibration(batchId, pendingIdempotencyKey);
    ElMessage.success('校准撤销已提交');
    pendingIdempotencyKey = '';
    notifyLedgerRefreshed(batchId);
    emit('refreshed');
    await load();
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '撤销失败');
  } finally {
    saving.value = false;
  }
}
</script>


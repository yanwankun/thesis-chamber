<template>
  <el-dialog v-model="visible" title="流水详情" width="820px" destroy-on-close @open="load">
    <div v-if="loading" v-loading="true" style="height: 220px"></div>
    <template v-else-if="entry">
      <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />
      <el-alert v-if="entry.preBaseline" type="warning" show-icon :closable="false" title="该流水早于最新校准锚点，只读" class="mb" />
      <el-alert v-if="entry.voided" type="info" show-icon :closable="false" title="该流水已作废，仅用于追溯" class="mb" />

      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="时间">{{ formatDateTime(entry.occurredAt) }}</el-descriptions-item>
        <el-descriptions-item label="类型">
          <span class="tag" :class="String(entry.kind).toLowerCase()">{{ kindText(entry.kind) }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="标的">{{ entry.symbol ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="账户">{{ entry.accountName ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="数量">{{ formatQty(entry.quantity) }}</el-descriptions-item>
        <el-descriptions-item label="价格">{{ formatMoney(entry.price, entry.currency) }}</el-descriptions-item>
        <el-descriptions-item label="金额">{{ formatMoney(entry.amount, entry.currency) }}</el-descriptions-item>
        <el-descriptions-item label="折 CNY">{{ formatMoney(entry.amountCny) }}</el-descriptions-item>
        <el-descriptions-item label="修订版本">{{ entry.revisionNo ?? 0 }}</el-descriptions-item>
        <el-descriptions-item label="备注">{{ entry.note ?? '—' }}</el-descriptions-item>
      </el-descriptions>

      <h3 class="mt">修订记录</h3>
      <div class="table-scroll">
        <table class="data">
          <thead><tr><th>版本</th><th>动作</th><th>原因</th><th>字段</th><th>时间</th></tr></thead>
          <tbody>
            <tr v-for="item in revisions" :key="String(item.revisionNo)">
              <td>{{ item.revisionNo }}</td>
              <td>{{ item.action }}</td>
              <td>{{ item.reason ?? '—' }}</td>
              <td>{{ formatChangedFields(item.changedFields) }}</td>
              <td>{{ formatDateTime(item.createdAt) }}</td>
            </tr>
            <tr v-if="!revisions.length"><td colspan="5" class="empty">暂无修订记录</td></tr>
          </tbody>
        </table>
      </div>

      <h3 class="mt">更正 / 撤销</h3>
      <p class="small muted">只有服务端返回 canAmend / canVoid 时开放操作；旧版本冲突会保留草稿并提示重新打开详情。</p>
      <el-form label-width="88px" class="form-grid">
        <el-form-item v-if="source === 'TRADE'" label="数量">
          <el-input-number v-model="amend.qty" :precision="6" :min="0" :disabled="!canAmend" />
        </el-form-item>
        <el-form-item v-if="source === 'TRADE'" label="价格">
          <el-input-number v-model="amend.price" :precision="6" :min="0" :disabled="!canAmend" />
        </el-form-item>
        <el-form-item v-if="source === 'TRADE'" label="费用">
          <el-input-number v-model="amend.fee" :precision="2" :min="0" :disabled="!canAmend" />
        </el-form-item>
        <el-form-item v-if="source === 'CASH'" label="金额">
          <el-input-number v-model="amend.amount" :precision="2" :min="0" :disabled="!canAmend" />
        </el-form-item>
        <el-form-item v-if="source === 'CASH'" label="时间">
          <el-input v-model="amend.occurredAt" :disabled="!canAmend" placeholder="YYYY-MM-DDTHH:mm:ss" />
        </el-form-item>
        <el-form-item label="原因">
          <el-input v-model="reason" maxlength="255" show-word-limit :disabled="!canAmend && !canVoid" />
        </el-form-item>
      </el-form>
      <div class="toolbar">
        <el-button type="primary" :disabled="!canAmend" :loading="saving" @click="amendEntry">提交更正</el-button>
        <el-button type="danger" plain :disabled="!canVoid" :loading="saving" @click="reverseEntry">红冲撤销</el-button>
      </div>
    </template>
    <div v-else class="empty">未找到流水</div>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { ledgerApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, formatDateTime, formatMoney, formatQty, toArray, toRecord } from '../utils/format';
import { trackLedgerPublication } from '../utils/ledgerPublication';

const props = defineProps<{
  modelValue: boolean;
  source: string;
  id?: number | string | null;
}>();
const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void; (e: 'refreshed'): void }>();

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value)
});

const loading = ref(false);
const saving = ref(false);
const errorMessage = ref('');
const entry = ref<Record<string, any> | null>(null);
const reason = ref('');
const amend = reactive({ qty: 0, price: 0, fee: 0, amount: 0, occurredAt: '' });
// 红冲/更正的幂等键：每次打开详情生成一次，失败重试复用，避免重复红冲。
let pendingIdempotencyKey = '';

const revisions = computed(() => toArray<Record<string, any>>(entry.value?.revisions).slice().reverse());
const canAmend = computed(() => Boolean(entry.value?.canAmend) && !entry.value?.preBaseline && !entry.value?.voided);
const canVoid = computed(() => Boolean(entry.value?.canVoid) && !entry.value?.preBaseline && !entry.value?.voided);

watch(() => props.id, () => {
  if (props.modelValue) void load();
});

async function load(): Promise<void> {
  if (!props.id) return;
  loading.value = true;
  errorMessage.value = '';
  pendingIdempotencyKey = crypto.randomUUID();
  try {
    entry.value = await ledgerApi.detail(props.source, props.id);
    amend.qty = Number(entry.value?.quantity ?? 0);
    amend.price = Number(entry.value?.price ?? 0);
    amend.fee = Number(entry.value?.fee ?? 0);
    amend.amount = Number(entry.value?.amount ?? 0);
    amend.occurredAt = String(entry.value?.occurredAt ?? '');
    reason.value = '';
  } catch (error) {
    entry.value = null;
    errorMessage.value = getErrorMessage(error, '流水详情加载失败');
  } finally {
    loading.value = false;
  }
}

function kindText(value: unknown): string {
  const map: Record<string, string> = {
    BUY: '买入', SELL: '卖出', OPEN: '期初持仓', DEPOSIT: '入金', WITHDRAW: '出金', REVERSE: '红冲', OPENING: '开户注资'
  };
  return map[String(value)] ?? String(value);
}

function formatChangedFields(value: unknown): string {
  if (Array.isArray(value)) return value.map(String).join(', ');
  const record = toRecord(value);
  return Object.entries(record).map(([key, item]) => key + ': ' + String(item)).join(', ') || '—';
}

function ifMatch(): string {
  return String(entry.value?.revisionNo ?? 0);
}

function amendBody(): Record<string, any> {
  return props.source === 'TRADE'
    ? { reason: reason.value, qty: amend.qty, price: amend.price, fee: amend.fee }
    : { reason: reason.value, amount: amend.amount, occurredAt: amend.occurredAt };
}

async function amendEntry(): Promise<void> {
  if (!props.id || !canAmend.value) return;
  if (!reason.value.trim()) {
    ElMessage.warning('请填写更正原因');
    return;
  }
  saving.value = true;
  errorMessage.value = '';
  try {
    const path = props.source === 'TRADE' ? '/trades/' + props.id : '/cash-flows/' + props.id;
    await ledgerApi.precheck('PUT', path, amendBody());
    const result = props.source === 'TRADE'
      ? await ledgerApi.amendTrade(props.id, amendBody(), ifMatch())
      : await ledgerApi.amendCashFlow(props.id, amendBody(), ifMatch());
    trackLedgerPublication(result, '更正已发布', () => {
      emit('refreshed');
      if (visible.value) void load();
    });
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '更正失败，草稿已保留');
  } finally {
    saving.value = false;
  }
}

async function reverseEntry(): Promise<void> {
  if (!props.id || !canVoid.value) return;
  try {
    await ElMessageBox.confirm('红冲会生成反向凭证，原流水保留可追溯。确认撤销？', '二次确认', { type: 'warning' });
  } catch {
    return;
  }
  saving.value = true;
  errorMessage.value = '';
  try {
    const body = { reason: reason.value || '用户撤销流水' };
    const path = props.source === 'TRADE' ? '/trades/' + props.id + '/reverse' : '/cash-flows/' + props.id + '/reverse';
    await ledgerApi.precheck('POST', path, body);
    const result = props.source === 'TRADE'
      ? await ledgerApi.reverseTrade(props.id, body, pendingIdempotencyKey)
      : await ledgerApi.reverseCashFlow(props.id, body, pendingIdempotencyKey);
    trackLedgerPublication(result, '撤销凭证已发布', () => {
      emit('refreshed');
      if (visible.value) void load();
    });
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '撤销失败');
  } finally {
    saving.value = false;
  }
}
</script>

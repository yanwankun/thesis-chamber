<template>
  <el-dialog
    v-model="visible"
    width="min(560px, calc(100vw - 32px))"
    class="asset-dialog"
    align-center
    :close-on-click-modal="false"
    destroy-on-close
    @open="initialize"
  >
    <template #header>
      <div class="dialog-heading">
        <h2>{{ editId ? '修改资产' : '新增标的' }}</h2>
        <p>{{ editId ? (feedStatusEditable ? '标的身份不可修改，可维护名称、币种与估值参与状态' : '标的身份不可修改，可维护名称与币种') : '先搜索主数据，再补充缺失字段' }}</p>
      </div>
    </template>

    <el-alert
      v-if="errorMessage"
      type="error"
      show-icon
      :closable="false"
      :title="errorMessage"
      class="mb"
    />

    <div v-if="!editId" class="create-flow">
      <section class="search-section">
        <label class="design-field">
          <span class="field-label">先搜索标的</span>
          <input
            v-model="keyword"
            class="design-input"
            maxlength="32"
            autocomplete="off"
            placeholder="输入代码或名称，例如 600519 / 茅台 / ETH"
            @keyup.enter="search"
          />
        </label>

        <label class="design-field">
          <select v-model="searchType" class="design-select" aria-label="限定资产类型">
            <option value="">全部类型</option>
            <option v-for="item in typeOptions" :key="String(item.code)" :value="String(item.code)">
              {{ item.name ?? item.code }}
            </option>
          </select>
        </label>

        <div class="search-action">
          <el-button :loading="searching" @click="search">搜索</el-button>
        </div>

        <p class="search-status" :class="searchStatusTone">{{ searchStatus }}</p>

        <div v-if="candidates.length" class="search-results">
          <button
            v-for="item in candidates"
            :key="candidateKey(item)"
            type="button"
            class="candidate-row"
            :class="{ selected: selectedCandidate === candidateKey(item), existing: Boolean(item.assetId) }"
            :disabled="Boolean(item.assetId)"
            @click="selectCandidate(item)"
          >
            <span class="candidate-main">
              <span class="candidate-title">
                <b>{{ item.name || item.symbol }}</b>
                <span class="num">{{ item.symbol }}</span>
              </span>
              <span class="candidate-meta">{{ candidateMeta(item) }}</span>
            </span>
            <span class="candidate-action">
              {{ item.assetId ? '已录入' : selectedCandidate === candidateKey(item) ? '已选择' : '选择' }}
            </span>
          </button>
        </div>

        <div class="search-foot">
          <span>检索到数据后可直接选择；没有匹配数据时再手动补充。</span>
          <el-button v-if="manualAvailable" text size="small" @click="showSupplement">手动补充</el-button>
        </div>
      </section>

      <section v-if="supplementVisible" class="supplement">
        <div class="supplement-head">
          <div>
            <h3>补充标的身份</h3>
            <p>搜索结果可以在这里校正；代码、名称和币种必须完整。</p>
          </div>
          <span v-if="selectedCandidate" class="selected-hint">已带入搜索结果</span>
        </div>

        <div class="form-grid">
          <label class="design-field">
            <span class="field-label">市场代码</span>
            <input v-model="form.marketCode" class="design-input" placeholder="例如 SSE / BINANCE" />
          </label>
          <label class="design-field">
            <span class="field-label">标的代码</span>
            <input v-model="form.symbol" class="design-input" placeholder="例如 600519.SH / ETH" />
          </label>
          <label class="design-field">
            <span class="field-label">显示名称</span>
            <input v-model="form.name" class="design-input" maxlength="128" placeholder="例如 贵州茅台" />
          </label>
          <label class="design-field">
            <span class="field-label">计价币种</span>
            <input v-model="form.currency" class="design-input" maxlength="16" placeholder="例如 CNY / USDT" />
          </label>
        </div>

        <p class="supplement-note">标的身份创建后不可修改。新增结果为零持仓标的；系统启用前已有持仓请在持仓页使用“录入期初持仓”，不要用买入流水补录。</p>
      </section>
    </div>

    <div v-else class="edit-flow">
      <div class="identity-box">
        <span class="identity-symbol num">{{ form.symbol }}</span>
        <span>{{ form.marketCode }}</span>
      </div>

      <div class="form-grid">
        <label class="design-field">
          <span class="field-label">显示名称</span>
          <input v-model="form.name" class="design-input" maxlength="128" placeholder="例如 贵州茅台" />
        </label>
        <label class="design-field">
          <span class="field-label">计价币种</span>
          <input v-model="form.currency" class="design-input" maxlength="16" placeholder="例如 CNY" />
        </label>
        <label v-if="feedStatusEditable" class="design-field form-wide">
          <span class="field-label">估值参与状态</span>
          <el-select v-hover-dismiss v-model="form.feedStatus">
            <el-option value="ACTIVE" label="正常" />
            <el-option value="PAUSED" label="暂时关闭" />
            <el-option value="DISABLED" label="停用" />
          </el-select>
        </label>
      </div>

      <p class="supplement-note">暂时关闭会停止取新价并冻结收益；停用会移出估值与对账范围。两种状态都不删除历史数据。</p>
    </div>

    <template #footer>
      <div class="dialog-footer">
        <el-button @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="!canSave" @click="save">保存</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { assetApi, marketApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, toArray } from '../utils/format';

interface Candidate {
  marketCode?: string;
  symbol?: string;
  name?: string;
  assetType?: string;
  currency?: string;
  unit?: string;
  provider?: string;
  assetId?: number | null;
}

const props = defineProps<{
  modelValue: boolean;
  editId?: number | null;
  initial?: Record<string, any> | null;
  feedStatusEditable: boolean;
}>();
const feedStatusEditable = computed(() => props.feedStatusEditable);
const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void; (e: 'saved'): void }>();

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value)
});

const keyword = ref('');
const searchType = ref('');
const searching = ref(false);
const saving = ref(false);
const errorMessage = ref('');
const searchStatus = ref('输入 1–32 个字符检索标的。');
const searchStatusTone = ref('');
const candidates = ref<Candidate[]>([]);
const selectedCandidate = ref('');
const supplementVisible = ref(false);
const manualAvailable = ref(false);
const typeOptions = ref<Record<string, any>>([]);
const form = reactive({
  marketCode: '',
  symbol: '',
  name: '',
  currency: 'CNY',
  feedStatus: 'ACTIVE'
});

const canSave = computed(() => {
  return Boolean(
    form.marketCode.trim()
    && form.symbol.trim()
    && form.name.trim()
    && form.currency.trim()
  );
});

function initialize(): void {
  errorMessage.value = '';
  candidates.value = [];
  selectedCandidate.value = '';
  supplementVisible.value = false;
  manualAvailable.value = false;
  searchType.value = '';
  keyword.value = '';
  searchStatus.value = '输入 1–32 个字符检索标的。';
  searchStatusTone.value = '';

  const initial = props.initial ?? null;
  form.marketCode = String(initial?.marketCode ?? '');
  form.symbol = String(initial?.symbol ?? '');
  form.name = String(initial?.name ?? '');
  form.currency = String(initial?.currency ?? 'CNY');
  form.feedStatus = String(initial?.feedStatus ?? 'ACTIVE');

  if (!props.editId && initial?.symbol) {
    supplementVisible.value = true;
    searchStatus.value = '已带入目录候选，请确认标的身份后保存。';
  }

  if (!props.editId) void loadTypeOptions();
}

async function loadTypeOptions(): Promise<void> {
  try {
    const result = await assetApi.catalog({ pageNo: 1, pageSize: 1 });
    typeOptions.value = toArray<Record<string, any>>(result.types)
      .filter(item => String(item.code) !== 'CASH');
  } catch {
    typeOptions.value = [];
  }
}

async function search(): Promise<void> {
  const query = keyword.value.trim();
  if (!query) {
    searchStatus.value = '输入 1–32 个字符检索标的。';
    searchStatusTone.value = '';
    return;
  }

  searching.value = true;
  errorMessage.value = '';
  searchStatus.value = '正在检索...';
  searchStatusTone.value = 'loading';
  try {
    const result = await marketApi.search({
      keyword: query,
      type: searchType.value || undefined,
      limit: 20
    });
    candidates.value = toArray<Candidate>(result.candidates);
    if (result.degraded === true) {
      searchStatus.value = '检索暂不可用，可以手动补充标的。';
      searchStatusTone.value = 'warning';
      manualAvailable.value = true;
    } else if (candidates.value.length) {
      searchStatus.value = '找到 ' + candidates.value.length + ' 条候选，选择后可确认或补充字段。';
      searchStatusTone.value = 'success';
      manualAvailable.value = false;
    } else {
      searchStatus.value = '没有匹配数据，可以手动补充标的。';
      searchStatusTone.value = 'warning';
      manualAvailable.value = true;
    }
  } catch (error) {
    candidates.value = [];
    searchStatus.value = '检索失败：' + getErrorMessage(error, '网络异常');
    searchStatusTone.value = 'error';
    manualAvailable.value = true;
  } finally {
    searching.value = false;
  }
}

function candidateKey(item: Candidate): string {
  return String(item.marketCode ?? '') + '/' + String(item.symbol ?? '');
}

function candidateMeta(item: Candidate): string {
  return [
    item.assetType,
    item.marketCode,
    item.currency,
    item.unit,
    item.provider
  ].filter(Boolean).join(' · ');
}

function selectCandidate(item: Candidate): void {
  if (item.assetId) return;
  selectedCandidate.value = candidateKey(item);
  form.marketCode = String(item.marketCode ?? '');
  form.symbol = String(item.symbol ?? '');
  form.name = String(item.name ?? '');
  form.currency = String(item.currency ?? form.currency);
  supplementVisible.value = true;
  searchStatus.value = '已选择 ' + (item.name || item.symbol) + '，请确认补充字段。';
  searchStatusTone.value = 'success';
}

function showSupplement(): void {
  selectedCandidate.value = '';
  supplementVisible.value = true;
}

async function save(): Promise<void> {
  if (!canSave.value) {
    ElMessage.warning('请补全市场代码、标的代码、名称和币种');
    return;
  }
  saving.value = true;
  errorMessage.value = '';
  try {
    if (props.editId) {
      await assetApi.update(props.editId, {
        name: form.name.trim(),
        currency: form.currency.trim().toUpperCase(),
        ...(feedStatusEditable.value ? { feedStatus: form.feedStatus } : {})
      });
      ElMessage.success('资产已保存');
    } else {
      const created = await assetApi.create({
        marketCode: form.marketCode.trim().toUpperCase(),
        symbol: form.symbol.trim(),
        name: form.name.trim(),
        currency: form.currency.trim().toUpperCase()
      });
      ElMessage.success(created.klineBackfillScheduled === true
        ? '资产已录入项目池，K 线回补已提交'
        : '资产已录入项目池');
    }
    emit('saved');
    visible.value = false;
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '保存失败，表单已保留');
  } finally {
    saving.value = false;
  }
}
</script>

<style scoped>
:global(.asset-dialog) {
  border: 1px solid var(--rule-2);
  border-radius: 4px;
  box-shadow: 0 24px 60px rgba(27, 30, 28, 0.2);
}

:global(.asset-dialog .el-dialog__header) {
  margin: 0;
  padding: 12px 22px 8px;
  border-bottom: 1px solid var(--rule);
}

:global(.asset-dialog .el-dialog__body) {
  padding: 14px 22px 16px;
}

:global(.asset-dialog .el-dialog__footer) {
  padding: 7px 22px;
  border-top: 1px solid var(--rule);
  background: var(--sheet);
}

:global(.asset-dialog .el-dialog__headerbtn) {
  top: 14px;
  right: 14px;
}

.dialog-heading h2 {
  margin: 0;
  color: var(--ink);
  font-size: 15px;
  font-weight: 600;
}

.dialog-heading p {
  margin: 4px 0 0;
  color: var(--ink-3);
  font-size: 12px;
}

.create-flow {
  min-width: 0;
}

.search-section {
  display: grid;
  gap: 10px;
}

.design-field {
  display: block;
  min-width: 0;
}

.field-label {
  display: block;
  margin-bottom: 5px;
  color: var(--ink-3);
  font-size: 12px;
}

.design-input,
.design-select {
  width: 100%;
  height: 38px;
  border: 0;
  border-bottom: 1px solid var(--rule-2);
  border-radius: 0;
  background: transparent;
  padding: 7px 1px;
  color: var(--ink);
  font: 14px/1.4 "Cascadia Mono", Consolas, monospace;
  outline: none;
}

.design-input::placeholder {
  color: #aeb2a8;
}

.design-input:focus,
.design-select:focus {
  border-bottom-color: var(--ink);
  box-shadow: 0 1px 0 0 var(--ink);
}

.design-select {
  appearance: none;
  background-image:
    linear-gradient(45deg, transparent 50%, var(--ink-3) 50%),
    linear-gradient(135deg, var(--ink-3) 50%, transparent 50%);
  background-position:
    calc(100% - 9px) 17px,
    calc(100% - 4px) 17px;
  background-repeat: no-repeat;
  background-size: 5px 5px;
  cursor: pointer;
}

.search-action {
  display: flex;
  justify-content: flex-start;
}

.search-status {
  min-height: 22px;
  margin: -2px 0 0;
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.7;
}

.search-status.loading {
  color: var(--ink-2);
}

.search-status.success {
  color: var(--down);
}

.search-status.warning {
  color: var(--in);
}

.search-status.error {
  color: var(--up);
}

.search-results {
  max-height: 236px;
  overflow-y: auto;
  border: 1px solid var(--rule);
  border-radius: 3px;
  background: var(--sheet);
}

.candidate-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  width: 100%;
  border: 0;
  border-bottom: 1px solid var(--rule);
  background: transparent;
  padding: 10px 12px;
  text-align: left;
  cursor: pointer;
}

.candidate-row:last-child {
  border-bottom: 0;
}

.candidate-row:hover,
.candidate-row.selected {
  background: #f1f2ea;
}

.candidate-row.selected {
  box-shadow: inset 2px 0 0 var(--ink);
}

.candidate-row:disabled {
  cursor: default;
  opacity: 0.68;
}

.candidate-row.existing .candidate-action {
  color: var(--ink-3);
}

.candidate-main {
  min-width: 0;
}

.candidate-title {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

.candidate-title b {
  overflow: hidden;
  color: var(--ink);
  font-size: 13px;
  font-weight: 500;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.candidate-title .num {
  flex: none;
  color: var(--ink-3);
  font-size: 11px;
}

.candidate-meta {
  display: block;
  margin-top: 3px;
  overflow: hidden;
  color: var(--ink-3);
  font-size: 11.5px;
  line-height: 1.5;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.candidate-action {
  flex: none;
  color: var(--ink-2);
  font-size: 12px;
}

.search-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-height: 28px;
  color: var(--ink-3);
  font-size: 12px;
}

.supplement {
  margin-top: 18px;
  padding-top: 16px;
  border-top: 1px dashed var(--rule-2);
}

.supplement-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}

.supplement-head h3 {
  margin: 0;
  color: var(--ink);
  font-size: 14px;
}

.supplement-head p {
  margin: 3px 0 0;
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.6;
}

.selected-hint {
  flex: none;
  padding: 1px 6px;
  border: 1px solid var(--down);
  border-radius: 2px;
  color: var(--down);
  font-size: 11px;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px 18px;
}

.form-wide {
  grid-column: 1 / -1;
}

.supplement-note {
  margin: 14px 0 0;
  color: var(--ink-3);
  font-size: 11.5px;
  line-height: 1.7;
}

.edit-flow {
  display: grid;
  gap: 14px;
}

.identity-box {
  display: flex;
  align-items: baseline;
  gap: 9px;
  padding: 9px 11px;
  border: 1px solid var(--rule);
  border-radius: 3px;
  background: #f6f6f0;
  color: var(--ink-3);
  font-size: 12px;
}

.identity-symbol {
  color: var(--ink);
  font-size: 13px;
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

:deep(.el-button) {
  height: 34px;
  border-radius: 3px;
  font-size: 12.5px;
}

:global(.asset-dialog .el-dialog__footer .el-button--primary) {
  border-color: var(--ink);
  background: var(--ink);
  color: #f7f7f2;
}

:global(.asset-dialog .el-dialog__footer .el-button--primary:hover) {
  border-color: #2c302c;
  background: #2c302c;
}

:global(.asset-dialog .el-dialog__footer .el-button--primary.is-disabled) {
  border-color: #aeb2a8;
  background: #aeb2a8;
  color: #f7f7f2;
}

:deep(.el-select) {
  width: 100%;
}

:deep(.el-select__wrapper) {
  min-height: 38px;
  border-radius: 0;
  box-shadow: 0 -1px 0 0 var(--rule-2) inset, 0 1px 0 0 var(--rule-2) inset;
}

@media (max-width: 640px) {
  :global(.asset-dialog .el-dialog__header) {
    padding: 16px 16px 12px;
  }

  :global(.asset-dialog .el-dialog__body) {
    max-height: calc(100vh - 180px);
    padding: 16px;
    overflow-y: auto;
  }

  :global(.asset-dialog .el-dialog__footer) {
    padding: 12px 16px;
  }

  .form-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .design-input::placeholder {
    font-size: 12px;
  }

  .form-wide {
    grid-column: auto;
  }

  .search-foot {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>

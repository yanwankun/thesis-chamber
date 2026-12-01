<template>
  <div class="page">
    <header class="page-header">
      <div>
        <h1>持仓</h1>
        <p>持仓由流水驱动；缺价时保留行并显示 —，不补 0。</p>
      </div>
      <div class="flex">
        <el-button type="primary" @click="openCreate">新增标的</el-button>
        <el-button @click="load">刷新</el-button>
      </div>
    </header>

    <div class="filters card">
      <el-input v-model="filters.keyword" placeholder="代码 / 名称" clearable @keyup.enter="resetAndLoad" />
      <el-select v-hover-dismiss v-model="filters.type" clearable placeholder="资产类型" @change="resetAndLoad">
        <el-option value="STOCK" label="股票" />
        <el-option value="FUND" label="基金" />
        <el-option value="GOLD" label="黄金" />
        <el-option value="CRYPTO" label="数字资产" />
      </el-select>
      <el-select v-hover-dismiss v-model="filters.holding" placeholder="持仓状态" @change="resetAndLoad">
        <el-option value="HOLDING" label="有持仓" />
      </el-select>
      <el-button type="primary" @click="resetAndLoad">查询</el-button>
    </div>

    <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />

    <section class="card">
      <div v-if="loading" v-loading="true" style="height: 220px"></div>
      <template v-else>
        <div class="table-scroll">
          <table class="data">
            <thead>
              <tr>
                <th>标的</th><th>类型</th><th>币种</th><th>数量</th><th>均价</th>
                <th>最新价</th><th>市值 CNY</th><th>浮动盈亏 CNY</th><th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in items" :key="String(item.id)">
                <td>
                  <div><strong>{{ item.symbol }}</strong></div>
                  <div class="small muted">{{ item.name ?? '—' }}</div>
                </td>
                <td>{{ item.type }}</td>
                <td>{{ item.currency }}</td>
                <td class="num">{{ formatQty(item.quantity) }}</td>
                <td class="num">{{ formatMoney(item.avgCost, item.currency) }}</td>
                <td class="num">{{ formatMoney(item.lastPrice, item.currency) }}</td>
                <td class="num">{{ formatMoney(item.marketValueCny) }}</td>
                <td class="num" :class="pnlClass(item.floatingPnlCny)">{{ formatMoney(item.floatingPnlCny) }}</td>
                <td>
                  <el-button text size="small" @click="showDetail(item)">详情</el-button>
                  <el-button text size="small" @click="openEdit(item)">编辑</el-button>
                  <el-button text size="small" @click="goMarket(item)">行情</el-button>
                </td>
              </tr>
              <tr v-if="!items.length"><td colspan="8" class="empty">暂无持仓数据</td></tr>
            </tbody>
          </table>
        </div>
        <Pager :total="Number(result.total ?? 0)" :page-no="filters.pageNo" :page-size="filters.pageSize" @change="changePage" />
      </template>
    </section>

    <el-dialog
      v-model="detailVisible"
      title="持仓详情"
      width="min(760px, calc(100vw - 32px))"
      align-center
      destroy-on-close
      @closed="closeDetail"
    >
      <div v-loading="detailLoading" class="detail-content">
        <el-alert
          v-if="recentEntriesError"
          type="warning"
          show-icon
          :closable="false"
          :title="recentEntriesError"
          class="mb"
        />
        <div v-if="detail">
          <el-descriptions :column="2" border size="small">
            <el-descriptions-item label="单位">{{ detail.unit ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="行情可用">{{ formatBoolean(detail.priceAvailable ?? detail.lastPrice != null) }}</el-descriptions-item>
            <el-descriptions-item label="行情状态">{{ detail.feedStatus ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="价格时间">{{ formatDateTime(detail.priceAt) }}</el-descriptions-item>
            <el-descriptions-item label="已实现盈亏 CNY">{{ formatMoney(detail.realizedPnlCny) }}</el-descriptions-item>
            <el-descriptions-item label="浮动收益率">{{ formatPercent(detail.floatingPnlRate) }}</el-descriptions-item>
          </el-descriptions>
          <h3 class="mt">最近流水</h3>
          <div class="table-scroll">
            <table class="data">
              <thead><tr><th>时间</th><th>类型</th><th>数量</th><th>金额</th></tr></thead>
              <tbody>
                <tr v-for="entry in recentEntries" :key="String(entry.id)" class="pointer" @click="openEntry(entry)">
                  <td>{{ formatDateTime(entry.occurredAt) }}</td>
                  <td>{{ entry.kind }}</td>
                  <td class="num">{{ formatQty(entry.quantity) }}</td>
                  <td class="num">{{ formatMoney(entry.amount, entry.currency) }}</td>
                </tr>
                <tr v-if="!recentEntries.length"><td colspan="4" class="empty">暂无相关流水</td></tr>
              </tbody>
            </table>
          </div>
        </div>
      </div>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <AssetDialog v-model="assetDialog.visible" :edit-id="assetDialog.editId" :initial="assetDialog.initial" :feed-status-editable="false" @saved="load" />
    <EntryDetailDialog v-model="entryDialog.visible" :source="entryDialog.source" :id="entryDialog.id" @refreshed="load" />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import AssetDialog from '../components/AssetDialog.vue';
import EntryDetailDialog from '../components/EntryDetailDialog.vue';
import Pager from '../components/Pager.vue';
import { assetApi, ledgerApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, formatBoolean, formatDateTime, formatMoney, formatPercent, formatQty, toArray, toRecord } from '../utils/format';
import { onLedgerRefreshed } from '../utils/events';

const route = useRoute();
const router = useRouter();
let unsubscribeLedgerRefresh: (() => void) | null = null;
const loading = ref(false);
const errorMessage = ref('');
const result = ref<Record<string, any>>({});
const detail = ref<Record<string, any> | null>(null);
const detailVisible = ref(false);
const detailLoading = ref(false);
const recentEntriesError = ref('');
const recentEntriesResult = ref<Record<string, any>>({});
const assetDialog = reactive<{ visible: boolean; editId: number | null; initial: Record<string, any> | null }>({
  visible: false, editId: null, initial: null
});
const entryDialog = reactive<{ visible: boolean; source: string; id?: number | null }>({
  visible: false, source: 'TRADE', id: null
});
const filters = reactive({
  keyword: '',
  type: '',
  holding: 'HOLDING',
  sort: 'marketValue_desc',
  pageNo: 1,
  pageSize: 20
});

const items = computed(() => toArray<Record<string, any>>(result.value.items));
const recentEntries = computed(() => toArray<Record<string, any>>(recentEntriesResult.value.items));
const summary = computed(() => toRecord(result.value.summary));
const routeAssetId = computed(() => {
  const raw = route.params.assetId ?? route.query.assetId;
  const parsed = Number(raw);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : null;
});

async function load(): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    result.value = await assetApi.list({ ...filters });
  } catch (error) {
    result.value = {};
    errorMessage.value = getErrorMessage(error, '持仓加载失败');
  } finally {
    loading.value = false;
  }
}

function resetAndLoad(): void {
  filters.pageNo = 1;
  void load();
}

function changePage(page: number): void {
  filters.pageNo = page;
  void load();
}

function pnlClass(value: unknown): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed === 0) return '';
  return parsed > 0 ? 'pos' : 'neg';
}

async function showDetail(item: Record<string, any>): Promise<void> {
  await showDetailById(Number(item.id));
}

async function showDetailById(assetId: number): Promise<void> {
  if (!Number.isFinite(assetId) || assetId <= 0) return;
  detail.value = null;
  recentEntriesResult.value = {};
  recentEntriesError.value = '';
  detailVisible.value = true;
  detailLoading.value = true;
  try {
    const [assetResult, entriesResult] = await Promise.allSettled([
      assetApi.detail(assetId),
      ledgerApi.entries({ assetId, limit: 20 })
    ]);
    if (assetResult.status === 'fulfilled') {
      detail.value = assetResult.value;
    } else {
      ElMessage.error(getErrorMessage(assetResult.reason, '详情加载失败'));
      detailVisible.value = false;
    }
    if (entriesResult.status === 'fulfilled') {
      recentEntriesResult.value = entriesResult.value;
    } else {
      recentEntriesError.value = getErrorMessage(entriesResult.reason, '最近流水加载失败');
    }
  } finally {
    detailLoading.value = false;
  }
}

function closeDetail(): void {
  detail.value = null;
  recentEntriesResult.value = {};
  recentEntriesError.value = '';
  if (route.name === 'asset-detail' || route.query.assetId !== undefined) {
    void router.replace({ name: 'assets' });
  }
}

function openEntry(entry: Record<string, any>): void {
  entryDialog.source = String(entry.source ?? 'TRADE');
  entryDialog.id = Number(entry.id);
  entryDialog.visible = true;
}

function openCreate(): void {
  assetDialog.editId = null;
  assetDialog.initial = null;
  assetDialog.visible = true;
}

function openEdit(item: Record<string, any>): void {
  assetDialog.editId = Number(item.id);
  assetDialog.initial = item;
  assetDialog.visible = true;
}

function goMarket(item: Record<string, any>): void {
  void router.push({ path: '/market/' + String(item.id), query: { source: 'assets' } });
}

onMounted(() => {
  unsubscribeLedgerRefresh = onLedgerRefreshed(() => {
    void load();
  });
  void load();
  if (routeAssetId.value) {
    void showDetailById(routeAssetId.value);
  }
});

onBeforeUnmount(() => {
  unsubscribeLedgerRefresh?.();
});

watch(routeAssetId, assetId => {
  if (assetId) {
    void showDetailById(assetId);
  } else if (detailVisible.value) {
    detailVisible.value = false;
  }
});
</script>

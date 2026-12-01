<template>
  <div class="page catalog-page">
    <header class="catalog-header">
      <div>
        <h1>资产目录</h1>
        <p>维护可录入的资产标的清单。数量、均价与盈亏在持仓页；大类与市场字典在管理台基础字典。</p>
      </div>
      <el-button @click="helpVisible = true">支持范围说明</el-button>
    </header>

    <section class="fact-strip" aria-label="资产目录概览">
      <div class="fact">
        <span>资产大类</span>
        <b>{{ typeCount }} 类 / {{ marketCount }} 市场</b>
      </div>
      <div class="fact">
        <span>已录入标的</span>
        <b>{{ usedCount }} 只</b>
      </div>
      <div class="fact">
        <span>其中演示扩展</span>
        <b>{{ previewCount }} 只</b>
      </div>
      <div class="fact">
        <span>可添加候选</span>
        <b>{{ availableCount }} 只</b>
      </div>
      <div class="fact">
        <span>行情源</span>
        <b>{{ providerCount }} 个</b>
      </div>
    </section>

    <section class="filter-panel" aria-label="标的筛选">
      <label class="filter-field search-field">
        <span class="filter-label">搜索标的</span>
        <el-input
          v-model="filters.q"
          clearable
          placeholder="名称或代码，例如 茅台 / 600519 / ETH"
          @input="scheduleSearch"
          @keyup.enter="submitSearch"
        />
      </label>

      <div class="filter-field type-field">
        <span class="filter-label">资产类型</span>
        <div class="type-tabs" role="group" aria-label="按资产类型筛选">
          <button
            type="button"
            :aria-pressed="filters.type === ''"
            @click="setType('')"
          >全部</button>
          <button
            v-for="item in types"
            :key="String(item.code)"
            type="button"
            :aria-pressed="filters.type === String(item.code)"
            @click="setType(String(item.code))"
          >{{ String(item.name ?? item.code) }}</button>
        </div>
      </div>

      <label class="filter-field select-field">
        <span class="filter-label">准入状态</span>
        <el-select v-hover-dismiss v-model="filters.state" @change="resetAndLoad">
          <el-option value="ALL" label="全部状态" />
          <el-option value="IN_USE" label="已录入" />
          <el-option value="AVAILABLE" label="可添加" />
          <el-option value="PREVIEW" label="演示扩展" />
        </el-select>
      </label>

      <label class="filter-field select-field">
        <span class="filter-label">采集状态</span>
        <el-select v-hover-dismiss v-model="filters.feedStatus" @change="resetAndLoad">
          <el-option value="ALL" label="全部采集状态" />
          <el-option value="ACTIVE" label="正常" />
          <el-option value="PAUSED" label="暂时关闭" />
          <el-option value="DISABLED" label="停用" />
        </el-select>
      </label>
    </section>

    <el-alert
      v-if="errorMessage"
      type="error"
      show-icon
      :closable="false"
      :title="errorMessage"
      class="mb"
    />

    <section class="instrument-panel">
      <header class="panel-head">
        <div>
          <h2>标的清单</h2>
          <p>共 {{ Number(result.total ?? 0) }} 条 / 全部 {{ counts.total }} 条 · 已录入在前，候选标的在后</p>
        </div>
        <el-button @click="openManual">新增标的</el-button>
      </header>

      <div v-if="loading" class="loading-box" v-loading="true"></div>

      <template v-else>
        <div class="table-scroll instrument-table">
          <table class="data">
            <thead>
              <tr>
                <th>代码</th>
                <th>资产</th>
                <th>计价币种</th>
                <th>单位</th>
                <th>行情源</th>
                <th>准入状态</th>
                <th>采集状态</th>
                <th class="align-right">当前持仓</th>
                <th class="align-right action-cell">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in items" :key="catalogKey(item)">
                <td class="code-cell num">{{ item.symbol }}</td>
                <td>
                  <div class="asset-cell">
                    <span class="asset-badge" :class="badgeClass(item)">{{ badgeText(item) }}</span>
                    <div class="asset-copy">
                      <div class="cell-title">{{ item.name ?? '—' }}</div>
                      <div class="cell-sub">{{ item.displayType ?? item.assetType ?? '—' }} · {{ marketName(item) }}</div>
                    </div>
                  </div>
                </td>
                <td class="nowrap">{{ item.currency ?? '—' }}</td>
                <td class="nowrap">{{ item.unit ?? '—' }}</td>
                <td>
                  <div class="cell-title">{{ item.provider ?? '—' }}</div>
                  <div class="cell-sub">{{ marketName(item) }}</div>
                </td>
                <td>
                  <span class="status-stamp" :class="stateClass(item.state)">{{ stateText(item.state) }}</span>
                </td>
                <td>
                  <el-tooltip
                    v-if="item.feedStatus"
                    :content="feedHint(item.feedStatus)"
                    placement="top"
                  >
                    <span class="status-stamp" :class="feedClass(item.feedStatus)">{{ feedText(item.feedStatus) }}</span>
                  </el-tooltip>
                  <span v-else class="muted">—</span>
                </td>
                <td class="align-right nowrap">
                  <template v-if="hasPosition(item)">
                    <span class="num">{{ formatPosition(item.quantity) }}</span>
                    <span class="unit-text">{{ item.unit }}</span>
                  </template>
                  <span v-else class="muted">—</span>
                </td>
                <td class="align-right action-cell">
                  <div class="row-actions">
                    <template v-if="item.state === 'IN_USE'">
                      <el-button size="small" @click="goMarket(item)">K线</el-button>
                      <el-button size="small" @click="openDetail(item)">详情</el-button>
                      <el-button size="small" @click="openEdit(item)">修改</el-button>
                    </template>
                    <el-button
                      v-else-if="item.state === 'AVAILABLE'"
                      size="small"
                      type="primary"
                      @click="openAdd(item)"
                    >录入</el-button>
                    <el-button v-else size="small" @click="openPreviewHelp(item)">查看说明</el-button>
                  </div>
                </td>
              </tr>
              <tr v-if="!items.length">
                <td colspan="9" class="empty">
                  没有匹配的标的。清空搜索或放宽类型 / 状态筛选。
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <div class="instrument-cards">
          <article v-for="item in items" :key="catalogKey(item)" class="instrument-card">
            <div class="card-main">
              <span class="asset-badge" :class="badgeClass(item)">{{ badgeText(item) }}</span>
              <div class="asset-copy">
                <div class="card-symbol num">{{ item.symbol }}</div>
                <div class="cell-title">{{ item.name ?? '—' }}</div>
              </div>
              <span class="status-stamp" :class="stateClass(item.state)">{{ stateText(item.state) }}</span>
            </div>
            <div class="card-meta">
              {{ item.displayType ?? item.assetType ?? '—' }} · {{ marketName(item) }} ·
              {{ item.currency ?? '—' }} · {{ item.unit ?? '—' }}
            </div>
            <div class="card-source">
              {{ item.provider ?? '—' }} ·
              {{ hasPosition(item) ? '当前持仓 ' + formatPosition(item.quantity) + ' ' + (item.unit ?? '') : '尚未录入' }}
            </div>
            <div class="card-actions">
              <template v-if="item.state === 'IN_USE'">
                <el-button size="small" @click="goMarket(item)">K线</el-button>
                <el-button size="small" @click="openDetail(item)">详情</el-button>
                <el-button size="small" @click="openEdit(item)">修改</el-button>
              </template>
              <el-button
                v-else-if="item.state === 'AVAILABLE'"
                size="small"
                type="primary"
                @click="openAdd(item)"
              >录入</el-button>
              <el-button v-else size="small" @click="openPreviewHelp(item)">查看说明</el-button>
            </div>
          </article>
          <div v-if="!items.length" class="empty">
            没有匹配的标的。清空搜索或放宽类型 / 状态筛选。
          </div>
        </div>

        <Pager
          :total="Number(result.total ?? 0)"
          :page-no="filters.pageNo"
          :page-size="filters.pageSize"
          @change="changePage"
        />
      </template>

      <footer class="panel-foot">
        「准入状态」= 已录入（持仓页有数量与快照，可看行情）/ 可添加（规则允许但未录入，生产提示「先录入，再查看行情」）/ 演示扩展（V1 类型枚举未覆盖，提示「V1 暂未支持」，模拟 K 线仅在本离线原型）。「采集状态」只对已录入标的生效：正常=取价并算收益；暂时关闭=停止取新价、收益冻结、仍按最后有效价计入估值；停用=停止取价与收益并从估值范围移出，三档都不删历史数据。列表不含价格与涨跌，避免被当成行情接口使用。
      </footer>
    </section>

    <AssetDialog
      v-model="assetDialog.visible"
      :edit-id="assetDialog.editId"
      :initial="assetDialog.initial"
      :feed-status-editable="true"
      @saved="load"
    />

    <el-dialog
      v-model="detailDialog.visible"
      title="标的详情"
      width="min(860px, calc(100vw - 32px))"
      align-center
      destroy-on-close
      @closed="closeDetail"
    >
      <div v-loading="detailDialog.loading" class="detail-content">
        <el-alert
          v-if="detailDialog.error"
          type="warning"
          show-icon
          :closable="false"
          :title="detailDialog.error"
          class="mb"
        />

        <template v-if="detailDialog.item">
          <div class="detail-head">
            <span class="asset-badge" :class="badgeClass(detailDialog.item)">{{ badgeText(detailDialog.item) }}</span>
            <div>
              <div class="detail-title">
                <span class="num">{{ detailDialog.item.symbol ?? '—' }}</span>
                {{ detailDialog.item.name ?? '—' }}
              </div>
              <div class="detail-sub">
                {{ detailDialog.item.displayType ?? detailDialog.item.assetType ?? '—' }} ·
                {{ marketName(detailDialog.item) }}
              </div>
            </div>
            <span class="status-stamp" :class="stateClass(detailDialog.item.state)">
              {{ stateText(detailDialog.item.state) }}
            </span>
          </div>

          <el-descriptions :column="3" border size="small" class="detail-block">
            <el-descriptions-item label="市场 / 交易所">{{ detailDialog.item.marketName ?? detailDialog.item.marketCode ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="市场代码">{{ detailDialog.item.marketCode ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="资产类型">{{ detailDialog.item.displayType ?? detailDialog.item.assetType ?? '—' }}</el-descriptions-item>

            <el-descriptions-item label="计价币种">{{ detailDialog.item.currency ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="单位">{{ detailDialog.item.unit ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="行情源">{{ detailDialog.item.provider ?? '—' }}</el-descriptions-item>

            <el-descriptions-item label="准入状态">{{ stateText(detailDialog.item.state) }}</el-descriptions-item>
            <el-descriptions-item label="采集状态">{{ feedText(detailDialog.item.feedStatus) }}</el-descriptions-item>
            <el-descriptions-item label="当前持仓">
              {{ hasPosition(detailDialog.item)
                ? formatPosition(detailDialog.item.quantity) + ' ' + (detailDialog.item.unit ?? '')
                : '—' }}
            </el-descriptions-item>

            <el-descriptions-item label="均价">{{ detail ? formatMoney(detail.avgCost, detailDialog.item.currency) : '—' }}</el-descriptions-item>
            <el-descriptions-item label="最新价">{{ detail ? formatMoney(detail.lastPrice, detailDialog.item.currency) : '—' }}</el-descriptions-item>
            <el-descriptions-item label="价格时间">{{ detail ? formatDateTime(detail.priceAt) : '—' }}</el-descriptions-item>

            <el-descriptions-item label="市值 CNY">{{ detail ? formatMoney(detail.marketValueCny) : '—' }}</el-descriptions-item>
            <el-descriptions-item label="浮动盈亏 CNY">{{ detail ? formatMoney(detail.floatingPnlCny) : '—' }}</el-descriptions-item>
            <el-descriptions-item label="浮动收益率">{{ detail ? formatPercent(detail.floatingPnlRate) : '—' }}</el-descriptions-item>

            <el-descriptions-item label="已实现盈亏 CNY">{{ detail ? formatMoney(detail.realizedPnlCny) : '—' }}</el-descriptions-item>
            <el-descriptions-item label="行情可用">{{ detail ? formatBoolean(detail.priceAvailable ?? detail.lastPrice != null) : '—' }}</el-descriptions-item>
            <el-descriptions-item label="行情是否过期">{{ detail ? formatBoolean(detail.stale) : '—' }}</el-descriptions-item>

            <el-descriptions-item label="资产状态">{{ detail?.status ?? detailDialog.item.state ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="资产 ID">{{ detailDialog.item.assetId ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="价格精度">{{ detailDialog.item.priceScale ?? '—' }}</el-descriptions-item>
          </el-descriptions>

          <div v-if="detailDialog.item.catalogMiss" class="detail-note">
            目录主数据缺失，当前展示资产表回退值。
          </div>

          <h3 class="detail-section-title">最近流水</h3>
          <div class="table-scroll">
            <table class="data">
              <thead>
                <tr>
                  <th>时间</th>
                  <th>类型</th>
                  <th>数量</th>
                  <th class="align-right">金额</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="entry in recentEntries" :key="String(entry.id)">
                  <td>{{ formatDateTime(entry.occurredAt) }}</td>
                  <td>{{ entry.kind ?? '—' }}</td>
                  <td class="num">{{ formatQty(entry.quantity) }}</td>
                  <td class="num align-right">{{ formatMoney(entry.amount, entry.currency) }}</td>
                </tr>
                <tr v-if="!recentEntries.length">
                  <td colspan="4" class="empty">暂无相关流水</td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </div>
      <template #footer>
        <el-button @click="detailDialog.visible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="helpVisible"
      title="支持范围说明"
      width="min(660px, 92vw)"
      class="support-dialog"
    >
      <p class="dialog-lead">类型、精度与取价口径</p>
      <ul class="support-list">
        <li><b>准入状态</b>：已录入标的可在持仓页查看数量与快照；可添加标的需要先录入，之后才能查看行情；演示扩展仅展示规则，V1 暂不支持。</li>
        <li><b>资产类型</b>：以服务端下发的资产大类与市场字典为准。股票、贵金属、加密货币、场内基金和现金账户的上限与精度不同。</li>
        <li><b>行情源</b>：由市场与 Provider 路由决定；本页只展示身份、币种、单位与采集状态，不返回价格、涨跌或成交量。</li>
        <li><b>采集状态</b>：已录入标的可在「修改」里切换正常 / 暂时关闭 / 停用。暂时关闭停止取新价、收益冻结、仍按最后有效价计入估值；停用则从估值与对账范围移出。三档都不删历史 K 线与收益快照。</li>
      </ul>
      <div class="dialog-note">
        新增类型需要增加 Provider 实现与路由，不改变估值计算逻辑；但新增类型枚举属于数据模型变更，需要同步校验规则、快照唯一键与历史数据兼容性。
      </div>
      <template #footer>
        <el-button type="primary" @click="helpVisible = false">知道了</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import AssetDialog from '../components/AssetDialog.vue';
import Pager from '../components/Pager.vue';
import { assetApi, ledgerApi } from '../api/endpoints';
import {
  errorMessage as getErrorMessage,
  formatBoolean,
  formatDateTime,
  formatMoney,
  formatPercent,
  formatQty,
  toArray,
  toRecord
} from '../utils/format';

interface CatalogItem {
  marketCode?: string;
  marketName?: string;
  symbol?: string;
  name?: string;
  assetType?: string;
  displayType?: string;
  currency?: string;
  unit?: string;
  provider?: string;
  state?: string;
  assetId?: number | null;
  quantity?: string | number | null;
  feedStatus?: string | null;
  priceScale?: number | null;
  catalogMiss?: boolean;
  note?: string | null;
}

interface AssetDetail {
  avgCost?: string | number | null;
  lastPrice?: string | number | null;
  priceAt?: string | null;
  marketValueCny?: string | number | null;
  floatingPnlCny?: string | number | null;
  floatingPnlRate?: string | number | null;
  realizedPnlCny?: string | number | null;
  priceAvailable?: boolean | null;
  stale?: boolean | null;
  status?: string | null;
}

const router = useRouter();
const loading = ref(false);
const helpVisible = ref(false);
const errorMessage = ref('');
const result = ref<Record<string, any>>({});
const assetDialog = reactive<{
  visible: boolean;
  editId: number | null;
  initial: Record<string, any> | null;
}>({
  visible: false,
  editId: null,
  initial: null
});
const filters = reactive({
  q: '',
  type: '',
  state: 'ALL',
  feedStatus: 'ALL',
  pageNo: 1,
  pageSize: 10
});
const detail = ref<AssetDetail | null>(null);
const recentEntriesResult = ref<Record<string, unknown>>({});
let detailRequestId = 0;
const detailDialog = reactive<{
  visible: boolean;
  loading: boolean;
  error: string;
  item: CatalogItem | null;
}>({
  visible: false,
  loading: false,
  error: '',
  item: null
});
let searchTimer: number | undefined;

const items = computed(() => toArray<CatalogItem>(result.value.items));
const recentEntries = computed(() => toArray<Record<string, unknown>>(recentEntriesResult.value.items));
const types = computed(() => toArray<Record<string, any>>(result.value.types));
const counts = computed(() => {
  const raw = toRecord(result.value.counts);
  return {
    inUse: numberValue(raw.inUse),
    available: numberValue(raw.available),
    preview: numberValue(raw.preview),
    total: numberValue(raw.total ?? result.value.total)
  };
});

const typeCount = computed(() => types.value.length);
const marketCount = computed(() => types.value.reduce((total, type) => {
  return total + toArray<Record<string, any>>(type.markets).length;
}, 0));
const usedCount = computed(() => counts.value.inUse + counts.value.preview);
const availableCount = computed(() => counts.value.available);
const previewCount = computed(() => counts.value.preview);
const providerCount = computed(() => {
  const providers = new Set<string>();
  for (const type of types.value) {
    for (const market of toArray<Record<string, any>>(type.markets)) {
      if (market.provider) providers.add(String(market.provider));
    }
  }
  for (const item of items.value) {
    if (item.provider) providers.add(String(item.provider));
  }
  return providers.size;
});

async function load(): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    result.value = await assetApi.catalog({ ...filters });
  } catch (error) {
    result.value = {};
    errorMessage.value = getErrorMessage(error, '资产目录加载失败');
  } finally {
    loading.value = false;
  }
}

function resetAndLoad(): void {
  filters.pageNo = 1;
  void load();
}

function submitSearch(): void {
  if (searchTimer !== undefined) window.clearTimeout(searchTimer);
  resetAndLoad();
}

function scheduleSearch(): void {
  if (searchTimer !== undefined) window.clearTimeout(searchTimer);
  searchTimer = window.setTimeout(resetAndLoad, 250);
}

function setType(type: string): void {
  if (filters.type === type) return;
  filters.type = type;
  resetAndLoad();
}

function changePage(page: number): void {
  filters.pageNo = page;
  void load();
}

function catalogKey(item: CatalogItem): string {
  return String(item.marketCode ?? '') + '/' + String(item.symbol ?? '') + '/' + String(item.assetId ?? 'candidate');
}

function stateText(value: unknown): string {
  return ({
    IN_USE: '已录入',
    AVAILABLE: '可添加',
    PREVIEW: '演示扩展'
  } as Record<string, string>)[String(value)] ?? String(value ?? '—');
}

function stateClass(value: unknown): string {
  return ({
    IN_USE: 'state-used',
    AVAILABLE: 'state-new',
    PREVIEW: 'state-preview'
  } as Record<string, string>)[String(value)] ?? '';
}

function feedText(value: unknown): string {
  return ({
    ACTIVE: '正常',
    PAUSED: '暂时关闭',
    DISABLED: '停用'
  } as Record<string, string>)[String(value)] ?? String(value ?? '—');
}

function feedClass(value: unknown): string {
  return ({
    ACTIVE: 'feed-active',
    PAUSED: 'feed-paused',
    DISABLED: 'feed-disabled'
  } as Record<string, string>)[String(value)] ?? '';
}

function feedHint(value: unknown): string {
  return ({
    ACTIVE: '取价并计算收益',
    PAUSED: '停止取新价，收益冻结，仍按最后有效价计入估值',
    DISABLED: '停止取价与收益，从估值与对账范围移出；历史数据保留'
  } as Record<string, string>)[String(value)] ?? '';
}

function badgeText(item: CatalogItem): string {
  const type = String(item.assetType ?? '').toUpperCase();
  if (type === 'GOLD') return '金';
  if (type === 'CRYPTO') return '币';
  if (type === 'FUND') return '基';
  if (type === 'CASH') return '现';
  return '股';
}

function badgeClass(item: CatalogItem): string {
  const type = String(item.assetType ?? '').toLowerCase();
  return 'badge-' + (['gold', 'crypto', 'fund', 'cash'].includes(type) ? type : 'stock');
}

function marketName(item: CatalogItem): string {
  return String(item.marketName ?? item.marketCode ?? '—');
}

function hasPosition(item: CatalogItem): boolean {
  return item.quantity !== null && item.quantity !== undefined && item.quantity !== '';
}

function formatPosition(value: unknown): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) return '—';
  return parsed.toLocaleString('zh-CN', { maximumFractionDigits: 6 });
}

function numberValue(value: unknown): number {
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : 0;
}

function resetDialog(): void {
  assetDialog.editId = null;
  assetDialog.initial = null;
}

function openManual(): void {
  resetDialog();
  assetDialog.visible = true;
}

function openAdd(item: CatalogItem): void {
  resetDialog();
  assetDialog.initial = { ...item };
  assetDialog.visible = true;
}

function openEdit(item: CatalogItem): void {
  const assetId = Number(item.assetId);
  if (!Number.isFinite(assetId) || assetId <= 0) return;
  assetDialog.editId = assetId;
  assetDialog.initial = { ...item };
  assetDialog.visible = true;
}

async function openDetail(item: CatalogItem): Promise<void> {
  const assetId = Number(item.assetId);
  if (!Number.isFinite(assetId) || assetId <= 0) return;

  const requestId = ++detailRequestId;
  detailDialog.item = { ...item };
  detailDialog.error = '';
  detail.value = null;
  recentEntriesResult.value = {};
  detailDialog.visible = true;
  detailDialog.loading = true;

  try {
    const [assetResult, entriesResult] = await Promise.allSettled([
      assetApi.detail(assetId),
      ledgerApi.entries({ assetId, limit: 20 })
    ]);

    if (requestId !== detailRequestId) return;

    if (assetResult.status === 'fulfilled') {
      detail.value = assetResult.value as AssetDetail;
    } else {
      detailDialog.error = getErrorMessage(assetResult.reason, '详情数据加载失败，已展示目录行信息');
    }

    if (entriesResult.status === 'fulfilled') {
      recentEntriesResult.value = entriesResult.value;
    } else if (!detailDialog.error) {
      detailDialog.error = getErrorMessage(entriesResult.reason, '最近流水加载失败');
    }
  } finally {
    if (requestId === detailRequestId) {
      detailDialog.loading = false;
    }
  }
}

function closeDetail(): void {
  detailRequestId += 1;
  detailDialog.item = null;
  detailDialog.error = '';
  detailDialog.loading = false;
  detail.value = null;
  recentEntriesResult.value = {};
}

async function goMarket(item: CatalogItem): Promise<void> {
  const assetId = Number(item.assetId);
  if (!Number.isFinite(assetId) || assetId <= 0) return;
  await router.push({ path: '/market/' + assetId, query: { source: 'catalog' } });
}

function openPreviewHelp(_item: CatalogItem): void {
  helpVisible.value = true;
}

onMounted(() => {
  void load();
});

onBeforeUnmount(() => {
  if (searchTimer !== undefined) window.clearTimeout(searchTimer);
});
</script>

<style scoped>
.detail-content {
  min-height: 180px;
}

.detail-head {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 14px;
}

.detail-head > div {
  flex: 1;
  min-width: 0;
}

.detail-title {
  color: var(--ink);
  font-size: 15px;
  font-weight: 600;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.detail-title .num {
  margin-right: 6px;
}

.detail-sub {
  margin-top: 2px;
  color: var(--ink-3);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.detail-block {
  margin-bottom: 10px;
}

.detail-note {
  margin-top: 8px;
  padding: 8px 10px;
  border: 1px solid var(--rule-2);
  border-radius: 3px;
  background: #f7f7f1;
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.detail-section-title {
  margin: 18px 0 8px;
  color: var(--ink);
  font-size: 13.5px;
}

.catalog-page {
  max-width: none;
  padding: 18px 22px 64px;
}

.catalog-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}

.catalog-header h1 {
  font-size: 19px;
  letter-spacing: 0.02em;
}

.catalog-header p {
  margin: 4px 0 0;
  color: var(--ink-3);
  font-size: 12.5px;
  overflow-wrap: anywhere;
}

.fact-strip {
  display: flex;
  flex-wrap: wrap;
  background: #f7f7f1;
  border-top: 1px solid var(--rule-2);
  border-bottom: 1px solid var(--rule);
}

.fact {
  display: flex;
  align-items: baseline;
  gap: 7px;
  padding: 8px 15px;
  color: var(--ink-3);
  font-size: 12px;
}

.fact + .fact {
  border-left: 1px solid var(--rule);
}

.fact b {
  color: var(--ink);
  font: 600 12.5px "Cascadia Mono", Consolas, monospace;
  font-variant-numeric: tabular-nums;
}

.filter-panel {
  display: flex;
  align-items: flex-end;
  gap: 12px;
  margin-top: 18px;
  padding: 0 0 12px;
}

.filter-field {
  display: block;
  min-width: 0;
}

.filter-label {
  display: block;
  margin-bottom: 5px;
  color: var(--ink-3);
  font-size: 11.5px;
  white-space: nowrap;
}

.search-field {
  flex: 1 1 300px;
  max-width: 430px;
}

.type-field {
  flex: 1 1 480px;
}

.select-field {
  flex: 0 0 160px;
}

.type-tabs {
  display: flex;
  max-width: 100%;
  overflow-x: auto;
  border: 1px solid var(--rule-2);
  border-radius: 3px;
  background: var(--sheet);
  scrollbar-width: thin;
}

.type-tabs button {
  flex: none;
  min-height: 30px;
  padding: 0 11px;
  border: 0;
  border-right: 1px solid var(--rule);
  background: transparent;
  color: var(--ink-2);
  font-family: inherit;
  font-size: 12px;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
}

.type-tabs button:last-child {
  border-right: 0;
}

.type-tabs button:hover {
  background: #f1f2ea;
  color: var(--ink);
}

.type-tabs button[aria-pressed="true"] {
  background: var(--ink);
  color: #f7f7f2;
}

.instrument-panel {
  margin-top: 2px;
  border: 1px solid var(--rule);
  border-radius: 4px;
  background: var(--sheet);
  overflow: hidden;
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 14px;
  padding: 15px 18px 12px;
}

.panel-head h2 {
  font-size: 14px;
  letter-spacing: 0.02em;
}

.panel-head p {
  margin: 3px 0 0;
  color: var(--ink-3);
  font-size: 12px;
}

.instrument-table {
  padding: 0 18px;
}

.instrument-table table {
  min-width: 1040px;
}

.instrument-table th {
  padding: 8px 12px;
  font-size: 12px;
}

.instrument-table td {
  height: 58px;
  padding: 8px 12px;
  font-size: 13px;
}

.instrument-table tbody tr:hover {
  background: #f4f5ee;
}

.code-cell {
  color: var(--ink-2);
  white-space: nowrap;
}

.asset-cell {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 210px;
}

.asset-copy {
  min-width: 0;
}

.cell-title {
  overflow: hidden;
  color: var(--ink);
  font-size: 13px;
  line-height: 1.4;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cell-sub {
  overflow: hidden;
  color: var(--ink-3);
  font: 11px/1.5 "Cascadia Mono", Consolas, monospace;
  letter-spacing: 0.01em;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.asset-badge {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border: 1px solid transparent;
  border-radius: 7px;
  font-size: 13px;
  font-weight: 500;
}

.badge-stock {
  border-color: #f7c1c1;
  background: #fcebeb;
  color: #a32d2d;
}

.badge-fund {
  border-color: #fac775;
  background: #faeeda;
  color: #854f0b;
}

.badge-gold {
  border-color: #d3c18a;
  background: #f1efe8;
  color: #7a5c00;
}

.badge-crypto {
  border-color: #cecbf6;
  background: #eeedfe;
  color: #534ab7;
}

.badge-cash {
  border-color: #9fe1cb;
  background: #e1f5ee;
  color: #0f6e56;
}

.status-stamp {
  display: inline-flex;
  align-items: center;
  padding: 0 5px;
  border: 1px solid currentColor;
  border-radius: 2px;
  font: 11px/1.55 "Cascadia Mono", Consolas, monospace;
  letter-spacing: 0.05em;
  white-space: nowrap;
}

.state-used,
.feed-active {
  color: var(--ink-2);
}

.state-new {
  border-style: dashed;
  color: var(--down);
}

.state-preview,
.feed-paused {
  border-style: dashed;
  color: var(--in);
}

.feed-disabled {
  border-style: dashed;
  color: var(--ink-3);
}

.align-right {
  text-align: right;
}

.action-cell {
  min-width: 190px;
}

.row-actions {
  display: inline-flex;
  justify-content: flex-end;
  gap: 4px;
  white-space: nowrap;
}

.row-actions :deep(.el-button + .el-button),
.card-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.unit-text {
  margin-left: 4px;
  color: var(--ink-3);
  font-size: 11px;
}

.loading-box {
  height: 360px;
}

.panel-foot {
  margin-top: 12px;
  padding: 10px 18px;
  border-top: 1px solid var(--rule);
  color: var(--ink-3);
  font-size: 11.5px;
  line-height: 1.7;
}

.instrument-cards {
  display: none;
}

.dialog-lead {
  margin: 0 0 10px;
  color: var(--ink-2);
  font-size: 13px;
}

.support-list {
  margin: 0;
  padding-left: 18px;
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.85;
}

.support-list li + li {
  margin-top: 5px;
}

.support-list b {
  color: var(--ink);
}

.dialog-note {
  margin-top: 14px;
  padding: 9px 12px;
  border: 1px dashed var(--rule-2);
  border-radius: 3px;
  background: #f6f6f0;
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.7;
}

:deep(.el-input__wrapper),
:deep(.el-select__wrapper) {
  min-height: 30px;
  border-radius: 3px;
  box-shadow: 0 0 0 1px var(--rule-2) inset;
}

:deep(.el-input__wrapper.is-focus),
:deep(.el-select__wrapper.is-focused) {
  box-shadow: 0 0 0 1px var(--ink) inset;
}

:deep(.el-input__inner),
:deep(.el-select__selected-item) {
  font-size: 12px;
}

.instrument-panel :deep(.el-button),
.catalog-header :deep(.el-button) {
  height: 30px;
  border-radius: 3px;
  font-size: 12px;
}

.instrument-panel :deep(.pager) {
  margin-top: 0;
  padding: 10px 18px;
}

@media (max-width: 1120px) {
  .filter-panel {
    flex-wrap: wrap;
  }

  .search-field {
    max-width: none;
  }

  .type-field {
    flex: 1 1 100%;
    order: 3;
  }

  .select-field {
    flex: 1 1 180px;
  }
}

@media (max-width: 760px) {
  .catalog-page {
    padding: 14px 12px 48px;
  }

  .catalog-header {
    align-items: flex-start;
    flex-direction: column;
  }

  .fact-strip {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .fact {
    align-items: flex-start;
    flex-direction: column;
    gap: 2px;
    min-width: 0;
    padding: 7px 10px;
    white-space: normal;
  }

  .fact + .fact {
    border-left: 0;
  }

  .fact:nth-child(even) {
    border-left: 1px solid var(--rule);
  }

  .fact:nth-child(n + 3) {
    border-top: 1px solid var(--rule);
  }

  .fact:last-child:nth-child(odd) {
    grid-column: 1 / -1;
  }

  .filter-panel {
    gap: 9px;
  }

  .search-field,
  .type-field,
  .select-field {
    flex: 1 1 100%;
  }

  .type-field {
    order: 0;
  }

  .type-tabs {
    width: 100%;
    overflow-x: auto;
  }

  .instrument-table {
    display: none;
  }

  .instrument-cards {
    display: block;
    border-top: 1px solid var(--rule);
  }

  .instrument-card {
    padding: 12px;
    border-bottom: 1px solid var(--rule);
  }

  .instrument-card:last-child {
    border-bottom: 0;
  }

  .card-main {
    display: flex;
    align-items: center;
    gap: 9px;
    min-width: 0;
  }

  .card-main .status-stamp {
    margin-left: auto;
  }

  .card-symbol {
    color: var(--ink-3);
    font-size: 11px;
  }

  .card-meta,
  .card-source {
    margin-top: 6px;
    color: var(--ink-3);
    font-size: 12px;
    line-height: 1.6;
  }

  .card-source {
    color: var(--ink-2);
  }

  .card-actions {
    display: flex;
    gap: 6px;
    margin-top: 10px;
  }

  .panel-foot {
    font-size: 11px;
  }

  .instrument-panel :deep(.pager) {
    flex-wrap: wrap;
    gap: 8px;
  }
}
</style>


















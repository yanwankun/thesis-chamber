<template>
  <div class="page catalog-page">
    <header class="catalog-header">
      <div>
        <h1>资产目录</h1>
        <p>系统已支持标的目录。数量、均价与盈亏在持仓页；大类与市场字典在管理台基础字典。</p>
      </div>
      <el-button @click="helpVisible = true">支持范围说明</el-button>
    </header>

    <section class="fact-strip" aria-label="资产目录概览">
      <div class="fact">
        <span>资产大类</span>
        <b>{{ typeCount }} 类 / {{ marketCount }} 市场</b>
      </div>
      <div class="fact">
        <span>已登记标的</span>
        <b>{{ usedCount }} 只</b>
      </div>
      <div class="fact">
        <span>其中演示扩展</span>
        <b>{{ previewCount }} 只</b>
      </div>
      <div class="fact">
        <span>可用候选</span>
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
            v-for="item in visibleTypes"
            :key="String(item.code)"
            type="button"
            :aria-pressed="filters.type === String(item.code)"
            @click="setType(String(item.code))"
          >{{ String(item.name ?? item.code) }}</button>
          <button
            type="button"
            :aria-pressed="filters.type === ''"
            @click="setType('')"
          >全部</button>
        </div>
      </div>

      <label class="filter-field select-field session-field">
        <span class="filter-label">交易时段</span>
        <el-select v-hover-dismiss v-model="filters.sessionStatus" @change="resetAndLoad">
          <el-option value="ALL" label="全部时段" />
          <el-option value="OPEN" label="交易中" />
          <el-option value="CLOSED" label="休市" />
        </el-select>
      </label>

      <label class="filter-field select-field">
        <span class="filter-label">登记状态</span>
        <el-select v-hover-dismiss v-model="filters.state" @change="resetAndLoad">
          <el-option value="ALL" label="全部状态" />
          <el-option value="IN_USE" label="已登记" />
          <el-option value="AVAILABLE" label="可用" />
          <el-option value="PREVIEW" label="演示扩展" />
        </el-select>
      </label>

      <label class="filter-field select-field">
        <span class="filter-label">估值参与状态</span>
        <el-select v-hover-dismiss v-model="filters.feedStatus" @change="resetAndLoad">
          <el-option value="ALL" label="全部参与状态" />
          <el-option value="ACTIVE" label="正常计入" />
          <el-option value="PAUSED" label="暂停估值" />
          <el-option value="DISABLED" label="移出估值" />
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
          <p>共 {{ Number(result.total ?? 0) }} 条 / 全部 {{ counts.total }} 条 · 交易中优先；可在交易中、休市各自分组内长按拖动调整顺序（保存到数据库）</p>
        </div>
        <el-button @click="openManual">新增标的</el-button>
      </header>

      <div v-if="loading" class="loading-box" v-loading="true"></div>

      <template v-else>
        <div ref="tableListEl" class="table-scroll instrument-table" :class="{ dragging }">
          <table class="data">
            <thead>
              <tr>
                <th>代码</th>
                <th>资产</th>
                <th>计价币种</th>
                <th class="align-right">最新价</th>
                <th class="align-right">涨跌幅</th>
                <th>登记状态</th>
                <th>估值参与状态</th>
                <th class="align-right">当前持仓</th>
                <th class="action-cell">操作</th>
              </tr>
            </thead>
            <TransitionGroup tag="tbody" name="catalog-move">
              <tr
                v-for="(item, index) in displayItems"
                :key="catalogKey(item)"
                data-catalog-row
                :class="rowClass(index)"
                @pointerdown="onRowPointerDown($event, index, 'table')"
                @contextmenu.prevent
              >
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
                <td class="align-right nowrap" :title="priceTitle(item)">
                  <span
                    v-if="item.lastPrice != null"
                    class="num"
                    :class="item.sessionOpen ? 'price-open' : 'price-closed'"
                  >{{ formatMoney(item.lastPrice, item.currency) }}</span>
                  <span
                    v-if="item.lastPrice != null"
                    class="session-tag"
                    :class="priceClass(item)"
                  >{{ sessionText(item) }}</span>
                  <span v-else class="muted">—</span>
                </td>
                <td class="align-right nowrap" :title="changeTitle(item)">
                  <span
                    v-if="item.priceChangeRate != null"
                    class="num"
                    :class="changeClass(item.priceChangeRate)"
                  >{{ changeText(item.priceChangeRate) }}</span>
                  <span v-else class="muted">—</span>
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
                <td class="action-cell">
                  <div class="row-actions">
                    <el-button size="small" @click="openFavorite(item)">收藏</el-button>
                    <template v-if="item.state === 'IN_USE' || item.state === 'AVAILABLE'">
                      <el-button size="small" @click="goMarket(item)">K线</el-button>
                      <el-button size="small" @click="openDetail(item)">详情</el-button>
                      <el-button
                        v-if="item.state === 'IN_USE'"
                        size="small"
                        @click="openEdit(item)"
                      >修改</el-button>
                    </template>
                    <el-button v-else size="small" @click="openPreviewHelp(item)">查看说明</el-button>
                  </div>
                </td>
              </tr>
              <tr v-if="!items.length" key="empty">
                <td colspan="9" class="empty">
                  没有匹配的标的。清空搜索或放宽类型 / 状态筛选。
                </td>
              </tr>
            </TransitionGroup>
          </table>
        </div>

        <div
          ref="cardListEl"
          class="instrument-cards"
          :class="{ dragging }"
        >
          <TransitionGroup name="catalog-move">
            <article
              v-for="(item, index) in displayItems"
              :key="catalogKey(item)"
              class="instrument-card"
              data-catalog-row
              :class="rowClass(index)"
              @pointerdown="onRowPointerDown($event, index, 'cards')"
              @contextmenu.prevent
            >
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
            <div class="card-source" :title="priceTitle(item)">
              {{ item.provider ?? '—' }} · 最新价
              <span
                v-if="item.lastPrice != null"
                class="num"
                :class="item.sessionOpen ? 'price-open' : 'price-closed'"
              >{{ formatMoney(item.lastPrice, item.currency) }}</span>
              <span
                v-if="item.lastPrice != null"
                class="session-tag"
                :class="priceClass(item)"
              >{{ sessionText(item) }}</span>
              <span v-else>—</span>
              · 涨跌幅
              <span
                v-if="item.priceChangeRate != null"
                class="num"
                :class="changeClass(item.priceChangeRate)"
              >{{ changeText(item.priceChangeRate) }}</span>
              <span v-else>—</span>
              ·
              {{ hasPosition(item) ? '当前持仓 ' + formatPosition(item.quantity) + ' ' + (item.unit ?? '') : '尚未登记' }}
            </div>
            <div class="card-actions">
              <el-button size="small" @click="openFavorite(item)">收藏</el-button>
              <template v-if="item.state === 'IN_USE' || item.state === 'AVAILABLE'">
                <el-button size="small" @click="goMarket(item)">K线</el-button>
                <el-button size="small" @click="openDetail(item)">详情</el-button>
                <el-button
                  v-if="item.state === 'IN_USE'"
                  size="small"
                  @click="openEdit(item)"
                >修改</el-button>
              </template>
              <el-button v-else size="small" @click="openPreviewHelp(item)">查看说明</el-button>
            </div>
            </article>
          </TransitionGroup>
          <div v-if="!items.length" class="empty">
            没有匹配的标的。清空搜索或放宽类型 / 状态筛选。
          </div>
        </div>

        <Pager
          :total="Number(result.total ?? 0)"
          :page-no="filters.pageNo"
          :page-size="filters.pageSize"
          :page-sizes="[10, 20, 50, 100]"
          @change="changePage"
          @size-change="changePageSize"
        />
      </template>

      <footer class="panel-foot">
        「登记状态」= 已登记（已在项目池，可记账并维护估值参与状态）/ 可用（系统已配置，可直接看 K 线和详情）/ 演示扩展（V1 类型枚举未覆盖，提示「V1 暂未支持」，模拟 K 线仅在本离线原型）。「估值参与状态」只对已登记标的生效：正常计入=取价并算收益；暂停估值=不取新价、收益冻结、仍按最后有效价计入估值；移出估值=不再计入估值与对账，三档都不删历史数据。列表展示最近有效价，但不含涨跌，避免被当成行情接口使用。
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

            <el-descriptions-item label="登记状态">{{ stateText(detailDialog.item.state) }}</el-descriptions-item>
            <el-descriptions-item label="估值参与状态">{{ feedText(detailDialog.item.feedStatus) }}</el-descriptions-item>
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
        <li><b>登记状态</b>：已登记标的可在持仓页查看数量与快照；可用标的可直接看 K 线和详情；记账或期初持仓时会自动登记；演示扩展仅展示规则，V1 暂不支持。</li>
        <li><b>资产类型</b>：以服务端下发的资产大类与市场字典为准。股票、贵金属、加密货币、场内基金和现金账户的上限与精度不同。</li>
        <li><b>行情源</b>：由市场与 Provider 路由决定；本页只展示身份、币种、单位与估值参与状态，不返回价格、涨跌或成交量。</li>
        <li><b>估值参与状态</b>：已登记标的可在「修改」里切换正常计入 / 暂停估值 / 移出估值。暂停估值不取新价、收益冻结、仍按最后有效价计入估值；移出估值则不再参与估值与对账。三档都不删历史 K 线与收益快照。</li>
      </ul>
      <div class="dialog-note">
        新增类型需要增加 Provider 实现与路由，不改变估值计算逻辑；但新增类型枚举属于数据模型变更，需要同步校验规则、快照唯一键与历史数据兼容性。
      </div>
      <template #footer>
        <el-button type="primary" @click="helpVisible = false">知道了</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="favoriteDialog.visible"
      title="加入收藏"
      width="380px"
      @closed="favoriteDialog.item = null"
    >
      <p v-if="favoriteDialog.item" class="favorite-target">
        {{ favoriteItemLabel(favoriteDialog.item) }}
      </p>
      <el-select
        v-model="favoriteDialog.groupId"
        placeholder="选择收藏分组"
        class="favorite-group-select"
        filterable
      >
        <el-option
          v-for="group in favoriteGroups"
          :key="String(group.id)"
          :label="group.name"
          :value="Number(group.id)"
        />
      </el-select>
      <template #footer>
        <el-button @click="favoriteDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="favoriteDialog.submitting" @click="confirmFavorite">加入</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import type { ComponentPublicInstance } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import { ApiError } from '../api/client';
import AssetDialog from '../components/AssetDialog.vue';
import Pager from '../components/Pager.vue';
import { assetApi, ledgerApi, personalApi } from '../api/endpoints';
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
  lastPrice?: string | null;
  priceAt?: string | null;
  priceStale?: boolean | null;
  sessionOpen?: boolean | null;
  prevClose?: string | null;
  prevCloseAt?: string | null;
  priceChangeRate?: string | null;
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
  sessionStatus: 'ALL',
  pageNo: 1,
  pageSize: 10
});
const favoriteGroupsResult = ref<Record<string, any>>({});
const favoriteDialog = reactive<{
  visible: boolean;
  submitting: boolean;
  groupId: number | null;
  item: CatalogItem | null;
}>({
  visible: false,
  submitting: false,
  groupId: null,
  item: null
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

/** 长按拖动保存用户级目录顺序；服务端在分页前排序。 */
const CATALOG_ORDER_VERSION = 1;
const DRAG_HOLD_MS = 300;
const DRAG_MOVE_TOLERANCE = 6;
type DragSource = 'table' | 'cards';
const dragging = ref(false);
const dragIndex = ref(-1);
const dragOverIndex = ref(-1);
const dragOverSide = ref<'up' | 'down' | null>(null);
const dragItems = ref<CatalogItem[]>([]);
const orderRanks = ref<Map<string, number>>(new Map());
const catalogOrderKeys = ref<string[]>([]);
const tableListEl = ref<ComponentPublicInstance | HTMLElement | null>(null);
const cardListEl = ref<ComponentPublicInstance | HTMLElement | null>(null);
let holdTimer: number | null = null;
let pressStart: { x: number; y: number } | null = null;
let pressIndex = -1;
let pressSource: DragSource = 'table';

const items = computed(() => toArray<CatalogItem>(result.value.items));
const orderedItems = computed(() => {
  const ranks = orderRanks.value;
  return items.value.map((item, index) => ({ item, index }))
    .sort((left, right) => {
      const leftSessionRank = left.item.sessionOpen === true ? 0 : 1;
      const rightSessionRank = right.item.sessionOpen === true ? 0 : 1;
      if (leftSessionRank !== rightSessionRank) return leftSessionRank - rightSessionRank;
      const leftRank = ranks.get(catalogOrderKey(left.item)) ?? Number.MAX_SAFE_INTEGER;
      const rightRank = ranks.get(catalogOrderKey(right.item)) ?? Number.MAX_SAFE_INTEGER;
      if (leftRank !== rightRank) return leftRank - rightRank;
      return left.index - right.index;
    })
    .map(entry => entry.item);
});
const displayItems = computed(() => (dragging.value ? dragItems.value : orderedItems.value));
const favoriteGroups = computed(() => toArray<Record<string, any>>(favoriteGroupsResult.value.items));
const recentEntries = computed(() => toArray<Record<string, unknown>>(recentEntriesResult.value.items));
const types = computed(() => toArray<Record<string, any>>(result.value.types));
// 资产目录只维护可估值标的；现金账户在「现金」页维护。
const visibleTypes = computed(() => types.value.filter((type) => String(type.code) !== 'CASH'));
const counts = computed(() => {
  const raw = toRecord(result.value.counts);
  return {
    inUse: numberValue(raw.inUse),
    available: numberValue(raw.available),
    preview: numberValue(raw.preview),
    total: numberValue(raw.total ?? result.value.total)
  };
});

const typeCount = computed(() => visibleTypes.value.length);
const marketCount = computed(() => visibleTypes.value.reduce((total, type) => {
  return total + toArray<Record<string, any>>(type.markets).length;
}, 0));
const usedCount = computed(() => counts.value.inUse + counts.value.preview);
const availableCount = computed(() => counts.value.available);
const previewCount = computed(() => counts.value.preview);
const providerCount = computed(() => {
  const providers = new Set<string>();
  for (const type of visibleTypes.value) {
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
    applyCatalogOrder(toArray<string>(result.value.orderKeys));

    const legacyKeys = readLegacyCatalogOrder();
    if (!catalogOrderKeys.value.length && legacyKeys.length) {
      const saved = await assetApi.saveCatalogOrder({
        items: legacyKeys.map(key => {
          const [marketCode, symbol] = key.split('/');
          return { marketCode, symbol };
        })
      });
      applyCatalogOrder(toArray<string>(saved.orderKeys));
      window.localStorage.removeItem(legacyCatalogStorageKey());
      result.value = await assetApi.catalog({ ...filters });
    }
    void refreshLivePrices();
  } catch (error) {
    result.value = {};
    errorMessage.value = getErrorMessage(error, '资产目录加载失败');
  } finally {
    loading.value = false;
    if (sessionReloadPending) {
      sessionReloadPending = false;
      resetAndLoad();
    }
  }
}

let livePriceRequestId = 0;
let livePriceTimer: number | undefined;
let sessionReloadPending = false;

/** 列表先渲染本地价，再异步批量拉实时价；失败保留当前值，不阻塞列表。 */
async function refreshLivePrices(): Promise<void> {
  const refs = items.value.map(item => ({
    marketCode: String(item.marketCode ?? ''),
    assetType: String(item.assetType ?? ''),
    symbol: String(item.symbol ?? ''),
    currency: String(item.currency ?? '')
  })).filter(ref => ref.marketCode && ref.symbol);
  if (!refs.length) return;
  const requestId = ++livePriceRequestId;
  try {
    const updates = toArray<Record<string, any>>(await assetApi.livePrices({ assets: refs }));
    if (requestId !== livePriceRequestId) return;
    const previousSession = new Map(items.value.map(item => [livePriceKey(item), item.sessionOpen]));
    const byKey = new Map(updates.map(row => [livePriceKey(row), row]));
    const sessionChanged = updates.some(row => {
      const previous = previousSession.get(livePriceKey(row));
      return typeof row.sessionOpen === 'boolean' && previous !== row.sessionOpen;
    });
    result.value = {
      ...result.value,
      items: items.value.map(item => {
        const row = byKey.get(livePriceKey(item));
        if (!row) return item;
        return {
          ...item,
          lastPrice: row.lastPrice ?? item.lastPrice,
          priceAt: row.priceAt ?? item.priceAt,
          priceStale: row.priceStale ?? item.priceStale,
          sessionOpen: row.sessionOpen ?? item.sessionOpen,
          prevClose: row.prevClose ?? item.prevClose,
          prevCloseAt: row.prevCloseAt ?? item.prevCloseAt,
          priceChangeRate: row.priceChangeRate ?? item.priceChangeRate
        };
      })
    };
    if (sessionChanged) {
      if (loading.value) sessionReloadPending = true;
      else resetAndLoad();
    }
  } catch {
    // 实时价刷新失败不影响目录展示。
  }
}

function livePriceKey(item: Record<string, any>): string {
  return [item.marketCode, item.assetType, item.symbol, item.currency].join('|');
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

function changePageSize(size: number): void {
  filters.pageSize = size;
  filters.pageNo = 1;
  void load();
}

function catalogKey(item: CatalogItem): string {
  return String(item.marketCode ?? '') + '/' + String(item.symbol ?? '') + '/' + String(item.assetId ?? 'candidate');
}

function catalogOrderKey(item: CatalogItem): string {
  return String(item.marketCode ?? '') + '/' + String(item.symbol ?? '');
}

function orderMember(key: string): { marketCode: string; symbol: string } {
  const [marketCode = '', symbol = ''] = key.split('/');
  return { marketCode, symbol };
}

function applyCatalogOrder(keys: string[]): void {
  const validKeys = keys.filter(key => typeof key === 'string' && key.includes('/'));
  catalogOrderKeys.value = validKeys;
  orderRanks.value = new Map(validKeys.map((key, index) => [key, index]));
}

function legacyCatalogStorageKey(): string {
  const userId = Number(authUser()?.id);
  return 'chamber.catalog.order.' + (Number.isFinite(userId) && userId > 0 ? String(userId) : 'anonymous');
}

function authUser(): Record<string, any> | null {
  try {
    return JSON.parse(window.localStorage.getItem('chamber.auth.user') ?? 'null') as Record<string, any>;
  } catch {
    return null;
  }
}

/** 一次性迁移旧浏览器顺序；数据库保存后不再使用本地偏好。 */
function readLegacyCatalogOrder(): string[] {
  try {
    const raw = window.localStorage.getItem(legacyCatalogStorageKey());
    if (!raw) return [];
    const parsed = JSON.parse(raw) as { version?: unknown; keys?: unknown };
    if (parsed.version !== 1 || !Array.isArray(parsed.keys)) return [];
    return parsed.keys.filter((key): key is string => typeof key === 'string' && key.includes('/'))
      .map(key => key.split('/').slice(0, 2).join('/'));
  } catch {
    return [];
  }
}

async function persistCatalogOrder(rows: CatalogItem[]): Promise<void> {
  const nextKeys = rows.map(catalogOrderKey);
  const previousKeys = catalogOrderKeys.value;
  const nextSet = new Set(nextKeys);
  const positions = nextKeys
    .map(key => previousKeys.indexOf(key))
    .filter(position => position >= 0);
  const insertAt = positions.length ? Math.min(...positions) : previousKeys.length;
  const remaining = previousKeys.filter(key => !nextSet.has(key));
  const keys = [...remaining.slice(0, insertAt), ...nextKeys, ...remaining.slice(insertAt)];

  catalogOrderKeys.value = keys;
  orderRanks.value = new Map(keys.map((key, index) => [key, index]));
  try {
    const saved = await assetApi.saveCatalogOrder({ items: keys.map(orderMember) });
    applyCatalogOrder(toArray<string>(saved.orderKeys));
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '目录顺序保存失败');
  }
}
function listRoot(source: DragSource): HTMLElement | null {
  const value = source === 'table' ? tableListEl.value : cardListEl.value;
  if (!value) return null;
  return ((value as ComponentPublicInstance).$el as HTMLElement | undefined) ?? (value as HTMLElement);
}

function rowSelector(source: DragSource): string {
  return source === 'table' ? 'tr[data-catalog-row]' : 'article[data-catalog-row]';
}

function onRowPointerDown(event: PointerEvent, index: number, source: DragSource): void {
  if (event.pointerType === 'mouse' && event.button !== 0) return;
  const target = event.target as HTMLElement | null;
  if (target?.closest('button, a, input, select, textarea, .el-dropdown')) return;
  if (loading.value || displayItems.value.length <= 1) return;
  pressStart = { x: event.clientX, y: event.clientY };
  pressIndex = index;
  pressSource = source;
  holdTimer = window.setTimeout(beginDrag, DRAG_HOLD_MS);
  window.addEventListener('pointermove', onWindowPointerMove);
  window.addEventListener('pointerup', onWindowPointerUp);
  window.addEventListener('pointercancel', onWindowPointerUp);
}

/** 长按前的位移视为滚动/误触，取消拖动意图，保留原生滚动和按钮行为。 */
function onWindowPointerMove(event: PointerEvent): void {
  if (holdTimer == null || !pressStart) return;
  if (Math.hypot(event.clientX - pressStart.x, event.clientY - pressStart.y) > DRAG_MOVE_TOLERANCE) {
    cancelPress();
  }
}

function onWindowPointerUp(): void {
  if (dragging.value) endDrag();
  else cancelPress();
}

function cancelPress(): void {
  if (holdTimer != null) {
    window.clearTimeout(holdTimer);
    holdTimer = null;
  }
  pressStart = null;
  pressIndex = -1;
  detachPressListeners();
}

function detachPressListeners(): void {
  window.removeEventListener('pointermove', onWindowPointerMove);
  window.removeEventListener('pointerup', onWindowPointerUp);
  window.removeEventListener('pointercancel', onWindowPointerUp);
}

function beginDrag(): void {
  holdTimer = null;
  if (pressIndex < 0) return;
  dragging.value = true;
  dragIndex.value = pressIndex;
  dragOverIndex.value = -1;
  dragOverSide.value = null;
  dragItems.value = orderedItems.value.map(item => ({ ...item }));
  window.addEventListener('pointermove', onDragMove);
  window.addEventListener('touchmove', preventTouchMove, { passive: false });
}

function preventTouchMove(event: TouchEvent): void {
  if (dragging.value) event.preventDefault();
}

function onDragMove(event: PointerEvent): void {
  const root = listRoot(pressSource);
  if (!dragging.value || !root) return;
  const rows = Array.from(root.querySelectorAll(rowSelector(pressSource))) as HTMLElement[];
  const from = dragIndex.value;
  if (from < 0 || from >= rows.length) return;

  const over = rows.findIndex(row => {
    const rect = row.getBoundingClientRect();
    return event.clientY >= rect.top && event.clientY <= rect.bottom;
  });
  if (over < 0 || over === from) {
    dragOverIndex.value = -1;
    dragOverSide.value = null;
    return;
  }

  const movingItem = dragItems.value[from];
  const targetItem = dragItems.value[over];
  if (movingItem && targetItem
      && (movingItem.sessionOpen === true) !== (targetItem.sessionOpen === true)) {
    dragOverIndex.value = -1;
    dragOverSide.value = null;
    return;
  }

  // 悬停行先被“压扁”，跨过中线后才真正换位；这样有让位感，而不是瞬时跳变。
  dragOverIndex.value = over;
  dragOverSide.value = over > from ? 'down' : 'up';

  const overRect = rows[over].getBoundingClientRect();
  const crossedMid = over > from
    ? event.clientY > overRect.top + overRect.height / 2
    : event.clientY < overRect.top + overRect.height / 2;
  if (!crossedMid) return;

  const rowsCopy = [...dragItems.value];
  const [moved] = rowsCopy.splice(from, 1);
  rowsCopy.splice(over, 0, moved);
  dragItems.value = rowsCopy;
  dragIndex.value = over;
  dragOverIndex.value = -1;
  dragOverSide.value = null;
}

function rowClass(index: number): Record<string, boolean> {
  const isDragging = dragging.value && dragIndex.value === index;
  const isSqueezed = dragging.value && !isDragging && dragOverIndex.value === index;
  return {
    dragging: isDragging,
    squeeze: isSqueezed,
    'squeeze-up': isSqueezed && dragOverSide.value === 'up',
    'squeeze-down': isSqueezed && dragOverSide.value === 'down'
  };
}

function endDrag(): void {
  window.removeEventListener('pointermove', onDragMove);
  window.removeEventListener('touchmove', preventTouchMove);
  detachPressListeners();
  const wasDragging = dragging.value;
  const rows = [...dragItems.value];
  dragging.value = false;
  dragIndex.value = -1;
  dragOverIndex.value = -1;
  dragOverSide.value = null;
  dragItems.value = [];
  pressStart = null;
  pressIndex = -1;
  if (wasDragging && rows.length) void persistCatalogOrder(rows);
}

function stateText(value: unknown): string {
  return ({
    IN_USE: '已登记',
    AVAILABLE: '可用',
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
    PAUSED: '暂停估值',
    DISABLED: '移出估值'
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

function priceTitle(item: CatalogItem): string {
  if (item.lastPrice == null) return '无最新价';
  const at = item.priceAt ? formatDateTime(item.priceAt) : '未知时间';
  const session = item.sessionOpen === true ? '交易中' : '非交易时间';
  return `最新价时间 ${at}；${session}`;
}

function priceClass(item: CatalogItem): string {
  return item.sessionOpen === true ? 'price-open' : 'price-closed';
}

function sessionText(item: CatalogItem): string {
  return item.sessionOpen === true ? '交易中' : '休市';
}

function changeClass(value: string | null): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed === 0) return '';
  return parsed > 0 ? 'pos' : 'neg';
}

function changeText(value: string | null): string {
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) return '—';
  const sign = parsed > 0 ? '+' : '';
  return sign + parsed.toFixed(2) + '%';
}

function changeTitle(item: CatalogItem): string {
  if (item.priceChangeRate == null) return '无上日收盘基准';
  const close = item.prevClose == null ? '—' : formatMoney(item.prevClose, item.currency);
  const at = item.prevCloseAt ? formatDateTime(item.prevCloseAt) : '未知时间';
  return `上日收盘 ${close}；基准时间 ${at}`;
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

function openEdit(item: CatalogItem): void {
  const assetId = Number(item.assetId);
  if (!Number.isFinite(assetId) || assetId <= 0) return;
  assetDialog.editId = assetId;
  assetDialog.initial = { ...item };
  assetDialog.visible = true;
}

async function ensureCatalogAsset(item: CatalogItem): Promise<number> {
  const existingAssetId = Number(item.assetId);
  if (Number.isFinite(existingAssetId) && existingAssetId > 0) return existingAssetId;

  const marketCode = String(item.marketCode ?? '').trim();
  const symbol = String(item.symbol ?? '').trim();
  const name = String(item.name ?? '').trim();
  const currency = String(item.currency ?? '').trim();
  if (!marketCode || !symbol || !name || !currency) {
    throw new Error('该标的缺少身份字段，暂不能打开详情');
  }
  try {
    const created = toRecord(await assetApi.create({ marketCode, symbol, name, currency }));
    const assetId = Number(created.id);
    if (!Number.isFinite(assetId) || assetId <= 0) throw new Error('标的登记成功但响应缺少 ID');
    item.assetId = assetId;
    return assetId;
  } catch (error) {
    if (error instanceof ApiError && error.code === 4008) {
      const assetId = Number(toRecord(error.data).existingAssetId);
      if (Number.isFinite(assetId) && assetId > 0) {
        item.assetId = assetId;
        return assetId;
      }
    }
    throw error;
  }
}

async function openDetail(item: CatalogItem): Promise<void> {
  let assetId: number;
  try {
    assetId = await ensureCatalogAsset(item);
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '标的登记失败'));
    return;
  }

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

async function loadFavoriteGroups(): Promise<void> {
  favoriteGroupsResult.value = await personalApi.favorites();
}

function favoriteItemLabel(item: CatalogItem): string {
  return [item.symbol, item.name].filter(Boolean).join(' · ');
}

async function addFavorite(group: Record<string, any>, item: CatalogItem): Promise<void> {
  const marketCode = String(item.marketCode ?? '').trim();
  const symbol = String(item.symbol ?? '').trim();
  if (!marketCode || !symbol) {
    ElMessage.warning('该标的缺少收藏所需的市场或代码');
    return;
  }
  try {
    const result = toRecord(await personalApi.addFavoriteItems(Number(group.id), {
      items: [{ marketCode, symbol }]
    }));
    const added = Number(result.added ?? 0);
    const skipped = Number(result.skipped ?? 0);
    if (added > 0) ElMessage.success(`已加入「${group.name}」`);
    else if (skipped > 0) ElMessage.info(`已在「${group.name}」中`);
    else ElMessage.info('未添加，请稍后重试');
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '加入收藏失败'));
  }
}

async function openFavorite(item: CatalogItem): Promise<void> {
  if (!String(item.marketCode ?? '').trim() || !String(item.symbol ?? '').trim()) {
    ElMessage.warning('该标的缺少收藏所需的市场或代码');
    return;
  }
  try {
    await loadFavoriteGroups();
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '收藏分组加载失败'));
    return;
  }
  if (!favoriteGroups.value.length) {
    ElMessage.warning('请先在「我的收藏」创建分组');
    return;
  }
  if (favoriteGroups.value.length === 1) {
    await addFavorite(favoriteGroups.value[0], item);
    return;
  }
  favoriteDialog.item = item;
  favoriteDialog.groupId = Number(favoriteGroups.value[0].id);
  favoriteDialog.visible = true;
}

async function confirmFavorite(): Promise<void> {
  const group = favoriteGroups.value.find(row => Number(row.id) === Number(favoriteDialog.groupId));
  if (!favoriteDialog.item || !group) {
    ElMessage.warning('请选择收藏分组');
    return;
  }
  favoriteDialog.submitting = true;
  try {
    await addFavorite(group, favoriteDialog.item);
    favoriteDialog.visible = false;
    favoriteDialog.item = null;
  } finally {
    favoriteDialog.submitting = false;
  }
}

async function goMarket(item: CatalogItem): Promise<void> {
  let assetId: number;
  try {
    assetId = await ensureCatalogAsset(item);
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '标的登记失败'));
    return;
  }
  await router.push({ path: '/market/' + assetId, query: { source: 'catalog' } });
}

function openPreviewHelp(_item: CatalogItem): void {
  helpVisible.value = true;
}

onMounted(() => {
  void load();
  void loadFavoriteGroups();
  // 目录页常驻时每 15 秒刷新一次当前页实时价。
  livePriceTimer = window.setInterval(() => {
    if (!loading.value) void refreshLivePrices();
  }, 15000);
});

onBeforeUnmount(() => {
  if (livePriceTimer !== undefined) window.clearInterval(livePriceTimer);
  if (searchTimer !== undefined) window.clearTimeout(searchTimer);
  cancelPress();
  endDrag();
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
  /* 宽屏限制表格宽度，避免列间距被均摊过大；内容保持靠左。 */
  max-width: 1360px;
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
  flex-wrap: wrap;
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
  flex: 0 1 300px;
  max-width: 300px;
}

.type-field {
  flex: 0 0 auto;
}

.select-field {
  flex: 0 0 150px;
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
  min-width: 1140px;
}

.price-open {
  color: #167f48;
}

.price-closed {
  color: #b45309;
}

.session-tag {
  display: inline-flex;
  align-items: center;
  margin-left: 6px;
  padding: 1px 5px;
  border-radius: 999px;
  border: 1px solid transparent;
  font-size: 10px;
  line-height: 16px;
  vertical-align: middle;
}

.session-tag.price-open {
  border-color: #a7dfc4;
  background: #eaf7f1;
  color: #167f48;
}

.session-tag.price-closed {
  border-color: #ecd3ab;
  background: #fdf4e6;
  color: #b45309;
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

.instrument-table tbody tr[data-catalog-row],
.instrument-card {
  cursor: grab;
  user-select: none;
  -webkit-user-select: none;
  touch-action: pan-y;
  will-change: transform, scale;
  transition:
    scale 180ms cubic-bezier(0.25, 0.8, 0.35, 1),
    opacity 180ms cubic-bezier(0.25, 0.8, 0.35, 1),
    box-shadow 180ms cubic-bezier(0.25, 0.8, 0.35, 1),
    background-color 160ms ease;
}

.instrument-table.dragging,
.instrument-cards.dragging {
  cursor: grabbing;
}

/* 拖动中：非拖动行整体轻微压扁，形成“让位”的挤压感。 */
.instrument-table.dragging tr[data-catalog-row]:not(.dragging),
.instrument-cards.dragging .instrument-card:not(.dragging) {
  opacity: 0.68;
  scale: 0.985 0.94;
}

/* 悬停目标行进一步压缩，方向取决于拖动来源。 */
.instrument-table.dragging tr.squeeze-up,
.instrument-cards.dragging .instrument-card.squeeze-up {
  scale: 0.99 0.82;
  transform-origin: top center;
}

.instrument-table.dragging tr.squeeze-down,
.instrument-cards.dragging .instrument-card.squeeze-down {
  scale: 0.99 0.82;
  transform-origin: bottom center;
}

.instrument-table.dragging tr[data-catalog-row]:hover,
.instrument-cards.dragging .instrument-card:hover {
  background: transparent;
}

.instrument-table tr.dragging {
  position: relative;
  z-index: 2;
  cursor: grabbing;
  background: var(--sheet);
  scale: 1.02;
  box-shadow: 0 16px 34px rgba(31, 45, 61, 0.2), 0 3px 8px rgba(31, 45, 61, 0.12);
}

.instrument-card.dragging {
  position: relative;
  z-index: 2;
  cursor: grabbing;
  background: var(--sheet);
  scale: 1.02;
  box-shadow: 0 16px 34px rgba(31, 45, 61, 0.2), 0 3px 8px rgba(31, 45, 61, 0.12);
}

.catalog-move-move {
  transition:
    transform 260ms cubic-bezier(0.22, 0.8, 0.28, 1),
    scale 180ms cubic-bezier(0.25, 0.8, 0.35, 1),
    opacity 180ms cubic-bezier(0.25, 0.8, 0.35, 1);
}

.code-cell {
  color: var(--ink-2);
  white-space: nowrap;
}

.asset-cell {
  display: flex;
  align-items: center;
  gap: 9px;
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
  min-width: 220px;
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

.favorite-target {
  margin: 0 0 12px;
  color: var(--ink);
  font-size: 13px;
}

.favorite-group-select {
  width: 100%;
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

.instrument-panel :deep(.pager .el-select__wrapper) {
  min-height: 26px;
  border-radius: 3px;
  font-size: 12px;
}

.instrument-panel :deep(.pager .el-select__selected-item) {
  font-size: 12px;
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
    display: grid;
    grid-template-columns: repeat(4, max-content);
    justify-content: start;
    align-items: center;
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






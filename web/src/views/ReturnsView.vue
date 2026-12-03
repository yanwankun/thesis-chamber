<template>
  <div class="page">
    <header class="page-header">
      <div>
        <h1>收益</h1>
        <p>KPI 取服务端全区间口径；翻页只切换明细，不重算 KPI。</p>
      </div>
      <el-button @click="load">刷新</el-button>
    </header>

    <div class="card filters">
      <div class="hover-dismiss" v-hover-dismiss>
  <el-date-picker v-model="filters.from" type="date" value-format="YYYY-MM-DD" placeholder="开始日期" @change="resetAndLoad" />
</div>
      <div class="hover-dismiss" v-hover-dismiss>
  <el-date-picker v-model="filters.to" type="date" value-format="YYYY-MM-DD" placeholder="结束日期" @change="resetAndLoad" />
</div>
      <el-select v-hover-dismiss v-model="filters.assetId" clearable filterable placeholder="标的" @change="resetAndLoad">
        <el-option v-for="item in assets" :key="String(item.id)" :value="Number(item.id)" :label="String(item.symbol)" />
      </el-select>
      <el-radio-group v-model="viewMode" @change="resetAndLoad">
        <el-radio-button value="DAY">日</el-radio-button>
        <el-radio-button value="HOUR">小时</el-radio-button>
        <el-radio-button value="MONTH">月</el-radio-button>
        <el-radio-button value="ASSET">按标的</el-radio-button>
      </el-radio-group>
    </div>

    <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />

    <section class="grid grid-4 mb">
      <MetricCard label="区间总盈亏 CNY" :value="kpi.totalPnl" :formatter="value => formatMoney(value)" />
      <MetricCard label="胜率" :value="kpi.winRate" :formatter="value => formatPercent(value)" />
      <MetricCard label="盈利总额 CNY" :value="kpi.sumProfit" :formatter="value => formatMoney(value)" />
      <MetricCard label="亏损总额 CNY" :value="kpi.sumLoss" :formatter="value => formatMoney(value)" />
    </section>

    <section v-if="viewMode !== 'ASSET' && buckets.length" class="card mb">
      <div class="card-title"><h3>{{ viewMode === 'HOUR' ? '小时收益' : viewMode === 'MONTH' ? '月度收益' : '日收益' }}</h3></div>
      <div class="table-scroll">
        <table class="data">
          <thead>
            <tr>
              <template v-if="viewMode === 'HOUR'">
                <th>小时</th><th>本小时盈亏</th><th>累计盈亏</th><th>跨 EOD</th><th>外部资金</th>
              </template>
              <template v-else>
                <th>{{ viewMode === 'MONTH' ? '月份' : '财务日' }}</th><th>盈亏 CNY</th><th>外部资金</th><th>Top 贡献</th><th>数据</th>
              </template>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in buckets" :key="String(item.bucketStart)">
              <template v-if="viewMode === 'HOUR'">
                <td>{{ formatDateTime(item.bucketStart) }}</td>
                <td class="num">{{ formatMoney(item.hourPnl ?? item.dailyPnl) }}</td>
                <td class="num">{{ formatMoney(item.cumPnl) }}</td>
                <td>{{ item.hourPnl == null ? '—（跨 EOD）' : '否' }}</td>
                <td class="num">{{ formatMoney(item.netCashFlow) }}</td>
              </template>
              <template v-else>
                <td>{{ viewMode === 'MONTH' ? item.periodKey : formatDate(item.businessDate ?? item.bucketStart) }}</td>
                <td class="num" :class="pnlClass(item.dailyPnl)">{{ formatMoney(item.dailyPnl) }}</td>
                <td class="num">{{ formatMoney(item.netCashFlow) }}</td>
                <td>{{ topContributors(item.topContributors) }}</td>
                <td>{{ item.provisional === true ? '进行中' : item.hasData === false ? '缺失' : '已日结' }}</td>
              </template>
            </tr>
          </tbody>
        </table>
      </div>
      <Pager :total="Number(bucketPage.total ?? 0)" :page-no="filters.pageNo" :page-size="filters.pageSize" @change="changePage" />
    </section>

    <section v-else-if="viewMode === 'ASSET' && assetItems.length" class="card mb">
      <div class="card-title"><h3>按标的收益</h3><span class="small muted">归因包含汇兑分量</span></div>
      <div class="table-scroll">
        <table class="data">
          <thead>
            <tr><th>标的</th><th>总盈亏</th><th>收益率</th><th>当前市值</th><th>持有天数</th></tr>
          </thead>
          <tbody>
            <tr v-for="item in assetItems" :key="String(item.assetId ?? item.symbol)">
              <td>{{ item.symbol ?? '—' }}</td>
              <td class="num" :class="pnlClass(item.pnl)">{{ formatMoney(item.pnl) }}</td>
              <td class="num">{{ formatPercent(item.pnlRate) }}</td>
              <td class="num">{{ formatMoney(item.currentMarketValueCny) }}</td>
              <td>{{ item.holdingDays ?? '—' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <Pager :total="Number(assetPage.total ?? 0)" :page-no="filters.pageNo" :page-size="filters.pageSize" @change="changePage" />

      <h3 class="mt">归因明细（含汇兑分量）</h3>
      <div class="table-scroll">
        <table class="data">
          <thead><tr><th>日期</th><th>标的</th><th>已实现</th><th>未实现变化</th><th>汇兑</th><th>合计</th><th>状态</th></tr></thead>
          <tbody>
            <tr v-for="item in attributionDetailItems" :key="String(item.bucketStart) + String(item.assetId)">
              <td>{{ formatDate(item.bucketStart) }}</td>
              <td>{{ item.symbol }}</td>
              <td class="num">{{ formatMoney(item.realizedPnl) }}</td>
              <td class="num">{{ formatMoney(item.unrealizedPnlChange) }}</td>
              <td class="num">{{ formatMoney(item.fxPnl) }}</td>
              <td class="num" :class="pnlClass(item.pnl)">{{ formatMoney(item.pnl) }}</td>
              <td class="session-status" :class="{ ended: item.sessionEnded === true }">
                {{ item.sessionEnded === true ? '结束' : '进行中' }}
              </td>
            </tr>
            <tr v-if="!attributionDetailItems.length"><td colspan="7" class="empty">暂无归因明细</td></tr>
          </tbody>
        </table>
      </div>
    </section>

    <section v-if="attributionItems.length" class="card">
      <div class="card-title"><h3>收益归因</h3></div>
      <div class="table-scroll">
        <table class="data">
          <thead><tr><th>区间</th><th>总盈亏</th><th>分项合计</th><th>通过</th></tr></thead>
          <tbody>
            <tr v-for="item in attributionItems" :key="String(item.bucketStart)">
              <td>{{ formatDateTime(item.bucketStart) }}</td>
              <td class="num">{{ formatMoney(item.periodPnl) }}</td>
              <td class="num">{{ formatMoney(item.sumItemsPnl) }}</td>
              <td>{{ formatBoolean(item.passed) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import MetricCard from '../components/MetricCard.vue';
import Pager from '../components/Pager.vue';
import { assetApi, dashboardApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, formatBoolean, formatDate, formatDateTime, formatMoney, formatPercent, localDate, localDateDaysAgo, toArray, toRecord } from '../utils/format';
import { onLedgerRefreshed } from '../utils/events';

const route = useRoute();

function queryDate(value: unknown, fallback: string): string {
  return typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value) ? value : fallback;
}

function queryView(value: unknown): 'DAY' | 'HOUR' | 'MONTH' | 'ASSET' {
  return value === 'HOUR' || value === 'MONTH' || value === 'ASSET' ? value : 'DAY';
}

const initialFrom = queryDate(route.query.from, localDateDaysAgo(29));
const initialTo = queryDate(route.query.to, localDate());
const initialView = queryView(route.query.view);
const loading = ref(false);
const errorMessage = ref('');
const viewMode = ref<'DAY' | 'HOUR' | 'MONTH' | 'ASSET'>(initialView);
const summaryResult = ref<Record<string, any>>({});
const assetResult = ref<Record<string, any>>({});
const attributionResult = ref<Record<string, any>>({});
const assetsResult = ref<Record<string, any>>({});
const filters = reactive({
  from: initialFrom,
  to: initialTo,
  assetId: undefined as number | undefined,
  pageNo: 1,
  pageSize: 20
});

const assets = computed(() => toArray<Record<string, any>>(assetsResult.value.items));
const kpi = computed(() => toRecord(summaryResult.value.summary));
const bucketPage = computed(() => toRecord(summaryResult.value.buckets));
const buckets = computed(() => toArray<Record<string, any>>(bucketPage.value.items));
const assetPage = computed(() => toRecord(assetResult.value.items));
const assetItems = computed(() => toArray<Record<string, any>>(assetPage.value.items));
const attributionItems = computed(() => toArray<Record<string, any>>(attributionResult.value.buckets));
const attributionDetailItems = computed<Record<string, any>[]>(() => attributionItems.value.flatMap(bucket =>
  toArray<Record<string, any>>(bucket.items).map(item => ({ ...item, bucketStart: bucket.bucketStart }))
));

async function load(): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    const query = {
      from: filters.from,
      to: filters.to,
      assetId: filters.assetId,
      pageNo: filters.pageNo,
      pageSize: filters.pageSize
    };
    if (viewMode.value === 'ASSET') {
      const [assetData, attributionData, summaryData] = await Promise.all([
        dashboardApi.assetSummary({ ...query, sort: 'absPnl_desc' }),
        dashboardApi.returnsSummary({ ...query, granularity: 'DAY', order: 'DESC' }),
        dashboardApi.attribution({
          from: filters.from,
          to: filters.to,
          granularity: 'DAY',
          assetId: filters.assetId,
          topN: 50,
          order: 'DESC'
        })
      ]);
      assetResult.value = assetData;
      attributionResult.value = attributionData;
      summaryResult.value = summaryData;
    } else {
      const [summaryData, attributionData] = await Promise.all([
        dashboardApi.returnsSummary({ ...query, granularity: viewMode.value, order: 'DESC' }),
        dashboardApi.attribution({
          from: filters.from,
          to: filters.to,
          granularity: viewMode.value === 'HOUR' ? 'DAY' : viewMode.value,
          assetId: filters.assetId,
          topN: 50,
          order: 'DESC'
        })
      ]);
      summaryResult.value = summaryData;
      attributionResult.value = attributionData;
    }
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '收益数据加载失败');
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

function topContributors(value: unknown): string {
  const rows = toArray<Record<string, any>>(value);
  if (!rows.length) return '—';
  return rows.slice(0, 2).map(row => String(row.symbol ?? row.label ?? '—') + ' ' + formatMoney(row.pnl)).join('；');
}

watch(viewMode, () => {
  filters.pageNo = 1;
});

watch(() => [route.query.from, route.query.to, route.query.view], () => {
  filters.from = queryDate(route.query.from, filters.from);
  filters.to = queryDate(route.query.to, filters.to);
  viewMode.value = queryView(route.query.view);
  resetAndLoad();
});
let unsubscribeLedgerRefresh: (() => void) | null = null;

onMounted(async () => {
  try {
    assetsResult.value = await assetApi.list({ status: 'ALL', holding: 'ALL', pageNo: 1, pageSize: 200 });
  } catch {
    assetsResult.value = {};
  }
  unsubscribeLedgerRefresh = onLedgerRefreshed(() => {
    void load();
  });
  void load();
});

onBeforeUnmount(() => {
  unsubscribeLedgerRefresh?.();
});
</script>

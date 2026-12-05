<template>
  <div class="page">
    <header class="page-header">
      <div>
        <h1>我的收藏</h1>
        <p>按概念自建分组，把系统支持的标的分别收进不同清单；这里只做分组视图，不改账本。</p>
      </div>
      <el-button type="primary" @click="openCreateGroup">新建分组</el-button>
    </header>

    <el-alert
      class="mb"
      type="info"
      show-icon
      :closable="false"
      title="收藏按登录用户隔离，每人只看到自己的分组；同一标的可加入多个收藏，与 K 线页「常看」相互独立、不自动同步。"
    />
    <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />

    <section class="fav-layout mb" v-loading="loading || reordering">
      <div class="card">
        <div class="card-title"><h3>收藏分组</h3><span class="small muted">{{ groups.length }} / 12</span></div>
        <TransitionGroup ref="listEl" name="fav" tag="ul" class="fav-list" :class="{ dragging: dragging }">
          <li
            v-for="(item, index) in displayGroups"
            :key="String(item.id)"
            :class="{ on: selectedGroupId === Number(item.id), dragging: dragging && dragIndex === index }"
            @click="onItemClick(item)"
            @pointerdown="event => onListPointerDown(event, index)"
            @pointermove="onListPointerMove($event)"
            @pointerup="cancelPress"
            @pointercancel="cancelPress"
            @contextmenu.prevent
          >
            <span class="fav-name" :title="item.name">{{ item.name }}</span>
            <span class="fav-count">{{ item.itemCount }}</span>
            <el-dropdown trigger="click" @command="(command: string) => onGroupCommand(command, item)">
              <button class="fav-more" type="button" :aria-label="'「' + item.name + '」的更多操作'" @click.stop>⋯</button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="edit">改名</el-dropdown-item>
                  <el-dropdown-item command="delete" divided>删除分组</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </li>
        </TransitionGroup>
        <div v-if="!groups.length" class="empty">暂无收藏分组</div>
      </div>

      <div class="card">
        <div class="card-title">
          <div>
            <h3>{{ selectedGroupName }}</h3>
            <span class="small muted">共 {{ Number(detailResult.total ?? 0) }} 只标的 · 同一标的可以同时属于其他收藏</span>
          </div>
          <el-button size="small" type="primary" plain :disabled="!selectedGroupId" @click="openAddDialog">＋ 添加标的</el-button>
        </div>
        <div class="table-scroll mt">
          <table class="data">
            <thead><tr><th>代码</th><th>资产</th><th>状态</th><th class="num">账本最新价</th><th class="num">涨跌幅</th><th class="num">当前持仓</th><th>操作</th></tr></thead>
            <tbody>
              <tr v-for="item in members" :key="String(item.itemId)">
                <td class="mono">{{ item.symbol }}</td>
                <td>
                  <div class="asset-name">{{ item.name ?? item.symbol }}</div>
                  <div class="asset-sub">{{ memberSub(item) }}</div>
                </td>
                <td><span class="stamp" :class="statusOf(item).cls">{{ statusOf(item).label }}</span></td>
                <td class="num">{{ item.lastPrice == null ? '—' : formatMoney(item.lastPrice) }}</td>
                <td class="num" :title="changeTitle(item)">
                  <span
                    v-if="item.priceChangeRate != null"
                    :class="changeClass(item.priceChangeRate)"
                  >{{ changeText(item.priceChangeRate) }}</span>
                  <span v-else>—</span>
                </td>
                <td class="num">{{ holdingText(item) }}</td>
                <td class="row-ops">
                  <el-button text size="small" type="primary" :disabled="!item.assetId" @click="openKline(item)">K线</el-button>
                  <el-button text size="small" type="primary" :disabled="!item.assetId" @click="openDetail(item)">详情</el-button>
                  <el-button text size="small" type="danger" @click="removeMember(item)">移出</el-button>
                </td>
              </tr>
              <tr v-if="!members.length"><td colspan="7" class="empty">当前分组暂无成员</td></tr>
            </tbody>
          </table>
        </div>
        <Pager :total="Number(detailResult.total ?? 0)" :page-no="memberPage.pageNo" :page-size="memberPage.pageSize" @change="changeMemberPage" />
        <div class="small muted mt">
          当前用户 {{ currentUsername }} · 共 {{ groups.length }} 组 · 收藏只存标的代码引用，价格与持仓取自账本最新快照，不影响持仓与估值。
        </div>
      </div>
    </section>

    <el-dialog
      v-model="addDialog.visible"
      :title="'添加标的到「' + selectedGroupName + '」'"
      width="560px"
      @opened="focusAddSearch"
    >
      <div class="fav-add-row">
        <el-input
          ref="addSearchRef"
          v-model="searchKeyword"
          placeholder="搜索名称或代码，例如 赛力斯 / BTC；留空显示全部"
          clearable
          @keyup.enter="searchCatalog"
        />
        <el-button :loading="searching" @click="searchCatalog">搜索</el-button>
      </div>
      <div class="fav-add-count small muted">匹配 {{ searchTotal }} 个标的</div>
      <div v-if="searchResults.length" class="fav-add-list">
        <el-checkbox-group v-model="selectedCandidates">
          <div
            v-for="item in searchResults"
            :key="resultKey(item)"
            class="fav-add-item"
            :class="{ disabled: isMember(item) }"
            @click="toggleCandidate(item)"
          >
            <el-checkbox :value="resultKey(item)" :disabled="isMember(item)" @click.stop />
            <span class="fav-add-symbol">{{ item.symbol }}</span>
            <span class="fav-add-meta">
              <b>{{ item.name ?? item.symbol }}</b>
              <small>{{ memberSub(item) }}</small>
            </span>
            <span v-if="isMember(item)" class="fav-add-tag">已加入</span>
          </div>
        </el-checkbox-group>
      </div>
      <div v-else class="fav-add-empty">{{ searching ? '搜索中…' : (searchKeyword.trim() ? '没有匹配的标的' : '目录为空') }}</div>
      <template #footer>
        <el-button @click="addDialog.visible = false">取消</el-button>
        <el-button type="primary" :disabled="!selectedCandidates.length" @click="addCandidates">
          加入所选{{ selectedCandidates.length ? '（' + selectedCandidates.length + '）' : '' }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="detailDialog.visible" title="标的详情" width="520px">
      <div v-loading="detailDialog.loading" class="asset-detail">
        <div class="detail-head">
          <span class="detail-symbol">{{ detailDialog.member.symbol }}</span>
          <span class="detail-name">{{ detailDialog.data.name ?? detailDialog.member.name ?? '—' }}</span>
          <span class="stamp in">{{ statusOf(detailDialog.member).label }}</span>
        </div>
        <div class="detail-grid">
          <div class="detail-item"><span class="detail-label">类型 / 市场</span><span>{{ memberSub(detailDialog.member) }}</span></div>
          <div class="detail-item"><span class="detail-label">币种 / 单位</span><span>{{ detailDialog.data.currency ?? '—' }} / {{ detailDialog.data.unit ?? '—' }}</span></div>
          <div class="detail-item"><span class="detail-label">账本最新价</span><span>{{ detailDialog.data.lastPrice == null ? '—' : formatMoney(detailDialog.data.lastPrice) }}</span></div>
          <div class="detail-item"><span class="detail-label">价格时点</span><span>{{ formatDateTime(detailDialog.data.priceAt) }}</span></div>
          <div class="detail-item"><span class="detail-label">当前持仓</span><span>{{ detailDialog.data.quantity == null ? '—' : formatNumber(detailDialog.data.quantity, Number(detailDialog.data.quantity) % 1 === 0 ? 0 : 3) + ' ' + (detailDialog.data.unit ?? '') }}</span></div>
          <div class="detail-item"><span class="detail-label">摊薄成本</span><span>{{ detailDialog.data.avgCost == null ? '—' : formatMoney(detailDialog.data.avgCost, detailDialog.data.currency) }}</span></div>
          <div class="detail-item"><span class="detail-label">持仓市值(CNY)</span><span>{{ detailDialog.data.marketValueCny == null ? '—' : formatMoney(detailDialog.data.marketValueCny) }}</span></div>
          <div class="detail-item"><span class="detail-label">浮动盈亏(CNY)</span><span>{{ detailDialog.data.floatingPnlCny == null ? '—' : formatMoney(detailDialog.data.floatingPnlCny) + '（' + formatPercent(detailDialog.data.floatingPnlRate) + '）' }}</span></div>
          <div class="detail-item"><span class="detail-label">已实现盈亏(CNY)</span><span>{{ detailDialog.data.realizedPnlCny == null ? '—' : formatMoney(detailDialog.data.realizedPnlCny) }}</span></div>
        </div>
        <p class="small muted">口径与「持仓」页一致：数量与成本由账本流水驱动，估值取最新快照；此处只读，不构成投资建议。</p>
      </div>
      <template #footer>
        <el-button @click="detailDialog.visible = false">关闭</el-button>
        <el-button v-if="detailDialog.member.assetId != null" type="primary" plain @click="openKline(detailDialog.member)">查看 K 线</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="groupDialog.visible" :title="groupDialog.editId ? '编辑分组' : '新建分组'" width="420px">
      <el-form label-width="72px">
        <el-form-item label="名称"><el-input v-model="groupDialog.name" maxlength="32" /></el-form-item>
      </el-form>
      <template #footer><el-button type="primary" @click="saveGroup">保存</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import type { ComponentPublicInstance } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import type { InputInstance } from 'element-plus';
import Pager from '../components/Pager.vue';
import { assetApi, personalApi } from '../api/endpoints';
import { authState } from '../stores/auth';
import {
  errorMessage as getErrorMessage, formatDateTime, formatMoney, formatNumber, formatPercent, toArray, toRecord
} from '../utils/format';

const router = useRouter();
const loading = ref(false);
const searching = ref(false);
const addDialog = reactive({ visible: false });
const detailDialog = reactive<{ visible: boolean; loading: boolean; data: Record<string, any>; member: Record<string, any> }>({
  visible: false, loading: false, data: {}, member: {}
});
const addSearchRef = ref<InputInstance | null>(null);
const errorMessage = ref('');
const groupsResult = ref<Record<string, any>>({});
const detailResult = ref<Record<string, any>>({});
const selectedGroupId = ref<number | null>(null);
const searchKeyword = ref('');
const searchResults = ref<Record<string, any>[]>([]);
const searchTotal = ref(0);
const selectedCandidates = ref<string[]>([]);
const memberPage = reactive({ pageNo: 1, pageSize: 20 });
const groupDialog = reactive<{ visible: boolean; editId: number | null; name: string; sortNo: number }>({
  visible: false, editId: null, name: '', sortNo: 0
});

/** 分组长按拖动排序：按住 300ms 进入拖动态，松手后按新顺序落库 sortNo。 */
const DRAG_HOLD_MS = 300;
const DRAG_MOVE_TOLERANCE = 6;
const reordering = ref(false);
const dragItems = ref<Record<string, any>[]>([]);
const dragging = ref(false);
const dragIndex = ref(-1);
const listEl = ref<ComponentPublicInstance | HTMLElement | null>(null);
let holdTimer: number | null = null;
let pressStart: { x: number; y: number } | null = null;
let pressIndex = -1;
let suppressClick = false;

const displayGroups = computed(() => (dragging.value ? dragItems.value : groups.value));

const groups = computed(() => toArray<Record<string, any>>(groupsResult.value.items));
const members = computed(() => toArray<Record<string, any>>(detailResult.value.items));
/** 仅当前页成员用于「已加入」禁用提示；跨页重复由后端 add/skip 兜底。 */
const memberKeys = computed(() => new Set(members.value.map(item => String(item.marketCode) + '|' + String(item.symbol))));
const selectedGroupName = computed(() => groups.value.find(item => Number(item.id) === selectedGroupId.value)?.name ?? '未选择');
const currentUsername = computed(() => authState.user?.username ?? '—');

async function loadGroups(): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    groupsResult.value = await personalApi.favorites();
    if (selectedGroupId.value === null && groups.value.length) {
      await selectGroup(groups.value[0]);
    }
  } catch (error) {
    groupsResult.value = {};
    errorMessage.value = getErrorMessage(error, '收藏分组加载失败');
  } finally {
    loading.value = false;
  }
}

function onItemClick(item: Record<string, any>): void {
  if (suppressClick) return;
  void selectGroup(item);
}

function onListPointerDown(event: PointerEvent, index: number): void {
  if (event.pointerType === 'mouse' && event.button !== 0) return;
  const target = event.target as HTMLElement | null;
  if (target && target.closest('button, .el-dropdown')) return;
  if (loading.value || reordering.value || groups.value.length <= 1) return;
  pressStart = { x: event.clientX, y: event.clientY };
  pressIndex = index;
  holdTimer = window.setTimeout(() => beginDrag(event), DRAG_HOLD_MS);
}

/** 未进入拖动前的位移超阈值视为误触，取消长按，保留点击切换分组。 */
function onListPointerMove(event: PointerEvent): void {
  if (holdTimer == null || !pressStart) return;
  if (Math.hypot(event.clientX - pressStart.x, event.clientY - pressStart.y) > DRAG_MOVE_TOLERANCE) {
    cancelPress();
  }
}

function cancelPress(): void {
  if (holdTimer != null) {
    window.clearTimeout(holdTimer);
    holdTimer = null;
  }
  pressStart = null;
  pressIndex = -1;
}

function beginDrag(event: PointerEvent): void {
  holdTimer = null;
  if (pressIndex < 0) return;
  dragging.value = true;
  dragIndex.value = pressIndex;
  dragItems.value = groups.value.map(item => ({ ...item }));
  event.preventDefault();
  window.addEventListener('pointermove', onDragMove);
  window.addEventListener('pointerup', onDragEnd);
  window.addEventListener('pointercancel', onDragEnd);
}

function listRoot(): HTMLElement | null {
  const value = listEl.value;
  if (!value) return null;
  return ((value as ComponentPublicInstance).$el as HTMLElement | undefined) ?? (value as HTMLElement);
}

/** 越过目标行中线才换位，配合 FLIP 过渡避免抖动。 */
function onDragMove(event: PointerEvent): void {
  const root = listRoot();
  if (!dragging.value || !root) return;
  const rows = Array.from(root.querySelectorAll('li')) as HTMLElement[];
  const from = dragIndex.value;
  if (from < 0 || from >= rows.length) return;
  const over = rows.findIndex(row => {
    const rect = row.getBoundingClientRect();
    return event.clientY >= rect.top && event.clientY <= rect.bottom;
  });
  if (over < 0 || over === from) return;
  const overRect = rows[over].getBoundingClientRect();
  const crossedMid = over > from
    ? event.clientY > overRect.top + overRect.height / 2
    : event.clientY < overRect.top + overRect.height / 2;
  if (!crossedMid) return;
  const items = [...dragItems.value];
  const [moved] = items.splice(from, 1);
  items.splice(over, 0, moved);
  dragItems.value = items;
  dragIndex.value = over;
}

function onDragEnd(): void {
  window.removeEventListener('pointermove', onDragMove);
  window.removeEventListener('pointerup', onDragEnd);
  window.removeEventListener('pointercancel', onDragEnd);
  const wasDragging = dragging.value;
  dragging.value = false;
  dragIndex.value = -1;
  pressStart = null;
  pressIndex = -1;
  if (wasDragging) {
    suppressClick = true;
    window.setTimeout(() => { suppressClick = false; }, 0);
    void persistOrder();
  }
}

/** 只提交 sortNo 变化的行；任一失败则回读服务端顺序，避免本地与服务端漂移。 */
async function persistOrder(): Promise<void> {
  const changed = dragItems.value
    .map((item, index) => ({ item, sortNo: index }))
    .filter(entry => Number(entry.item.sortNo ?? 0) !== entry.sortNo);
  if (!changed.length) return;
  reordering.value = true;
  try {
    for (const entry of changed) {
      await personalApi.updateFavorite(Number(entry.item.id), {
        name: String(entry.item.name ?? ''),
        sortNo: entry.sortNo
      });
    }
    await loadGroups();
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '排序保存失败'));
    await loadGroups();
  } finally {
    reordering.value = false;
    dragItems.value = [];
  }
}

async function selectGroup(item: Record<string, any>): Promise<void> {
  selectedGroupId.value = Number(item.id);
  memberPage.pageNo = 1;
  await loadDetail();
}

let livePriceRequestId = 0;
let livePriceTimer: number | undefined;

async function loadDetail(): Promise<void> {
  if (!selectedGroupId.value) {
    detailResult.value = {};
    return;
  }
  detailResult.value = await personalApi.favorite(selectedGroupId.value, { ...memberPage });
  void refreshLivePrices();
}

/** 收藏成员先渲染账本快照价，再异步批量拉实时价；失败保留原值。 */
async function refreshLivePrices(): Promise<void> {
  const refs = members.value.map(item => ({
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
    const byKey = new Map(updates.map(row => [livePriceKey(row), row]));
    detailResult.value = {
      ...detailResult.value,
      items: members.value.map(item => {
        const row = byKey.get(livePriceKey(item));
        if (!row) return item;
        return {
          ...item,
          lastPrice: row.lastPrice ?? item.lastPrice,
          priceChangeRate: row.priceChangeRate ?? item.priceChangeRate,
          prevClose: row.prevClose ?? item.prevClose,
          prevCloseAt: row.prevCloseAt ?? item.prevCloseAt
        };
      })
    };
  } catch {
    // 实时价刷新失败不影响收藏列表展示。
  }
}

function livePriceKey(item: Record<string, any>): string {
  return [item.marketCode, item.assetType, item.symbol, item.currency].join('|');
}

function changeMemberPage(page: number): void {
  memberPage.pageNo = page;
  void loadDetail();
}

function onGroupCommand(command: string, item: Record<string, any>): void {
  if (command === 'edit') openEditGroup(item);
  else if (command === 'delete') void deleteGroup(item);
}

function openAddDialog(): void {
  searchKeyword.value = '';
  searchResults.value = [];
  searchTotal.value = 0;
  selectedCandidates.value = [];
  addDialog.visible = true;
  void searchCatalog();
}

function focusAddSearch(): void {
  addSearchRef.value?.focus();
}

function resultKey(item: Record<string, any>): string {
  return String(item.marketCode) + '|' + String(item.symbol);
}

function isMember(item: Record<string, any>): boolean {
  return memberKeys.value.has(resultKey(item));
}

function toggleCandidate(item: Record<string, any>): void {
  if (isMember(item)) return;
  const key = resultKey(item);
  const index = selectedCandidates.value.indexOf(key);
  if (index >= 0) selectedCandidates.value.splice(index, 1);
  else selectedCandidates.value.push(key);
}

function openCreateGroup(): void {
  groupDialog.visible = true;
  groupDialog.editId = null;
  groupDialog.name = '';
  groupDialog.sortNo = 0;
}

function openEditGroup(item: Record<string, any>): void {
  groupDialog.visible = true;
  groupDialog.editId = Number(item.id);
  groupDialog.name = String(item.name ?? '');
  groupDialog.sortNo = Number(item.sortNo ?? 0);
}

async function saveGroup(): Promise<void> {
  if (!groupDialog.name.trim()) {
    ElMessage.warning('分组名称不能为空');
    return;
  }
  try {
    const body = { name: groupDialog.name.trim(), sortNo: groupDialog.sortNo };
    if (groupDialog.editId) await personalApi.updateFavorite(groupDialog.editId, body);
    else await personalApi.createFavorite(body);
    ElMessage.success('分组已保存');
    groupDialog.visible = false;
    await loadGroups();
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '分组保存失败'));
  }
}

async function deleteGroup(item: Record<string, any>): Promise<void> {
  try {
    await ElMessageBox.confirm('删除分组不会影响账本持仓，确认删除？', '二次确认', { type: 'warning' });
  } catch {
    return;
  }
  try {
    await personalApi.deleteFavorite(Number(item.id));
    if (selectedGroupId.value === Number(item.id)) selectedGroupId.value = null;
    await loadGroups();
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '分组删除失败'));
  }
}

/** 空关键字 = 浏览全部目录；非空 = 过滤。目录页同源接口，state 传 ALL。 */
async function searchCatalog(): Promise<void> {
  searching.value = true;
  try {
    const result = await assetApi.catalog({
      q: searchKeyword.value.trim(),
      pageNo: 1,
      pageSize: 100,
      type: '',
      state: 'ALL'
    });
    searchResults.value = toArray<Record<string, any>>(result.items);
    searchTotal.value = Number(result.total ?? searchResults.value.length);
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '目录搜索失败'));
  } finally {
    searching.value = false;
  }
}

async function addCandidates(): Promise<void> {
  if (!selectedGroupId.value || !selectedCandidates.value.length) return;
  try {
    const items = selectedCandidates.value.map(value => {
      const [marketCode, symbol] = value.split('|');
      return { marketCode, symbol };
    });
    const result = await personalApi.addFavoriteItems(selectedGroupId.value, { items });
    const record = toRecord(result);
    ElMessage.success('已添加 ' + Number(record.added ?? 0) + ' 个，跳过 ' + Number(record.skipped ?? 0) + ' 个');
    selectedCandidates.value = [];
    addDialog.visible = false;
    await loadDetail();
    await loadGroups();
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '成员添加失败'));
  }
}

async function removeMember(item: Record<string, any>): Promise<void> {
  if (!selectedGroupId.value) return;
  try {
    await ElMessageBox.confirm(
      '将「' + (item.name ?? item.symbol) + '」从分组「' + selectedGroupName.value + '」移除？只移除引用，不删除标的与账本。',
      '二次确认',
      { type: 'warning', confirmButtonText: '移除', cancelButtonText: '取消' }
    );
  } catch {
    return;
  }
  try {
    await personalApi.removeFavoriteItem(selectedGroupId.value, Number(item.itemId));
    await loadDetail();
    await loadGroups();
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '成员移除失败'));
  }
}

/** 状态语义：目录缺失 > 已录入（IN_USE）> 演示扩展（PREVIEW）> 候选。 */
function statusOf(item: Record<string, any>): { label: string; cls: string } {
  const catalogMiss = item.catalogMiss === true || item.resolved === false;
  if (catalogMiss) return { label: '目录缺失', cls: 'miss' };
  if (item.assetId != null || item.state === 'IN_USE') return { label: '已录入', cls: 'in' };
  if (item.state === 'PREVIEW') return { label: '演示扩展', cls: 'prev' };
  return { label: '候选', cls: 'cand' };
}

function memberSub(item: Record<string, any>): string {
  const parts = [item.assetType, item.marketCode].filter(v => v != null && v !== '');
  return parts.length ? parts.join(' · ') : '—';
}

function holdingText(item: Record<string, any>): string {
  if (item.quantity == null) return '—';
  const num = Number(item.quantity);
  if (!Number.isFinite(num)) return '—';
  const digits = Number.isInteger(num) ? 0 : 3;
  return formatNumber(item.quantity, digits) + (item.unit ? ' ' + item.unit : '');
}

/** 涨跌幅：与目录页一致，基准为上一日已收盘日 K close；缺失显示 —。 */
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

function changeTitle(item: Record<string, any>): string {
  if (item.priceChangeRate == null) return '无上日收盘基准';
  const close = item.prevClose == null ? '—' : formatMoney(item.prevClose, item.currency);
  const at = item.prevCloseAt ? formatDateTime(item.prevCloseAt) : '未知时间';
  return `上日收盘 ${close}；基准时间 ${at}`;
}

/** K 线页按 source 高亮来源菜单并显示「返回我的收藏」；groupId 用于默认选中当前列表。 */
function openKline(item: Record<string, any>): void {
  if (item.assetId == null) return;
  const query = selectedGroupId.value
    ? '?source=favorites&groupId=' + String(selectedGroupId.value)
    : '?source=favorites';
  void router.push('/market/' + String(item.assetId) + query);
}

async function openDetail(item: Record<string, any>): Promise<void> {
  if (item.assetId == null) return;
  detailDialog.member = item;
  detailDialog.visible = true;
  detailDialog.loading = true;
  detailDialog.data = {};
  try {
    detailDialog.data = toRecord(await assetApi.detail(item.assetId));
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '标的详情加载失败'));
    detailDialog.visible = false;
  } finally {
    detailDialog.loading = false;
  }
}

onMounted(() => {
  void loadGroups();
  // 收藏页常驻时每 15 秒刷新一次当前分组成员实时价。
  livePriceTimer = window.setInterval(() => {
    if (!loading.value) void refreshLivePrices();
  }, 15000);
});

onBeforeUnmount(() => {
  if (livePriceTimer !== undefined) window.clearInterval(livePriceTimer);
  cancelPress();
  window.removeEventListener('pointermove', onDragMove);
  window.removeEventListener('pointerup', onDragEnd);
  window.removeEventListener('pointercancel', onDragEnd);
});
</script>

<style scoped>
.fav-layout { display: grid; grid-template-columns: 280px minmax(0, 1fr); gap: 14px; align-items: start; }
@media (max-width: 760px) { .fav-layout { grid-template-columns: 1fr; } }
.fav-list { list-style: none; margin: 0; padding: 0; }
.fav-list li {
  display: flex; align-items: center; gap: 8px; padding: 8px 10px; border-radius: 6px;
  cursor: pointer; border: 1px solid transparent;
  user-select: none; -webkit-user-select: none; touch-action: none; will-change: transform;
  transition: box-shadow 160ms ease, background-color 160ms ease,
              border-color 160ms ease, opacity 160ms ease;
}
.fav-list li:hover { background: #f4f7fa; }
.fav-list.dragging { cursor: grabbing; }
.fav-list.dragging li:not(.dragging) { opacity: 0.72; }
.fav-list.dragging li:not(.dragging):not(.on):hover { background: transparent; }
.fav-list li.dragging {
  position: relative; z-index: 2; cursor: grabbing;
  background: #fff; border-color: #9fb2c4;
  box-shadow: 0 12px 28px rgba(31, 45, 61, 0.22), 0 2px 6px rgba(31, 45, 61, 0.12);
}
/* TransitionGroup FLIP：换位时所有行（含拖拽行）平滑滑动，而非瞬移 */
.fav-move { transition: transform 220ms cubic-bezier(0.25, 0.8, 0.35, 1); }
.fav-list li.on { background: #edf2f7; border-color: #d7e0ea; }
.fav-name { flex: 1 1 auto; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 500; }
.fav-count {
  flex: 0 0 auto; min-width: 24px; text-align: center; font-size: 12px; color: #52606d;
  background: #eef2f6; border-radius: 10px; padding: 0 6px; line-height: 18px;
}
.fav-more {
  flex: 0 0 auto; border: none; background: transparent; color: #8a94a6; cursor: pointer;
  font-size: 14px; line-height: 18px; padding: 2px 6px; border-radius: 4px;
}
.fav-more:hover { background: #e3eaf1; color: #33414f; }
.fav-add-row { display: flex; gap: 10px; margin-bottom: 12px; }
.fav-add-count { margin-bottom: 8px; }
.fav-add-row .el-input { flex: 1 1 auto; }
.fav-add-list { max-height: 320px; overflow: auto; border: 1px solid #e3eaf1; border-radius: 6px; }
/* EP 的 .el-checkbox-group 自带 font-size:0/line-height:0，会吞掉行内文字，必须显式恢复 */
.fav-add-list :deep(.el-checkbox-group) { font-size: 14px; line-height: 1.4; }
.fav-add-item {
  display: flex; align-items: center; gap: 10px; padding: 8px 12px;
  border-bottom: 1px solid #f0f4f8; cursor: pointer;
}
.fav-add-item:last-child { border-bottom: none; }
.fav-add-item:hover:not(.disabled) { background: #f4f7fa; }
.fav-add-item.disabled { cursor: default; color: #a6b0bd; }
.fav-add-symbol { flex: none; width: 96px; font-family: Consolas, Menlo, monospace; }
.fav-add-meta { flex: 1 1 auto; display: flex; flex-direction: column; line-height: 1.35; min-width: 0; }
.fav-add-meta small { color: #8a94a6; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.fav-add-tag {
  flex: none; font-size: 12px; color: #85500f; background: #faf3e7;
  border: 1px solid #e3c9a2; border-radius: 4px; padding: 0 6px; line-height: 18px;
}
.fav-add-empty { padding: 26px; text-align: center; color: #8a94a6; }
.asset-detail { min-height: 180px; }
.detail-head { display: flex; align-items: center; gap: 10px; margin-bottom: 14px; }
.detail-symbol { font-family: Consolas, Menlo, monospace; font-weight: 600; }
.detail-name { font-size: 16px; font-weight: 600; }
.detail-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px 18px; }
.detail-item { display: flex; flex-direction: column; gap: 2px; }
.detail-label { font-size: 12px; color: #8a94a6; }
tr.selected td { background: #edf2f7; }
.asset-name { font-weight: 600; }
.asset-sub { font-size: 12px; color: #8a94a6; margin-top: 2px; }
.mono { font-family: Consolas, Menlo, monospace; }
.row-ops { white-space: nowrap; }
.stamp {
  display: inline-block; padding: 1px 8px; border-radius: 4px; font-size: 12px; line-height: 18px;
  border: 1px solid transparent;
}
.stamp.in   { color: #2e6350; border-color: #bcd8ce; background: #eef6f3; }
.stamp.cand { color: #52606d; border-color: #ccd6e0; background: #f1f5f8; }
.stamp.prev { color: #85500f; border-color: #e3c9a2; background: #faf3e7; }
.stamp.miss { color: #ae3529; border-color: #e6c2bd; background: #fbeeea; }
</style>





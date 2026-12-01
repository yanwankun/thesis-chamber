<template>
  <div class="page">
    <header class="page-header">
      <div>
        <h1>我的收藏</h1>
        <p>分组与成员均落库；刷新后仍以后端数据为准，不使用 localStorage。</p>
      </div>
      <el-button type="primary" @click="openCreateGroup">新建分组</el-button>
    </header>

    <el-alert v-if="errorMessage" type="error" show-icon :closable="false" :title="errorMessage" class="mb" />

    <section class="grid grid-2 mb">
      <div class="card">
        <div class="card-title"><h3>分组</h3><span class="small muted">共 {{ groups.length }} 组</span></div>
        <div class="table-scroll">
          <table class="data">
            <thead><tr><th>分组</th><th>成员</th><th>排序</th><th>更新时间</th><th>操作</th></tr></thead>
            <tbody>
              <tr v-for="item in groups" :key="String(item.id)" :class="{ selected: selectedGroupId === Number(item.id) }">
                <td><el-button text type="primary" @click="selectGroup(item)">{{ item.name }}</el-button></td>
                <td class="num">{{ item.itemCount }}</td>
                <td>{{ item.sortNo ?? '—' }}</td>
                <td>{{ formatDateTime(item.updatedAt) }}</td>
                <td>
                  <el-button text size="small" @click="openEditGroup(item)">编辑</el-button>
                  <el-button text size="small" type="danger" @click="deleteGroup(item)">删除</el-button>
                </td>
              </tr>
              <tr v-if="!groups.length"><td colspan="5" class="empty">暂无收藏分组</td></tr>
            </tbody>
          </table>
        </div>
      </div>

      <div class="card">
        <div class="card-title"><h3>当前分组成员</h3><span class="small muted">{{ selectedGroupName }}</span></div>
        <div class="toolbar">
          <el-input v-model="searchKeyword" placeholder="搜索目录标的" @keyup.enter="searchCatalog" />
          <el-button :loading="searching" @click="searchCatalog">搜索</el-button>
          <el-button type="primary" :disabled="!selectedGroupId" @click="addCandidates">添加选中</el-button>
        </div>
        <el-select v-hover-dismiss v-model="selectedCandidates" multiple filterable clearable placeholder="搜索结果" style="width: 100%">
          <el-option
            v-for="item in searchResults"
            :key="String(item.marketCode) + '/' + String(item.symbol)"
            :value="String(item.marketCode) + '|' + String(item.symbol)"
            :label="String(item.symbol) + ' · ' + String(item.name ?? '')"
          />
        </el-select>
        <div class="table-scroll mt">
          <table class="data">
            <thead><tr><th>标的</th><th>类型</th><th>状态</th><th>操作</th></tr></thead>
            <tbody>
              <tr v-for="item in members" :key="String(item.itemId)">
                <td>{{ item.symbol }} · {{ item.name ?? '—' }}</td>
                <td>{{ item.assetType }}</td>
                <td>{{ item.state ?? (item.resolved ? '已录入' : '候选') }}</td>
                <td>
                  <el-button text size="small" type="danger" @click="removeMember(item)">移除</el-button>
                </td>
              </tr>
              <tr v-if="!members.length"><td colspan="4" class="empty">当前分组暂无成员</td></tr>
            </tbody>
          </table>
        </div>
        <Pager :total="Number(detailResult.total ?? 0)" :page-no="memberPage.pageNo" :page-size="memberPage.pageSize" @change="changeMemberPage" />
      </div>
    </section>

    <el-dialog v-model="groupDialog.visible" :title="groupDialog.editId ? '编辑分组' : '新建分组'" width="420px">
      <el-form label-width="72px">
        <el-form-item label="名称"><el-input v-model="groupDialog.name" maxlength="32" /></el-form-item>
        <el-form-item label="排序"><el-input-number v-model="groupDialog.sortNo" :min="0" :max="999" /></el-form-item>
      </el-form>
      <template #footer><el-button type="primary" @click="saveGroup">保存</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import Pager from '../components/Pager.vue';
import { assetApi, personalApi } from '../api/endpoints';
import { errorMessage as getErrorMessage, formatDateTime, toArray, toRecord } from '../utils/format';

const loading = ref(false);
const searching = ref(false);
const errorMessage = ref('');
const groupsResult = ref<Record<string, any>>({});
const detailResult = ref<Record<string, any>>({});
const selectedGroupId = ref<number | null>(null);
const searchKeyword = ref('');
const searchResults = ref<Record<string, any>[]>([]);
const selectedCandidates = ref<string[]>([]);
const memberPage = reactive({ pageNo: 1, pageSize: 20 });
const groupDialog = reactive<{ visible: boolean; editId: number | null; name: string; sortNo: number }>({
  visible: false, editId: null, name: '', sortNo: 0
});

const groups = computed(() => toArray<Record<string, any>>(groupsResult.value.items));
const members = computed(() => toArray<Record<string, any>>(detailResult.value.items));
const selectedGroupName = computed(() => groups.value.find(item => Number(item.id) === selectedGroupId.value)?.name ?? '未选择');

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

async function selectGroup(item: Record<string, any>): Promise<void> {
  selectedGroupId.value = Number(item.id);
  memberPage.pageNo = 1;
  await loadDetail();
}

async function loadDetail(): Promise<void> {
  if (!selectedGroupId.value) {
    detailResult.value = {};
    return;
  }
  detailResult.value = await personalApi.favorite(selectedGroupId.value, { ...memberPage });
}

function changeMemberPage(page: number): void {
  memberPage.pageNo = page;
  void loadDetail();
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

async function searchCatalog(): Promise<void> {
  if (!searchKeyword.value.trim()) {
    ElMessage.warning('请输入搜索关键字');
    return;
  }
  searching.value = true;
  try {
    const result = await assetApi.catalog({
      q: searchKeyword.value.trim(),
      pageNo: 1,
      pageSize: 50,
      type: '',
      state: ''
    });
    searchResults.value = toArray<Record<string, any>>(result.items);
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
    await loadDetail();
    await loadGroups();
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '成员添加失败'));
  }
}

async function removeMember(item: Record<string, any>): Promise<void> {
  if (!selectedGroupId.value) return;
  try {
    await personalApi.removeFavoriteItem(selectedGroupId.value, Number(item.itemId));
    await loadDetail();
    await loadGroups();
  } catch (error) {
    ElMessage.error(getErrorMessage(error, '成员移除失败'));
  }
}

onMounted(() => {
  void loadGroups();
});
</script>

<style scoped>
tr.selected td { background: #edf2f7; }
</style>

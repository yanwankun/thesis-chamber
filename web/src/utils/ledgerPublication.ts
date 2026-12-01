import { ElMessage } from 'element-plus';
import { ledgerApi } from '../api/endpoints';
import { errorMessage, toRecord } from './format';
import { notifyLedgerBatchPending, notifyLedgerRefreshed } from './events';

async function waitForPublication(batchId: number | string, onPublished?: () => void): Promise<void> {
  for (let attempt = 0; attempt < 60; attempt += 1) {
    await new Promise(resolve => window.setTimeout(resolve, 1000));
    try {
      const batch = await ledgerApi.batchResult(batchId);
      if (batch.state === 'PUBLISHED') {
        notifyLedgerRefreshed(batchId);
        onPublished?.();
        ElMessage.success('账本新版本已发布');
        return;
      }
      if (batch.state === 'FAILED') {
        ElMessage.error('账本重算失败，请在流水页查看批次详情');
        return;
      }
    } catch (error) {
      ElMessage.warning(errorMessage(error, '批次状态查询失败，请在流水页重试'));
      return;
    }
  }
  ElMessage.warning('账本仍在重算，请在流水页查看批次状态');
}

/** 202 只登记批次，继续显示旧版本；发布完成后再通知各页读取新版本。 */
export function trackLedgerPublication(
  result: Record<string, unknown>, publishedMessage: string, onPublished?: () => void
): boolean {
  const status = String(result.recomputeStatus ?? 'PUBLISHED');
  const rawId = result.batchId ?? toRecord(result.batch).id;
  const batchId = typeof rawId === 'string' || typeof rawId === 'number' ? rawId : undefined;
  if (status === 'PUBLISHED') {
    ElMessage.success(publishedMessage);
    notifyLedgerRefreshed(batchId);
    onPublished?.();
    return true;
  }
  ElMessage.success('已登记批次，后台重算中；当前显示上次发布的数据');
  if (batchId === undefined) {
    ElMessage.warning('未返回批次 ID，请刷新流水页确认发布状态');
    return false;
  }
  notifyLedgerBatchPending(batchId);
  void waitForPublication(batchId, onPublished);
  return false;
}

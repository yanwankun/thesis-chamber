import { ref } from 'vue';
import { securityApi } from '../api/endpoints';
import {
  clearStoredPrivacyToken,
  getStoredPrivacyToken,
  setStoredPrivacyToken
} from '../api/client';
import { notifyLedgerRefreshed } from '../utils/events';

/** 私密模式单一状态源：侧边栏、设置页与现金页共用，避免多处 ref 不同步。 */
const privacyMode = ref(Boolean(getStoredPrivacyToken()));
const configured = ref(false);
/** 服务端状态校准完成前不渲染受保护菜单，避免过期 token 造成短暂误显示。 */
const ready = ref(false);

/** 以服务端 status 为准校准（隐私 token 30 分钟过期后本地 localStorage 仍可能残留）。 */
async function refresh(): Promise<boolean> {
  try {
    const status = await securityApi.status();
    configured.value = status.configured === true;
    privacyMode.value = status.privacyMode === true;
    if (!privacyMode.value && getStoredPrivacyToken()) clearStoredPrivacyToken();
    return true;
  } catch {
    // 网络失败不等于 token 过期，保留本地状态；成功响应中的 privacyMode 才是降级依据。
    return false;
  } finally {
    ready.value = true;
  }
}

async function enter(password: string): Promise<void> {
  const result = await securityApi.verify({ password });
  if (!result || typeof result.privacyToken !== 'string') {
    throw new Error('未取得私密模式凭证');
  }
  setStoredPrivacyToken(result.privacyToken);
  privacyMode.value = true;
  notifyLedgerRefreshed();
}

function exit(): void {
  clearStoredPrivacyToken();
  privacyMode.value = false;
  notifyLedgerRefreshed();
}

export const privacyStore = {
  privacyMode,
  configured,
  ready,
  refresh,
  enter,
  exit
};

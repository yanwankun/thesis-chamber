import { reactive } from 'vue';
import { authApi, type LoginResult } from '../api/auth';
import type { AuthUser } from '../api/types';
import { clearStoredPrivacyToken, clearStoredSession, getStoredToken, getStoredUser, setStoredSession } from '../api/client';

interface AuthState {
  token: string | null;
  user: AuthUser | null;
  restoring: boolean;
}

export const authState = reactive<AuthState>({
  token: getStoredToken(),
  user: getStoredUser<AuthUser>(),
  restoring: false
});

export function homeRouteForRole(role: string | undefined): string {
  return role === 'ADMIN' ? '/admin' : '/overview';
}

export function setSession(result: LoginResult): void {
  authState.token = result.token;
  authState.user = result.user;
  setStoredSession(result.token, result.user);
}

export function clearSession(): void {
  authState.token = null;
  authState.user = null;
  clearStoredSession();
  clearStoredPrivacyToken();
}

export async function login(username: string, password: string): Promise<LoginResult> {
  const result = await authApi.login({ username, password });
  setSession(result);
  return result;
}

export async function logout(): Promise<void> {
  try {
    await authApi.logout();
  } finally {
    clearSession();
  }
}

/** 修改口令会使 token_version 递增，旧 JWT 立即失效；这里用新口令换新会话。 */
export async function changePasswordAndLogin(
  username: string,
  oldPassword: string,
  newPassword: string
): Promise<LoginResult> {
  await authApi.changePassword({ oldPassword, newPassword });
  clearSession();
  return login(username, newPassword);
}

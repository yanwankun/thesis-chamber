import type { ApiEnvelope, JsonBody, QueryValue } from './types';

export class ApiError extends Error {
  readonly code: number;
  readonly httpStatus: number;
  readonly traceId: string;
  readonly data: unknown;

  constructor(message: string, options: {
    code?: number;
    httpStatus?: number;
    traceId?: string;
    data?: unknown;
  } = {}) {
    super(message);
    this.name = 'ApiError';
    this.code = options.code ?? 1002;
    this.httpStatus = options.httpStatus ?? 0;
    this.traceId = options.traceId ?? '';
    this.data = options.data ?? null;
  }

  get isSessionError(): boolean {
    return this.httpStatus === 401 || this.code === 2003;
  }
}

const TOKEN_KEY = 'chamber.auth.token';
const PRIVACY_TOKEN_KEY = 'chamber.auth.privacyToken';
const USER_KEY = 'chamber.auth.user';
const API_BASE = (import.meta.env.VITE_API_BASE_URL as string | undefined) ?? '/api/v1';
const REQUEST_TIMEOUT_MS = 30_000;

export function getStoredToken(): string | null {
  return window.localStorage.getItem(TOKEN_KEY);
}

export function setStoredSession(token: string, user: unknown): void {
  window.localStorage.setItem(TOKEN_KEY, token);
  window.localStorage.setItem(USER_KEY, JSON.stringify(user));
}

export function clearStoredSession(): void {
  window.localStorage.removeItem(TOKEN_KEY);
  window.localStorage.removeItem(USER_KEY);
  window.localStorage.removeItem(PRIVACY_TOKEN_KEY);
}

/** 私密模式 token 存取。 */
export function getStoredPrivacyToken(): string | null {
  return window.localStorage.getItem(PRIVACY_TOKEN_KEY);
}

export function setStoredPrivacyToken(token: string): void {
  window.localStorage.setItem(PRIVACY_TOKEN_KEY, token);
}

export function clearStoredPrivacyToken(): void {
  window.localStorage.removeItem(PRIVACY_TOKEN_KEY);
}

export function getStoredUser<T>(): T | null {
  const raw = window.localStorage.getItem(USER_KEY);
  if (!raw) return null;
  try {
    return JSON.parse(raw) as T;
  } catch {
    return null;
  }
}

export function buildQuery(params: Record<string, QueryValue>): string {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') {
      search.append(key, String(value));
    }
  }
  const query = search.toString();
  return query ? '?' + query : '';
}

async function parseEnvelope<T>(response: Response): Promise<ApiEnvelope<T> | null> {
  const text = await response.text();
  if (!text) return null;
  try {
    return JSON.parse(text) as ApiEnvelope<T>;
  } catch {
    return null;
  }
}

function notifySessionExpired(error: ApiError): void {
  if (error.isSessionError) {
    window.dispatchEvent(new CustomEvent('chamber:session-expired', { detail: error }));
  }
}

export async function apiRequest<T>(
  path: string,
  options: {
    method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
    body?: JsonBody;
    query?: Record<string, QueryValue>;
    headers?: Record<string, string>;
    timeoutMs?: number;
  } = {}
): Promise<T> {
  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), options.timeoutMs ?? REQUEST_TIMEOUT_MS);
  const token = getStoredToken();
  const headers: Record<string, string> = {
    Accept: 'application/json',
    ...options.headers
  };
  if (token) headers.Authorization = 'Bearer ' + token;
  const privacyToken = getStoredPrivacyToken();
  if (privacyToken) headers['X-Privacy-Token'] = privacyToken;
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';

  let response: Response;
  try {
    response = await fetch(API_BASE + path + buildQuery(options.query ?? {}), {
      method: options.method ?? 'GET',
      headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      signal: controller.signal
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw new ApiError('请求超时，请稍后重试', { code: 1002 });
    }
    throw new ApiError('网络不可用或服务未启动', { code: 1002 });
  } finally {
    window.clearTimeout(timer);
  }

  const envelope = await parseEnvelope<T>(response);
  if (envelope && envelope.code === 0) {
    return envelope.data as T;
  }

  const error = new ApiError(
    envelope?.message ?? '服务响应格式不正确',
    {
      code: envelope?.code ?? (response.ok ? 1002 : response.status),
      httpStatus: response.status,
      traceId: envelope?.traceId ?? '',
      data: envelope?.data ?? null
    }
  );
  notifySessionExpired(error);
  throw error;
}

export const api = {
  get<T>(path: string, query?: Record<string, QueryValue>): Promise<T> {
    return apiRequest<T>(path, { method: 'GET', query });
  },
  post<T>(path: string, body?: JsonBody, headers?: Record<string, string>): Promise<T> {
    return apiRequest<T>(path, { method: 'POST', body, headers });
  },
  put<T>(path: string, body?: JsonBody, headers?: Record<string, string>): Promise<T> {
    return apiRequest<T>(path, { method: 'PUT', body, headers });
  },
  del<T>(path: string): Promise<T> {
    return apiRequest<T>(path, { method: 'DELETE' });
  }
};

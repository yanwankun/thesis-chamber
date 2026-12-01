export interface ApiEnvelope<T> {
  code: number;
  message: string;
  data: T | null;
  traceId: string;
}

export interface AuthUser {
  id: number;
  username: string;
  role: 'USER' | 'ADMIN';
  status: string;
  mustChangePwd: boolean;
}

export type QueryValue = string | number | boolean | null | undefined;
export type JsonBody = Record<string, unknown>;

import { api } from './client';
import type { AuthUser, JsonBody } from './types';

export interface LoginResult {
  token: string;
  expiresIn: number;
  user: AuthUser;
}

export interface RegisterResult {
  id: number;
  username: string;
  role: string;
  status: string;
}

export interface BootstrapStatus {
  bootstrapRequired: boolean;
}

export interface BootstrapAdminResult {
  id: number;
  role: string;
  status: string;
}

export const authApi = {
  bootstrapStatus: () => api.get<BootstrapStatus>('/auth/bootstrap/status'),
  bootstrapAdmin: (body: JsonBody) => api.post<BootstrapAdminResult>('/auth/bootstrap/admin', body),
  register: (body: JsonBody) => api.post<RegisterResult>('/auth/register', body),
  login: (body: JsonBody) => api.post<LoginResult>('/auth/login', body),
  me: () => api.get<AuthUser>('/auth/me'),
  logout: () => api.post<unknown>('/auth/logout'),
  changePassword: (body: JsonBody) => api.post<unknown>('/auth/password', body)
};

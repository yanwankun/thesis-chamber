import { api } from './client';
import type { JsonBody, QueryValue } from './types';

type Query = Record<string, QueryValue>;

export const assetApi = {
  list: (query: Query) => api.get<Record<string, unknown>>('/assets', query),
  detail: (id: number | string) => api.get<Record<string, unknown>>('/assets/' + id),
  create: (body: JsonBody) => api.post<Record<string, unknown>>('/assets', body),
  update: (id: number | string, body: JsonBody) => api.put<Record<string, unknown>>('/assets/' + id, body),
  disable: (id: number | string) => api.del<null>('/assets/' + id),
  catalog: (query: Query = {}) => api.get<Record<string, unknown>>('/catalog', query),
  saveCatalogOrder: (body: JsonBody) => api.put<Record<string, unknown>>('/catalog/order', body),
  livePrices: (body: JsonBody) => api.post<Record<string, unknown>>('/market/live-prices', body)
};

export const cashApi = {
  list: () => api.get<Record<string, unknown>>('/cash-accounts'),
  unlockTransfer: (id: number | string, body: JsonBody, idempotencyKey: string) =>
    api.post<Record<string, unknown>>('/cash-accounts/' + id + '/unlock-transfer', body, { 'Idempotency-Key': idempotencyKey }),
  create: (body: JsonBody, idempotencyKey: string) =>
    api.post<Record<string, unknown>>('/cash-accounts', body, { 'Idempotency-Key': idempotencyKey }),
  update: (id: number | string, body: JsonBody) =>
    api.put<Record<string, unknown>>('/cash-accounts/' + id, body),
  dailyFlow: (id: number | string, query: Query) =>
    api.get<Record<string, unknown>>('/cash-accounts/' + id + '/daily-flow', query),
  currencies: () => api.get<Record<string, unknown>>('/fx-currencies'),
  rates: (query: Query) => api.get<Record<string, unknown>>('/fx-rates', query)
};

export const dashboardApi = {
  summary: () => api.get<Record<string, unknown>>('/dashboard/summary'),
  pnlDetail: (date: string) => api.get<Record<string, unknown>>('/dashboard/pnl-detail', { date }),
  curves: (query: Query) => api.get<Record<string, unknown>>('/curves', query),
  operations: (query: Query = {}) => api.get<Record<string, unknown>>('/operations', query),
  returnsSummary: (query: Query = {}) => api.get<Record<string, unknown>>('/returns/summary', query),
  attribution: (query: Query) => api.get<Record<string, unknown>>('/returns/attribution', query),
  assetSummary: (query: Query) => api.get<Record<string, unknown>>('/returns/asset-summary', query)
};

export const ledgerApi = {
  entries: (query: Query = {}) => api.get<Record<string, unknown>>('/ledger/entries', query),
  detail: (source: string, id: number | string) =>
    api.get<Record<string, unknown>>('/ledger/entries/' + source + '/' + id),
  createTrade: (body: JsonBody, idempotencyKey: string) =>
    api.post<Record<string, unknown>>('/trades', body, { 'Idempotency-Key': idempotencyKey }),
  amendTrade: (id: number | string, body: JsonBody, ifMatch?: string) =>
    api.put<Record<string, unknown>>('/trades/' + id, body, ifMatch ? { 'If-Match': ifMatch } : undefined),
  reverseTrade: (id: number | string, body: JsonBody, idempotencyKey: string) =>
    api.post<Record<string, unknown>>('/trades/' + id + '/reverse', body, { 'Idempotency-Key': idempotencyKey }),
  createCashFlow: (body: JsonBody, idempotencyKey: string) =>
    api.post<Record<string, unknown>>('/cash-flows', body, { 'Idempotency-Key': idempotencyKey }),
  amendCashFlow: (id: number | string, body: JsonBody, ifMatch?: string) =>
    api.put<Record<string, unknown>>('/cash-flows/' + id, body, ifMatch ? { 'If-Match': ifMatch } : undefined),
  reverseCashFlow: (id: number | string, body: JsonBody, idempotencyKey: string) =>
    api.post<Record<string, unknown>>('/cash-flows/' + id + '/reverse', body, { 'Idempotency-Key': idempotencyKey }),
  batch: (body: JsonBody, idempotencyKey: string) =>
    api.post<Record<string, unknown>>('/ledger/entries/batch', body, { 'Idempotency-Key': idempotencyKey }),
  batchResult: (batchId: number | string) => api.get<Record<string, unknown>>('/ledger/batches/' + batchId),
  calibrationContext: () => api.get<Record<string, unknown>>('/ledger/calibration-context'),
  calibrate: (body: JsonBody, idempotencyKey: string, ifMatch?: string) =>
    api.post<Record<string, unknown>>('/ledger/calibrate', body, {
      'Idempotency-Key': idempotencyKey,
      ...(ifMatch ? { 'If-Match': ifMatch } : {})
    }),
revertCalibration: (batchId: number | string, idempotencyKey: string) =>
    api.post<Record<string, unknown>>('/ledger/calibrate/' + batchId + '/revert', undefined, {
      'Idempotency-Key': idempotencyKey
    }),
  precheck: (method: string, path: string, body: JsonBody) =>
    api.post<Record<string, unknown>>('/ledger/precheck', { method, path, body })
};

export const securityApi = {
  status: () => api.get<Record<string, unknown>>('/auth/security-password/status'),
  setup: (body: JsonBody) => api.post<null>('/auth/security-password/setup', body),
  change: (body: JsonBody) => api.post<null>('/auth/security-password/change', body),
  reset: (body: JsonBody) => api.post<null>('/auth/security-password/reset', body),
  verify: (body: JsonBody) =>
    api.post<Record<string, unknown>>('/auth/security-password/verify', body)
};

export const marketApi = {
  search: (query: Query) => api.get<Record<string, unknown>>('/market/instruments/search', query),
  kline: (query: Query) => api.get<Record<string, unknown>>('/market/kline', query),
  orderBook: (query: Query) => api.get<Record<string, unknown>>('/market/orderbook', query),
  liveQuote: (query: Query) => api.get<Record<string, unknown>>('/market/live-quote', query)
};

export const personalApi = {
  favorites: () => api.get<Record<string, unknown>>('/favorites'),
  createFavorite: (body: JsonBody) => api.post<Record<string, unknown>>('/favorites', body),
  favorite: (id: number | string, query: Query = {}) =>
    api.get<Record<string, unknown>>('/favorites/' + id, query),
  updateFavorite: (id: number | string, body: JsonBody) =>
    api.put<Record<string, unknown>>('/favorites/' + id, body),
  deleteFavorite: (id: number | string) => api.del<null>('/favorites/' + id),
  addFavoriteItems: (id: number | string, body: JsonBody) =>
    api.post<Record<string, unknown>>('/favorites/' + id + '/items', body),
  removeFavoriteItem: (id: number | string, itemId: number | string) =>
    api.del<null>('/favorites/' + id + '/items/' + itemId),
  watchItems: () => api.get<Record<string, unknown>>('/watch-items'),
  replaceWatchItems: (body: JsonBody) => api.put<Record<string, unknown>>('/watch-items', body)
};

export const adminApi = {
  users: (query: Query = {}) => api.get<Record<string, unknown>>('/admin/users', query),
  userAction: (id: number | string, action: string, body: JsonBody = { reason: '' }) =>
    api.post<Record<string, unknown>>('/admin/users/' + id + '/' + action, body),
  auditLogs: (query: Query = {}) => api.get<Record<string, unknown>>('/admin/audit-logs', query),
  registrationConfig: () => api.get<Record<string, unknown>>('/admin/config/registration'),
  dataSource: () => api.get<Record<string, unknown>>('/admin/config/datasources'),
  updateDataSource: (body: JsonBody) =>
    api.put<Record<string, unknown>>('/admin/config/datasources', body),
  valuationStatus: () => api.get<Record<string, unknown>>('/admin/valuation/status'),
  recalculate: (body: JsonBody) => api.post<Record<string, unknown>>('/admin/valuation/recalculate', body),
  alerts: (query: Query = {}) => api.get<Record<string, unknown>>('/admin/alerts', query),
  currencies: () => api.get<Record<string, unknown>>('/admin/fx-currencies'),
  createCurrency: (body: JsonBody) => api.post<Record<string, unknown>>('/admin/fx-currencies', body),
  updateCurrency: (code: string, body: JsonBody) =>
    api.put<Record<string, unknown>>('/admin/fx-currencies/' + code, body),
  deleteCurrency: (code: string) => api.del<null>('/admin/fx-currencies/' + code),
  syncFxRates: (body: JsonBody) => api.post<Record<string, unknown>>('/admin/fx-rates/sync', body),
  upsertManualFxRate: (code: string, date: string, body: JsonBody) =>
    api.put<Record<string, unknown>>('/admin/fx-rates/' + code + '/' + date, body)
};


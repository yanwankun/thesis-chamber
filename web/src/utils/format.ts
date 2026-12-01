const MISSING = '—';

/** API 使用无时区的本地日历日期，不能从 UTC ISO 字符串截取。 */
export function localDate(date = new Date()): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

export function localDateDaysAgo(days: number): string {
  const date = new Date();
  date.setDate(date.getDate() - days);
  return localDate(date);
}

export function localDateTimeInput(date = new Date()): string {
  return `${localDate(date)}T${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}:${String(date.getSeconds()).padStart(2, '0')}`;
}

function decimal(value: unknown): number | null {
  if (value === null || value === undefined || value === '' || value === 'null') return null;
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : null;
}

export function formatNumber(value: unknown, digits = 2, fallback = MISSING): string {
  const parsed = decimal(value);
  if (parsed === null) return fallback;
  return parsed.toLocaleString('zh-CN', {
    minimumFractionDigits: digits,
    maximumFractionDigits: digits
  });
}

export function formatMoney(value: unknown, currency?: unknown): string {
  const code = currency == null ? '' : String(currency) + ' ';
  return code + formatNumber(value, 2);
}

export function formatQty(value: unknown): string {
  return formatNumber(value, 2);
}

export function formatPercent(value: unknown, digits = 2): string {
  const parsed = decimal(value);
  if (parsed === null) return MISSING;
  return (parsed * 100).toLocaleString('zh-CN', {
    minimumFractionDigits: digits,
    maximumFractionDigits: digits
  }) + '%';
}

export function formatDateTime(value: unknown): string {
  if (value === null || value === undefined || value === '') return MISSING;
  const raw = String(value);
  const date = new Date(raw);
  if (Number.isNaN(date.getTime())) return raw;
  return date.toLocaleString('zh-CN', { hour12: false });
}

export function formatDate(value: unknown): string {
  if (value === null || value === undefined || value === '') return MISSING;
  const raw = String(value);
  const date = new Date(raw);
  if (Number.isNaN(date.getTime())) return raw;
  return date.toLocaleDateString('zh-CN');
}

export function formatBoolean(value: unknown, truthy = '是', falsy = '否'): string {
  if (value === null || value === undefined) return MISSING;
  return value === true || value === 1 || value === 'true' ? truthy : falsy;
}

export function toArray<T = Record<string, unknown>>(value: unknown): T[] {
  return Array.isArray(value) ? value as T[] : [];
}

export function toRecord(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value)
    ? value as Record<string, unknown>
    : {};
}

export function field<T = unknown>(value: unknown, key: string, fallback: T): T {
  const record = toRecord(value);
  const result = record[key];
  return (result === null || result === undefined ? fallback : result) as T;
}

export function errorMessage(error: unknown, fallback = '操作失败'): string {
  if (error instanceof Error && error.message) {
    const maybeTrace = error as { traceId?: string };
    return maybeTrace.traceId ? error.message + '（traceId: ' + maybeTrace.traceId + '）' : error.message;
  }
  return fallback;
}

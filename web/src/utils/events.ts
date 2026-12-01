export const LEDGER_REFRESHED = 'chamber:ledger-refreshed';
export const LEDGER_BATCH_PENDING = 'chamber:ledger-batch-pending';

export function notifyLedgerRefreshed(batchId?: number | string): void {
  window.dispatchEvent(new CustomEvent(LEDGER_REFRESHED, { detail: batchId }));
}

export function notifyLedgerBatchPending(batchId: number | string): void {
  window.dispatchEvent(new CustomEvent(LEDGER_BATCH_PENDING, { detail: batchId }));
}

export function onLedgerRefreshed(handler: () => void): () => void {
  window.addEventListener(LEDGER_REFRESHED, handler);
  return () => window.removeEventListener(LEDGER_REFRESHED, handler);
}

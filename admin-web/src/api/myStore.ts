import { type ApiClient, jsonBody } from './client.ts'

/** Prefix of every voucher QR code that Traveler issues. */
export const VOUCHER_PREFIX = 'TRVV1.'

export interface RedeemedVoucher {
  voucherId: string
  rewardTitle: string
  pointsSpent: number
  issuedAt: string
  usedAt: string
}

/**
 * Marks the voucher with this QR code as used, for the partner's own store.
 * The same idempotency key makes a retry of a lost answer give the first answer again.
 */
export function redeemVoucher(api: ApiClient, qrToken: string, idempotencyKey: string, signal?: AbortSignal) {
  const init = jsonBody('POST', { qrToken })
  return api.json<RedeemedVoucher>('/admin/my-store/vouchers/redeem', {
    ...init,
    headers: { ...(init.headers as Record<string, string>), 'Idempotency-Key': idempotencyKey },
    signal,
  })
}

export interface RewardStatistics {
  rewardId: string
  title: string
  redemptions: number
  pointsSpent: number
}

export interface DayStatistics {
  day: string
  redemptions: number
}

export interface StoreStatistics {
  from: string
  to: string
  rewards: RewardStatistics[]
  days: DayStatistics[]
}

/** Aggregated redemptions of the partner's own store, for dates as YYYY-MM-DD. */
export function getStoreStatistics(api: ApiClient, from: string, to: string, signal?: AbortSignal) {
  const query = new URLSearchParams({ from, to })
  return api.json<StoreStatistics>(`/admin/my-store/statistics?${query}`, { signal })
}

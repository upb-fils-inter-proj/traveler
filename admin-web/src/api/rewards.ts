import { type ApiClient, jsonBody } from './client.ts'
import type { Partner } from './partners.ts'

export type RewardStatus = 'active' | 'deactivated'

/** A reward as Traveler Administration sees it (read only): the reward and the store it belongs to. */
export interface Reward {
  id: string
  title: string
  description: string
  pointCost: number
  voucherValidDays: number
  availableFrom: string | null
  availableUntil: string | null
  status: RewardStatus
  version: number
  createdAt: string
  updatedAt: string
  partnerId: string
  storeName: string
  storeStatus: 'active' | 'deactivated'
  /** Set once the reward is deactivated. */
  removalReason: string | null
  removedAt: string | null
}

/** The fields a partner admin gives a reward; the store is the one of the signed-in account. */
export interface RewardInput {
  title: string
  description: string
  pointCost: number
  voucherValidDays: number
  availableFrom?: string
  availableUntil?: string
}

/** A reward of the signed-in account's own store. */
export interface PartnerReward {
  rewardId: string
  title: string
  description: string
  pointCost: number
  voucherValidDays: number
  availableFrom: string | null
  availableUntil: string | null
  rewardStatus: RewardStatus
  assignmentStatus: 'active' | 'removed'
  removalReason: string | null
  removedAt: string | null
}

export interface Removal {
  rewardId: string
  rewardTitle: string
  partnerId: string
  storeName: string
  reason: string
  removedAt: string
  /**
   * The account that removed it. All fields are null when the removal was automatic (the migration
   * to store-owned rewards); older removals can have been made by a partner or Traveler Administration.
   */
  removedBy: { id: string | null; email: string | null; role: 'partner' | 'partner_admin' | 'traveler_admin' | null }
}

/** The shortest removal reason the API accepts, after trimming. */
export const REASON_MIN = 10
export const REASON_MAX = 1000

const REWARDS = '/admin/rewards'

/** Every reward with its store, for Traveler Administration (read only). */
export async function listRewards(
  api: ApiClient,
  includeDeactivated: boolean,
  signal?: AbortSignal,
): Promise<Reward[]> {
  const body = await api.json<{ items: Reward[] }>(
    `${REWARDS}?includeDeactivated=${includeDeactivated}`,
    { signal },
  )
  return body.items
}

export async function listRemovals(
  api: ApiClient,
  filters: { partnerId?: string; rewardId?: string } = {},
  signal?: AbortSignal,
): Promise<Removal[]> {
  const query = new URLSearchParams()
  if (filters.partnerId) query.set('partnerId', filters.partnerId)
  if (filters.rewardId) query.set('rewardId', filters.rewardId)
  const suffix = query.size > 0 ? `?${query.toString()}` : ''
  const body = await api.json<{ items: Removal[] }>(`/admin/reward-removals${suffix}`, { signal })
  return body.items
}

/** The partner's own store. */
export function getMyStore(api: ApiClient, signal?: AbortSignal) {
  return api.json<Partner>('/admin/my-store', { signal })
}

export async function listMyRewards(api: ApiClient, signal?: AbortSignal): Promise<PartnerReward[]> {
  const body = await api.json<{ items: PartnerReward[] }>(MY_REWARDS, { signal })
  return body.items
}

const MY_REWARDS = '/admin/my-store/rewards'

function myRewardUrl(rewardId: string): string {
  return `${MY_REWARDS}/${encodeURIComponent(rewardId)}`
}

export function createMyReward(api: ApiClient, input: RewardInput) {
  return api.json<PartnerReward>(MY_REWARDS, jsonBody('POST', input))
}

export function updateMyReward(api: ApiClient, rewardId: string, input: RewardInput) {
  return api.json<PartnerReward>(myRewardUrl(rewardId), jsonBody('PUT', input))
}

/** Deactivates the reward with a reason; the vouchers already issued stay valid. */
export function removeMyReward(api: ApiClient, rewardId: string, reason: string) {
  return api.json<PartnerReward>(`${myRewardUrl(rewardId)}/removal`, jsonBody('POST', { reason }))
}

import { type ApiClient, jsonBody } from './client.ts'
import type { Partner } from './partners.ts'

export type RewardStatus = 'active' | 'deactivated'

export interface RewardAssignment {
  partnerId: string
  storeName: string
  partnerStatus: 'active' | 'deactivated'
  status: 'active' | 'removed'
  removalReason: string | null
  removedAt: string | null
  removedBy: string | null
}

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
  assignments: RewardAssignment[]
}

export interface RewardInput {
  title: string
  description: string
  pointCost: number
  voucherValidDays: number
  availableFrom?: string
  availableUntil?: string
}

export interface CreateRewardInput extends RewardInput {
  partnerIds: string[]
}

/** A reward as a partner sees it at its own store. */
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
  removedBy: { id: string; email: string; role: 'partner' | 'traveler_admin' }
}

/** The shortest removal reason the API accepts, after trimming. */
export const REASON_MIN = 10
export const REASON_MAX = 1000

const REWARDS = '/admin/rewards'

function rewardUrl(id: string): string {
  return `${REWARDS}/${encodeURIComponent(id)}`
}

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

export function createReward(api: ApiClient, input: CreateRewardInput) {
  return api.json<Reward>(REWARDS, jsonBody('POST', input))
}

export function updateReward(api: ApiClient, id: string, input: RewardInput) {
  return api.json<Reward>(rewardUrl(id), jsonBody('PUT', input))
}

export function setRewardStatus(api: ApiClient, id: string, status: RewardStatus) {
  return api.json<Reward>(`${rewardUrl(id)}/status`, jsonBody('PUT', { status }))
}

export function assignStores(api: ApiClient, id: string, partnerIds: string[]) {
  return api.json<Reward>(`${rewardUrl(id)}/assignments`, jsonBody('POST', { partnerIds }))
}

export function removeStore(api: ApiClient, id: string, partnerId: string, reason: string) {
  return api.json<Reward>(
    `${rewardUrl(id)}/assignments/${encodeURIComponent(partnerId)}/removal`,
    jsonBody('POST', { reason }),
  )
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
  const body = await api.json<{ items: PartnerReward[] }>('/admin/my-store/rewards', { signal })
  return body.items
}

export function removeMyReward(api: ApiClient, rewardId: string, reason: string) {
  return api.json<PartnerReward>(
    `/admin/my-store/rewards/${encodeURIComponent(rewardId)}/removal`,
    jsonBody('POST', { reason }),
  )
}

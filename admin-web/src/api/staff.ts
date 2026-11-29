import type { StaffRole } from '../sections.ts'
import { type ApiClient, jsonBody } from './client.ts'

export type StaffStatus = 'active' | 'deactivated'

/** The roles in the order of the role selects. */
export const STAFF_ROLES: readonly StaffRole[] = ['city_admin', 'partner', 'traveler_admin']

export interface StaffAccount {
  id: string
  email: string
  /** Comes from authentik, so it is null when the authentik user is missing. */
  name: string | null
  role: StaffRole
  status: StaffStatus
  twoFactorRequired: boolean
  createdAt: string
  lastLoginAt: string | null
}

export interface StaffInput {
  email: string
  name: string
  role: StaffRole
}

/** A created account with its one-time setup link. */
export interface CreatedStaff {
  account: StaffAccount
  setupLink: string
}

const STAFF = '/admin/staff'

function staffUrl(id: string): string {
  return `${STAFF}/${encodeURIComponent(id)}`
}

export async function listStaff(
  api: ApiClient,
  includeDeactivated: boolean,
  signal?: AbortSignal,
): Promise<StaffAccount[]> {
  const body = await api.json<{ items: StaffAccount[] }>(
    `${STAFF}?includeDeactivated=${includeDeactivated}`,
    { signal },
  )
  return body.items
}

export function createStaff(api: ApiClient, input: StaffInput) {
  return api.json<CreatedStaff>(STAFF, jsonBody('POST', input))
}

export function changeStaffRole(api: ApiClient, id: string, role: StaffRole) {
  return api.json<StaffAccount>(`${staffUrl(id)}/role`, jsonBody('PUT', { role }))
}

export function setStaffStatus(api: ApiClient, id: string, status: StaffStatus) {
  return api.json<StaffAccount>(`${staffUrl(id)}/status`, jsonBody('PUT', { status }))
}

export async function createSetupLink(api: ApiClient, id: string): Promise<string> {
  const body = await api.json<{ setupLink: string }>(`${staffUrl(id)}/setup-link`, {
    method: 'POST',
  })
  return body.setupLink
}

import { type ApiClient, jsonBody } from './client.ts'
import type { LatLon } from './attractions.ts'

export type PartnerStatus = 'active' | 'deactivated'

export interface Partner {
  id: string
  storeName: string
  address: string
  location: LatLon
  contactEmail: string
  status: PartnerStatus
  /** The staff accounts of the store: partners and partner admins. */
  staff: PartnerStaff[]
  createdAt: string
}

export interface PartnerStaff {
  id: string
  email: string
  role: 'partner' | 'partner_admin'
  status: 'active' | 'deactivated'
}

export interface PartnerInput {
  storeName: string
  address: string
  location: LatLon
  /** Optional when onboarding (the account email is used), required when editing. */
  contactEmail?: string
}

/** A new store comes with its first partner admin. More accounts are added on the staff page. */
export interface PartnerOnboardingInput extends PartnerInput {
  newAccount: { email: string; name: string }
}

/** A created store, with the one-time setup link of its first partner admin. */
export interface OnboardedPartner {
  partner: Partner
  setupLink: string
}

const PARTNERS = '/admin/partners'

function partnerUrl(id: string): string {
  return `${PARTNERS}/${encodeURIComponent(id)}`
}

export async function listPartners(
  api: ApiClient,
  includeDeactivated: boolean,
  signal?: AbortSignal,
): Promise<Partner[]> {
  const body = await api.json<{ items: Partner[] }>(
    `${PARTNERS}?includeDeactivated=${includeDeactivated}`,
    { signal },
  )
  return body.items
}

export function createPartner(api: ApiClient, input: PartnerOnboardingInput) {
  return api.json<OnboardedPartner>(PARTNERS, jsonBody('POST', input))
}

export function updatePartner(api: ApiClient, id: string, input: PartnerInput) {
  return api.json<Partner>(partnerUrl(id), jsonBody('PUT', input))
}

export function setPartnerStatus(api: ApiClient, id: string, status: PartnerStatus) {
  return api.json<Partner>(`${partnerUrl(id)}/status`, jsonBody('PUT', { status }))
}

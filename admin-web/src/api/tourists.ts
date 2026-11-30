import { type ApiClient, jsonBody } from './client.ts'

/** profile_pending: signed up, profile not completed yet. */
export type TouristStatus = 'profile_pending' | 'active' | 'deactivated'

/** The minimum the API returns about a tourist. Name and phone are null until the profile is done. */
export interface Tourist {
  id: string
  firstName: string | null
  lastName: string | null
  /** All digits hidden except the last three. */
  phoneMasked: string | null
  status: TouristStatus
  createdAt: string
  lastLoginAt: string | null
}

export interface TouristPage {
  items: Tourist[]
  /** Counted from 0. */
  page: number
  size: number
  total: number
  totalPages: number
}

export const TOURIST_PAGE_SIZE = 20

const TOURISTS = '/admin/tourists'

export async function listTourists(
  api: ApiClient,
  query: string,
  page: number,
  signal?: AbortSignal,
): Promise<TouristPage> {
  const params = new URLSearchParams()
  if (query.trim() !== '') params.set('query', query.trim())
  params.set('page', String(page))
  params.set('size', String(TOURIST_PAGE_SIZE))
  // S5_API.md names the count `total`; the internal API calls it `totalItems`. Accept both.
  const body = await api.json<{
    items: Tourist[]
    page?: number
    size?: number
    total?: number
    totalItems?: number
    totalPages?: number
  }>(`${TOURISTS}?${params.toString()}`, { signal })
  const size = body.size ?? TOURIST_PAGE_SIZE
  const total = body.total ?? body.totalItems ?? body.items.length
  return {
    items: body.items,
    page: body.page ?? page,
    size,
    total,
    totalPages: body.totalPages ?? Math.ceil(total / size),
  }
}

function touristUrl(id: string, action: 'deactivate' | 'reactivate'): string {
  return `${TOURISTS}/${encodeURIComponent(id)}/${action}`
}

export function deactivateTourist(api: ApiClient, id: string) {
  return api.json<Tourist>(touristUrl(id, 'deactivate'), jsonBody('POST', {}))
}

export function reactivateTourist(api: ApiClient, id: string) {
  return api.json<Tourist>(touristUrl(id, 'reactivate'), jsonBody('POST', {}))
}

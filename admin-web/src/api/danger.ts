import type { Attraction } from './attractions.ts'
import { type ApiClient, jsonBody } from './client.ts'

export const DANGER_MESSAGE_MAX = 500
export const DANGER_RADIUS_MIN = 10
export const DANGER_RADIUS_MAX = 2000
export const DANGER_RADIUS_DEFAULT = 100

export interface DangerInput {
  dangerFlag: boolean
  /** Required (1 to 500 characters) when flagging. */
  dangerMessage?: string
  dangerRadiusM?: number
}

/** immediate: the tourist backend answered; pending: the app gets it from the catalogue within a minute. */
export interface DangerPropagation {
  status: 'immediate' | 'pending'
  affectedTourists: number | null
  pointsAwarded: number | null
}

export interface DangerResult {
  attraction: Attraction
  propagation: DangerPropagation
}

export function setAttractionDanger(api: ApiClient, id: string, input: DangerInput) {
  return api.json<DangerResult>(
    `/admin/attractions/${encodeURIComponent(id)}/danger`,
    jsonBody('PUT', input),
  )
}

import type { ApiClient } from '../api/client.ts'
import type { StaffRole } from '../sections.ts'

/** The parts of the app that can be switched off, as `GET /admin/features` names them. */
export const FEATURE_KEYS = ['scanner', 'danger', 'users', 'staff', 'photos'] as const

export type FeatureKey = (typeof FEATURE_KEYS)[number]

/**
 * Why a feature is off: an administrator switched it off (`maintenance`) or a failing service did
 * (`unavailable`). The server sends nothing more specific.
 */
export type FeatureReason = 'maintenance' | 'unavailable'

export interface FeatureState {
  enabled: boolean
  reason: FeatureReason | null
}

export type FeatureStates = Record<FeatureKey, FeatureState>

/**
 * The roles that use each feature. The banner only names a feature the signed-in role can use, so a
 * partner is not told about the staff accounts.
 */
export const FEATURE_ROLES: Record<FeatureKey, readonly StaffRole[]> = {
  scanner: ['partner', 'partner_admin'],
  danger: ['city_admin', 'traveler_admin'],
  users: ['traveler_admin'],
  staff: ['traveler_admin'],
  photos: ['city_admin', 'traveler_admin'],
}

/** Every feature on: the state before the first answer, and when there is no flag client. */
export function allEnabled(): FeatureStates {
  return Object.fromEntries(
    FEATURE_KEYS.map((key) => [key, { enabled: true, reason: null }]),
  ) as FeatureStates
}

function isFeatureKey(value: unknown): value is FeatureKey {
  return typeof value === 'string' && (FEATURE_KEYS as readonly string[]).includes(value)
}

/** Reads the body of `GET /admin/features`. A key the server does not send stays on; unknown keys are ignored. */
export function parseFeatures(body: unknown): FeatureStates {
  const states = allEnabled()
  const flags = (body as { flags?: unknown } | null)?.flags
  if (!Array.isArray(flags)) return states
  for (const item of flags) {
    const { key, enabled, reason } = (item ?? {}) as Record<string, unknown>
    if (!isFeatureKey(key) || typeof enabled !== 'boolean') continue
    states[key] = {
      enabled,
      reason: enabled ? null : reason === 'maintenance' ? 'maintenance' : 'unavailable',
    }
  }
  return states
}

export async function fetchFeatures(api: ApiClient, signal?: AbortSignal): Promise<FeatureStates> {
  return parseFeatures(await api.json<unknown>('/admin/features', { signal }))
}

/** The features that are off and that this role uses, in a fixed order. */
export function unavailableFor(states: FeatureStates, role: StaffRole): FeatureKey[] {
  return FEATURE_KEYS.filter(
    (key) => !states[key].enabled && FEATURE_ROLES[key].includes(role),
  )
}

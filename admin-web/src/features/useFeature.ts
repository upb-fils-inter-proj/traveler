import { createContext, useContext } from 'react'
import { useTranslation } from 'react-i18next'
import { allEnabled, type FeatureKey, type FeatureStates } from './featureFlags.ts'

interface FeatureFlagsValue {
  states: FeatureStates
  /** The features that are off and that the signed-in role uses (what the banner names). */
  unavailable: FeatureKey[]
}

/** Without a provider (a page on its own) every feature counts as on. */
export const FeatureFlagsContext = createContext<FeatureFlagsValue>({
  states: allEnabled(),
  unavailable: [],
})

export function useFeatureFlags(): FeatureFlagsValue {
  return useContext(FeatureFlagsContext)
}

/**
 * Whether a feature works now and, when it does not, the short reason to show next to the disabled
 * entry point.
 */
export function useFeature(key: FeatureKey): { enabled: boolean; message: string | null } {
  const { t } = useTranslation()
  const state = useFeatureFlags().states[key]
  if (state.enabled) return { enabled: true, message: null }
  return {
    enabled: false,
    message: t(`features.reason.${state.reason ?? 'unavailable'}`, {
      name: t(`features.reasonNames.${key}`),
    }),
  }
}

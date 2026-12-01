import { type ReactNode, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useApiClient } from '../api/hooks.ts'
import { useStaff } from '../auth/staff.ts'
import { allEnabled, fetchFeatures, type FeatureStates, unavailableFor } from './featureFlags.ts'
import { FeatureFlagsContext } from './useFeature.ts'
import { onFeatureUnavailable } from './unavailable.ts'

/** The flags are read this often while the page is visible (US-14: a feature goes off within 5 s of the monitor seeing it). */
export const FEATURE_POLL_MS = 10_000

/**
 * The flag client. Reads `GET /admin/features` when it starts, every 10 seconds while the page is
 * visible, when the page becomes visible again, and at once when any call answers 503
 * FEATURE_UNAVAILABLE. When a read fails the last answer stays, so a hiccup neither shows a banner
 * nor hides one. Needs a signed-in staff member (it sits below RequireStaff).
 */
export default function FeatureFlagsProvider({ children }: { children: ReactNode }) {
  const api = useApiClient()
  const { role } = useStaff()
  const [states, setStates] = useState<FeatureStates>(allEnabled)
  const latest = useRef(0)
  const apiRef = useRef(api)

  useEffect(() => {
    apiRef.current = api
  }, [api])

  const refresh = useCallback(async () => {
    const ticket = ++latest.current
    try {
      const next = await fetchFeatures(apiRef.current)
      // An older answer must not overwrite a newer one.
      if (ticket === latest.current) setStates(next)
    } catch {
      // Keep what we know.
    }
  }, [])

  useEffect(() => {
    const refreshIfVisible = () => {
      if (document.visibilityState === 'visible') void refresh()
    }
    refreshIfVisible()
    const timer = setInterval(refreshIfVisible, FEATURE_POLL_MS)
    document.addEventListener('visibilitychange', refreshIfVisible)
    const unsubscribe = onFeatureUnavailable(() => void refresh())
    return () => {
      clearInterval(timer)
      document.removeEventListener('visibilitychange', refreshIfVisible)
      unsubscribe()
    }
  }, [refresh])

  const value = useMemo(
    () => ({ states, unavailable: unavailableFor(states, role) }),
    [states, role],
  )
  return <FeatureFlagsContext.Provider value={value}>{children}</FeatureFlagsContext.Provider>
}

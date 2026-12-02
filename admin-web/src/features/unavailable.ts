type Listener = (feature: string | null) => void

const listeners = new Set<Listener>()

/**
 * The API client calls this when a request is answered 503 FEATURE_UNAVAILABLE, so the flag client
 * can read the flags again at once instead of waiting for its next poll.
 */
export function notifyFeatureUnavailable(feature: string | null) {
  listeners.forEach((listener) => listener(feature))
}

export function onFeatureUnavailable(listener: Listener): () => void {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

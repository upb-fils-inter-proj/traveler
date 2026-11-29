import { useState } from 'react'
import { type ApiError, toApiError } from '../api/client.ts'

/** Runs one request at a time and keeps its error. */
export function useAction() {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)

  const run = async (action: () => Promise<void>): Promise<boolean> => {
    setBusy(true)
    setError(null)
    try {
      await action()
      return true
    } catch (caught) {
      setError(toApiError(caught))
      return false
    } finally {
      setBusy(false)
    }
  }

  return { busy, error, run }
}

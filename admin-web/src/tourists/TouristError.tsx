import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import type { ApiError } from '../api/client.ts'

/** A failed request. 502 means the tourist backend did not answer. */
export default function TouristError({ error, onRetry }: { error: ApiError; onRetry?: () => void }) {
  const { t } = useTranslation()
  if (error.status !== 502) return <ApiErrorMessage error={error} onRetry={onRetry} />
  return (
    <div className="error-box" role="alert">
      <p>{t('tourists.unavailable')}</p>
      {onRetry && (
        <button type="button" className="secondary" onClick={onRetry}>
          {t('api.retry')}
        </button>
      )}
    </div>
  )
}

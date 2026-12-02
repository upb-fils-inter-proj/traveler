import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { listPartners } from '../api/partners.ts'

interface StoreSelectProps {
  id: string
  value: string
  onChange: (partnerId: string) => void
  error?: string
  disabled?: boolean
}

/** The store of a partner or partner admin account: one of the active partner stores. */
export default function StoreSelect({ id, value, onChange, error, disabled }: StoreSelectProps) {
  const { t } = useTranslation()
  const api = useApiClient()
  const [stores, , reload] = useResource('stores-of-accounts', (signal) =>
    listPartners(api, false, signal),
  )
  const errorId = `${id}-error`

  return (
    <div className="field">
      <label htmlFor={id}>{t('staff.form.store')}</label>
      {stores.status === 'error' ? (
        <ApiErrorMessage error={stores.error} onRetry={reload} />
      ) : (
        <select
          id={id}
          value={value}
          disabled={disabled}
          aria-required
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? errorId : undefined}
          onChange={(event) => onChange(event.target.value)}
        >
          <option value="">
            {stores.status === 'loading' ? t('staff.form.storesLoading') : t('staff.form.storePlaceholder')}
          </option>
          {(stores.status === 'ok' ? stores.data : []).map((store) => (
            <option key={store.id} value={store.id}>
              {store.storeName}
            </option>
          ))}
        </select>
      )}
      {stores.status === 'ok' && stores.data.length === 0 && (
        <p className="hint">{t('staff.form.noStores')}</p>
      )}
      {error && (
        <p id={errorId} className="field-error">
          {error}
        </p>
      )}
    </div>
  )
}

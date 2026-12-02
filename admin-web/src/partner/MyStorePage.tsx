import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { getMyStore } from '../api/rewards.ts'
import { useStaff } from '../auth/staff.ts'
import { PARTNER_REWARDS_PATH } from '../sections.ts'

/** The store of the signed-in account, for a partner and a partner admin alike. */
export default function MyStorePage() {
  const { t } = useTranslation()
  const api = useApiClient()
  const { role } = useStaff()
  const headingId = useId()
  const [store, , reload] = useResource('my-store', (signal) => getMyStore(api, signal))

  if (store.status === 'loading') return <p role="status">{t('myStore.loading')}</p>
  if (store.status === 'error') {
    return (
      <ApiErrorMessage
        error={store.error}
        onRetry={store.error.code === 'NO_STORE' ? undefined : reload}
      />
    )
  }

  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId}>{store.data.storeName}</h2>
      <p>{store.data.address}</p>
      {store.data.status === 'deactivated' && (
        <p className="notice" role="status">
          {t('myStore.deactivated')}
        </p>
      )}
      <p className="hint">{t(role === 'partner_admin' ? 'myStore.hintAdmin' : 'myStore.hintPartner')}</p>
      {role === 'partner_admin' && (
        <p>
          <Link to={PARTNER_REWARDS_PATH}>{t('myStore.rewardsLink')}</Link>
        </p>
      )}
    </section>
  )
}

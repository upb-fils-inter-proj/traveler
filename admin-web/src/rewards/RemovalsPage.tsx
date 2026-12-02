import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { listPartners } from '../api/partners.ts'
import { listRemovals, listRewards } from '../api/rewards.ts'

/** The rewards removed from a store, with the reason, who removed them and when. */
export default function RemovalsPage() {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const headingId = useId()
  const storeId = useId()
  const rewardId = useId()
  const [partnerId, setPartnerId] = useState('')
  const [rewardFilter, setRewardFilter] = useState('')
  const [removals, , reload] = useResource(`removals:${partnerId}:${rewardFilter}`, (signal) =>
    listRemovals(api, { partnerId, rewardId: rewardFilter }, signal),
  )
  // The filters are a convenience: if they cannot be loaded, the table still works.
  const [stores] = useResource('removal-stores', (signal) => listPartners(api, true, signal))
  const [rewards] = useResource('removal-rewards', (signal) => listRewards(api, true, signal))

  const formatDate = (value: string) =>
    new Intl.DateTimeFormat(i18n.resolvedLanguage, { dateStyle: 'medium', timeStyle: 'short' }).format(
      new Date(value),
    )

  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId}>{t('removals.title')}</h2>
      <p className="hint">{t('removals.intro')}</p>
      <div className="field-row filters">
        <div className="field">
          <label htmlFor={storeId}>{t('removals.filterStore')}</label>
          <select id={storeId} value={partnerId} onChange={(event) => setPartnerId(event.target.value)}>
            <option value="">{t('removals.all')}</option>
            {(stores.status === 'ok' ? stores.data : []).map((store) => (
              <option key={store.id} value={store.id}>
                {store.storeName}
              </option>
            ))}
          </select>
        </div>
        <div className="field">
          <label htmlFor={rewardId}>{t('removals.filterReward')}</label>
          <select
            id={rewardId}
            value={rewardFilter}
            onChange={(event) => setRewardFilter(event.target.value)}
          >
            <option value="">{t('removals.all')}</option>
            {(rewards.status === 'ok' ? rewards.data : []).map((reward) => (
              <option key={reward.id} value={reward.id}>
                {reward.title}
              </option>
            ))}
          </select>
        </div>
      </div>

      {removals.status === 'loading' && <p role="status">{t('removals.loading')}</p>}
      {removals.status === 'error' && <ApiErrorMessage error={removals.error} onRetry={reload} />}
      {removals.status === 'ok' && removals.data.length === 0 && (
        <p className="placeholder">{t('removals.empty')}</p>
      )}
      {removals.status === 'ok' && removals.data.length > 0 && (
        <div className="table-wrapper">
          <table aria-labelledby={headingId}>
            <thead>
              <tr>
                <th scope="col">{t('removals.columns.reward')}</th>
                <th scope="col">{t('removals.columns.store')}</th>
                <th scope="col">{t('removals.columns.reason')}</th>
                <th scope="col">{t('removals.columns.removedAt')}</th>
                <th scope="col">{t('removals.columns.removedBy')}</th>
              </tr>
            </thead>
            <tbody>
              {removals.data.map((removal) => (
                <tr key={`${removal.rewardId}:${removal.partnerId}`}>
                  <th scope="row">{removal.rewardTitle}</th>
                  <td>{removal.storeName}</td>
                  <td className="reason-cell">{removal.reason}</td>
                  <td>{formatDate(removal.removedAt)}</td>
                  <td>
                    {removal.removedBy.email === null || removal.removedBy.role === null ? (
                      <span className="hint">{t('removals.automatic')}</span>
                    ) : (
                      <>
                        {removal.removedBy.email}{' '}
                        <span className="hint">({t(`staff.roles.${removal.removedBy.role}`)})</span>
                      </>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}

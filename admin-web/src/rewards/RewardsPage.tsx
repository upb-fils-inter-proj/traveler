import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { listRewards } from '../api/rewards.ts'

const INCLUDE_DEACTIVATED = 'includeDeactivated'

/**
 * Every reward with the store it belongs to, for Traveler Administration. Read only: a reward is
 * created, edited and deactivated by its own store (the partner admins).
 */
export default function RewardsPage() {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const headingId = useId()
  const [searchParams, setSearchParams] = useSearchParams()
  const includeDeactivated = searchParams.get(INCLUDE_DEACTIVATED) === 'true'
  const [rewards, , reload] = useResource(`rewards:${includeDeactivated}`, (signal) =>
    listRewards(api, includeDeactivated, signal),
  )

  const formatDate = (value: string) =>
    new Intl.DateTimeFormat(i18n.resolvedLanguage, { dateStyle: 'medium', timeStyle: 'short' }).format(
      new Date(value),
    )

  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId}>{t('rewards.title')}</h2>
      <p className="hint">{t('rewards.readOnly')}</p>
      <label className="checkbox">
        <input
          type="checkbox"
          checked={includeDeactivated}
          onChange={(event) =>
            setSearchParams(event.target.checked ? { [INCLUDE_DEACTIVATED]: 'true' } : {}, {
              replace: true,
            })
          }
        />
        {t('rewards.showDeactivated')}
      </label>

      {rewards.status === 'loading' && <p role="status">{t('rewards.loading')}</p>}
      {rewards.status === 'error' && <ApiErrorMessage error={rewards.error} onRetry={reload} />}
      {rewards.status === 'ok' && rewards.data.length === 0 && (
        <p className="placeholder">{t('rewards.empty')}</p>
      )}
      {rewards.status === 'ok' && rewards.data.length > 0 && (
        <div className="table-wrapper">
          <table aria-labelledby={headingId}>
            <thead>
              <tr>
                <th scope="col">{t('rewards.columns.title')}</th>
                <th scope="col">{t('rewards.columns.store')}</th>
                <th scope="col">{t('rewards.columns.points')}</th>
                <th scope="col">{t('rewards.columns.validDays')}</th>
                <th scope="col">{t('rewards.columns.status')}</th>
              </tr>
            </thead>
            <tbody>
              {rewards.data.map((reward) => {
                const deactivated = reward.status === 'deactivated'
                return (
                  <tr key={reward.id} className={deactivated ? 'status-removed' : undefined}>
                    <th scope="row">
                      {reward.title}
                      <span className="hint block">{reward.description}</span>
                    </th>
                    <td>
                      {reward.storeName}
                      {reward.storeStatus === 'deactivated' && (
                        <span className="hint block">{t('rewards.storeDeactivated')}</span>
                      )}
                    </td>
                    <td>{reward.pointCost}</td>
                    <td>{reward.voucherValidDays}</td>
                    <td>
                      <span className={`status ${deactivated ? 'status-closed' : 'status-open'}`}>
                        {t(`staff.status.${reward.status}`)}
                      </span>
                      {deactivated && reward.removalReason && (
                        <span className="hint block">
                          {t('myStore.reason', { reason: reward.removalReason })}
                          {reward.removedAt && ` (${formatDate(reward.removedAt)})`}
                        </span>
                      )}
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}

import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import ReasonDialog from '../admin/ReasonDialog.tsx'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { getMyStore, listMyRewards, type PartnerReward, removeMyReward } from '../api/rewards.ts'
import { useStaff } from '../auth/staff.ts'
import { PARTNERS_PATH } from '../sections.ts'

/** What a traveler administrator sees in the Partner section: the store is the partner's own. */
function AdminExplanation() {
  const { t } = useTranslation()
  return (
    <div className="notice">
      <p>{t('myStore.adminNote')}</p>
      <p>
        <Link to={PARTNERS_PATH}>{t('myStore.adminLink')}</Link>
      </p>
    </div>
  )
}

/** The partner's own store with its rewards, and the removal of a reward with a reason. */
function OwnStore() {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const headingId = useId()
  const [store, , reloadStore] = useResource('my-store', (signal) => getMyStore(api, signal))
  const [rewards, setRewards, reloadRewards] = useResource('my-rewards', (signal) =>
    listMyRewards(api, signal),
  )
  const [removing, setRemoving] = useState<PartnerReward | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const formatDate = (value: string) =>
    new Intl.DateTimeFormat(i18n.resolvedLanguage, { dateStyle: 'medium', timeStyle: 'short' }).format(
      new Date(value),
    )

  if (store.status === 'loading') return <p role="status">{t('myStore.loading')}</p>
  if (store.status === 'error') {
    return <ApiErrorMessage error={store.error} onRetry={store.error.code === 'NO_STORE' ? undefined : reloadStore} />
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
      <p className="hint">{t('myStore.hint')}</p>
      {notice && <p role="status">{notice}</p>}

      <h3>{t('myStore.rewards')}</h3>
      {rewards.status === 'loading' && <p role="status">{t('myStore.loadingRewards')}</p>}
      {rewards.status === 'error' && <ApiErrorMessage error={rewards.error} onRetry={reloadRewards} />}
      {rewards.status === 'ok' && rewards.data.length === 0 && (
        <p className="placeholder">{t('myStore.empty')}</p>
      )}
      {rewards.status === 'ok' && rewards.data.length > 0 && (
        <div className="table-wrapper">
          <table aria-label={t('myStore.rewards')}>
            <thead>
              <tr>
                <th scope="col">{t('rewards.columns.title')}</th>
                <th scope="col">{t('rewards.columns.points')}</th>
                <th scope="col">{t('rewards.columns.validDays')}</th>
                <th scope="col">{t('rewards.columns.status')}</th>
                <th scope="col">{t('rewards.columns.actions')}</th>
              </tr>
            </thead>
            <tbody>
              {rewards.data.map((reward) => {
                const removed = reward.assignmentStatus === 'removed'
                return (
                  <tr key={reward.rewardId} className={removed ? 'status-removed' : undefined}>
                    <th scope="row">
                      {reward.title}
                      <span className="hint block">{reward.description}</span>
                    </th>
                    <td>{reward.pointCost}</td>
                    <td>{reward.voucherValidDays}</td>
                    <td>
                      <span className={`status ${removed ? 'status-closed' : 'status-open'}`}>
                        {t(removed ? 'myStore.removed' : 'myStore.offered')}
                      </span>
                      {reward.rewardStatus === 'deactivated' && (
                        <span className="hint block">{t('myStore.rewardDeactivated')}</span>
                      )}
                      {removed && (
                        <span className="hint block">
                          {t('myStore.reason', { reason: reward.removalReason ?? '' })}
                          {reward.removedAt && ` (${formatDate(reward.removedAt)})`}
                        </span>
                      )}
                    </td>
                    <td>
                      {!removed && (
                        <button
                          type="button"
                          className="secondary"
                          aria-label={t('myStore.removeFor', { title: reward.title })}
                          onClick={() => setRemoving(reward)}
                        >
                          {t('myStore.remove')}
                        </button>
                      )}
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
      )}

      {removing && (
        <ReasonDialog
          title={t('myStore.removeTitle')}
          text={t('myStore.removeText', { title: removing.title })}
          confirmLabel={t('myStore.removeConfirm')}
          onSubmit={async (reason) => {
            const changed = await removeMyReward(api, removing.rewardId, reason)
            if (rewards.status === 'ok') {
              setRewards(rewards.data.map((item) => (item.rewardId === changed.rewardId ? changed : item)))
            }
            setNotice(t('myStore.removedDone', { title: changed.title }))
          }}
          onClose={() => setRemoving(null)}
        />
      )}
    </section>
  )
}

/** The Partner section: the partner's own store, or an explanation for a traveler administrator. */
export default function MyStorePage() {
  const { role } = useStaff()
  return role === 'partner' ? <OwnStore /> : <AdminExplanation />
}

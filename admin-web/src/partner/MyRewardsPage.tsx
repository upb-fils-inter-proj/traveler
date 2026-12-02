import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import ReasonDialog from '../admin/ReasonDialog.tsx'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { getMyStore, listMyRewards, type PartnerReward, removeMyReward } from '../api/rewards.ts'
import RewardFormDialog from '../rewards/RewardFormDialog.tsx'

type DialogState = { kind: 'create' } | { kind: 'edit' | 'deactivate'; reward: PartnerReward } | null

function sortByTitle(rewards: PartnerReward[]): PartnerReward[] {
  return [...rewards].sort((a, b) => a.title.localeCompare(b.title))
}

/**
 * The rewards of the partner admin's own store: create, edit and deactivate (with a reason). The
 * store is the one of the signed-in account.
 */
export default function MyRewardsPage() {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const headingId = useId()
  const [store] = useResource('my-store', (signal) => getMyStore(api, signal))
  const [rewards, setRewards, reload] = useResource('my-rewards', (signal) =>
    listMyRewards(api, signal),
  )
  const [dialog, setDialog] = useState<DialogState>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const close = () => setDialog(null)

  const formatDate = (value: string) =>
    new Intl.DateTimeFormat(i18n.resolvedLanguage, { dateStyle: 'medium', timeStyle: 'short' }).format(
      new Date(value),
    )
  const storeDeactivated = store.status === 'ok' && store.data.status === 'deactivated'

  const saved = (reward: PartnerReward, created: boolean) => {
    if (rewards.status === 'ok') {
      setRewards(
        sortByTitle(
          created
            ? [...rewards.data, reward]
            : rewards.data.map((item) => (item.rewardId === reward.rewardId ? reward : item)),
        ),
      )
    }
    setNotice(t(created ? 'rewards.create.listNotice' : 'rewards.edit.listNotice', { title: reward.title }))
  }

  return (
    <section aria-labelledby={headingId}>
      <div className="toolbar">
        <h2 id={headingId}>{t('partnerRewards.title')}</h2>
        <button type="button" disabled={storeDeactivated} onClick={() => setDialog({ kind: 'create' })}>
          {t('rewards.add')}
        </button>
      </div>
      {store.status === 'error' && <ApiErrorMessage error={store.error} />}
      {storeDeactivated && (
        <p className="notice" role="status">
          {t('myStore.deactivated')}
        </p>
      )}
      <p className="hint">{t('partnerRewards.hint')}</p>
      {notice && <p role="status">{notice}</p>}

      {rewards.status === 'loading' && <p role="status">{t('myStore.loadingRewards')}</p>}
      {rewards.status === 'error' && <ApiErrorMessage error={rewards.error} onRetry={reload} />}
      {rewards.status === 'ok' && rewards.data.length === 0 && (
        <p className="placeholder">{t('partnerRewards.empty')}</p>
      )}
      {rewards.status === 'ok' && rewards.data.length > 0 && (
        <div className="table-wrapper">
          <table aria-labelledby={headingId}>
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
                const deactivated = reward.rewardStatus === 'deactivated'
                return (
                  <tr key={reward.rewardId} className={deactivated ? 'status-removed' : undefined}>
                    <th scope="row">
                      {reward.title}
                      <span className="hint block">{reward.description}</span>
                    </th>
                    <td>{reward.pointCost}</td>
                    <td>{reward.voucherValidDays}</td>
                    <td>
                      <span className={`status ${deactivated ? 'status-closed' : 'status-open'}`}>
                        {t(`staff.status.${reward.rewardStatus}`)}
                      </span>
                      {deactivated && (
                        <span className="hint block">
                          {t('myStore.reason', { reason: reward.removalReason ?? '' })}
                          {reward.removedAt && ` (${formatDate(reward.removedAt)})`}
                        </span>
                      )}
                    </td>
                    <td>
                      {!deactivated && (
                        <div className="row-actions">
                          <button
                            type="button"
                            className="secondary"
                            disabled={storeDeactivated}
                            aria-label={t('rewards.actions.editFor', { title: reward.title })}
                            onClick={() => setDialog({ kind: 'edit', reward })}
                          >
                            {t('rewards.actions.edit')}
                          </button>
                          <button
                            type="button"
                            className="secondary"
                            disabled={storeDeactivated}
                            aria-label={t('rewards.actions.deactivateFor', { title: reward.title })}
                            onClick={() => setDialog({ kind: 'deactivate', reward })}
                          >
                            {t('rewards.actions.deactivate')}
                          </button>
                        </div>
                      )}
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
      )}

      {dialog?.kind === 'create' && <RewardFormDialog onSaved={saved} onClose={close} />}
      {dialog?.kind === 'edit' && (
        <RewardFormDialog reward={dialog.reward} onSaved={saved} onClose={close} />
      )}
      {dialog?.kind === 'deactivate' && (
        <ReasonDialog
          title={t('rewards.actions.deactivateTitle')}
          text={t('rewards.actions.deactivateText', { title: dialog.reward.title })}
          confirmLabel={t('rewards.actions.deactivateConfirm')}
          onSubmit={async (reason) => {
            const changed = await removeMyReward(api, dialog.reward.rewardId, reason)
            if (rewards.status === 'ok') {
              setRewards(
                rewards.data.map((item) => (item.rewardId === changed.rewardId ? changed : item)),
              )
            }
            setNotice(t('rewards.actions.deactivateDone', { title: changed.title }))
          }}
          onClose={close}
        />
      )}
    </section>
  )
}

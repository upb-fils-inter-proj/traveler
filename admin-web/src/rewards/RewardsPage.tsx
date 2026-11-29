import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { listRewards, type Reward } from '../api/rewards.ts'
import RewardFormDialog from './RewardFormDialog.tsx'
import RewardStatusDialog from './RewardStatusDialog.tsx'
import RewardStoresDialog from './RewardStoresDialog.tsx'
import { activeStoreCount } from './validation.ts'

const INCLUDE_DEACTIVATED = 'includeDeactivated'

type DialogState = { kind: 'create' } | { kind: 'edit' | 'status' | 'stores'; reward: Reward } | null

function sortByTitle(rewards: Reward[]): Reward[] {
  return [...rewards].sort((a, b) => a.title.localeCompare(b.title))
}

/** Lists the rewards with their status and stores, and creates, edits and deactivates them. */
export default function RewardsPage() {
  const { t } = useTranslation()
  const api = useApiClient()
  const headingId = useId()
  const [searchParams, setSearchParams] = useSearchParams()
  const includeDeactivated = searchParams.get(INCLUDE_DEACTIVATED) === 'true'
  const [rewards, setRewards, reload] = useResource(`rewards:${includeDeactivated}`, (signal) =>
    listRewards(api, includeDeactivated, signal),
  )
  const [dialog, setDialog] = useState<DialogState>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const close = () => setDialog(null)

  const replace = (changed: Reward) => {
    if (rewards.status !== 'ok') return
    setRewards(
      includeDeactivated || changed.status === 'active'
        ? sortByTitle(rewards.data.map((item) => (item.id === changed.id ? changed : item)))
        : rewards.data.filter((item) => item.id !== changed.id),
    )
  }
  const saved = (reward: Reward, created: boolean) => {
    if (created) {
      if (rewards.status === 'ok') setRewards(sortByTitle([...rewards.data, reward]))
    } else {
      replace(reward)
    }
    setNotice(t(created ? 'rewards.create.listNotice' : 'rewards.edit.listNotice', { title: reward.title }))
  }
  const statusChanged = (changed: Reward, message: string) => {
    replace(changed)
    setNotice(message)
  }

  return (
    <section aria-labelledby={headingId}>
      <div className="toolbar">
        <h2 id={headingId}>{t('rewards.title')}</h2>
        <button type="button" onClick={() => setDialog({ kind: 'create' })}>
          {t('rewards.add')}
        </button>
      </div>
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
      <p className="hint">{t('rewards.reachHint')}</p>
      {notice && <p role="status">{notice}</p>}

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
                <th scope="col">{t('rewards.columns.points')}</th>
                <th scope="col">{t('rewards.columns.validDays')}</th>
                <th scope="col">{t('rewards.columns.stores')}</th>
                <th scope="col">{t('rewards.columns.status')}</th>
                <th scope="col">{t('rewards.columns.actions')}</th>
              </tr>
            </thead>
            <tbody>
              {rewards.data.map((reward) => {
                const deactivated = reward.status === 'deactivated'
                return (
                  <tr key={reward.id} className={deactivated ? 'status-removed' : undefined}>
                    <th scope="row">{reward.title}</th>
                    <td>{reward.pointCost}</td>
                    <td>{reward.voucherValidDays}</td>
                    <td>{activeStoreCount(reward)}</td>
                    <td>
                      <span className={`status ${deactivated ? 'status-closed' : 'status-open'}`}>
                        {t(`staff.status.${reward.status}`)}
                      </span>
                    </td>
                    <td>
                      <div className="row-actions">
                        <button
                          type="button"
                          className="secondary"
                          aria-label={t('rewards.actions.editFor', { title: reward.title })}
                          onClick={() => setDialog({ kind: 'edit', reward })}
                        >
                          {t('rewards.actions.edit')}
                        </button>
                        <button
                          type="button"
                          className="secondary"
                          aria-label={t('rewards.actions.storesFor', { title: reward.title })}
                          onClick={() => setDialog({ kind: 'stores', reward })}
                        >
                          {t('rewards.actions.stores')}
                        </button>
                        <button
                          type="button"
                          className="secondary"
                          aria-label={t(
                            deactivated
                              ? 'rewards.actions.reactivateFor'
                              : 'rewards.actions.deactivateFor',
                            { title: reward.title },
                          )}
                          onClick={() => setDialog({ kind: 'status', reward })}
                        >
                          {t(deactivated ? 'rewards.actions.reactivate' : 'rewards.actions.deactivate')}
                        </button>
                      </div>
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
      {dialog?.kind === 'status' && (
        <RewardStatusDialog reward={dialog.reward} onChanged={statusChanged} onClose={close} />
      )}
      {dialog?.kind === 'stores' && (
        <RewardStoresDialog reward={dialog.reward} onChanged={replace} onClose={close} />
      )}
    </section>
  )
}

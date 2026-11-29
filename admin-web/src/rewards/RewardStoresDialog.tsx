import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import ReasonDialog from '../admin/ReasonDialog.tsx'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { listPartners } from '../api/partners.ts'
import { assignStores, removeStore, type Reward, type RewardAssignment } from '../api/rewards.ts'
import Modal from '../staff/Modal.tsx'
import { useAction } from '../staff/useAction.ts'

interface RewardStoresDialogProps {
  reward: Reward
  /** Receives the reward as the server returns it after a change. */
  onChanged: (reward: Reward) => void
  onClose: () => void
}

/** The stores of a reward: add stores, take one away with a reason, assign a removed one again. */
export default function RewardStoresDialog({ reward, onChanged, onClose }: RewardStoresDialogProps) {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const headingId = useId()
  const { busy, error, run } = useAction()
  const [current, setCurrent] = useState(reward)
  const [removing, setRemoving] = useState<RewardAssignment | null>(null)
  const [chosen, setChosen] = useState<string[]>([])
  const [stores, , reloadStores] = useResource('stores', (signal) => listPartners(api, false, signal))

  const update = (changed: Reward) => {
    setCurrent(changed)
    onChanged(changed)
  }
  const formatDate = (value: string) =>
    new Intl.DateTimeFormat(i18n.resolvedLanguage, { dateStyle: 'medium', timeStyle: 'short' }).format(
      new Date(value),
    )

  const assign = (ids: string[]) =>
    run(async () => {
      update(await assignStores(api, current.id, ids))
      setChosen([])
    })

  if (removing !== null) {
    return (
      <ReasonDialog
        title={t('rewards.stores.removeTitle')}
        text={t('rewards.stores.removeText', { title: current.title, store: removing.storeName })}
        confirmLabel={t('rewards.stores.removeConfirm')}
        onSubmit={async (reason) => update(await removeStore(api, current.id, removing.partnerId, reason))}
        onClose={() => setRemoving(null)}
      />
    )
  }

  const assignedIds = new Set(
    current.assignments.filter((a) => a.status === 'active').map((a) => a.partnerId),
  )
  const removedIds = new Set(
    current.assignments.filter((a) => a.status === 'removed').map((a) => a.partnerId),
  )
  const addable = (stores.status === 'ok' ? stores.data : []).filter(
    (store) => !assignedIds.has(store.id) && !removedIds.has(store.id),
  )

  return (
    <Modal title={t('rewards.stores.title', { title: current.title })} onClose={onClose}>
      <h3 id={headingId}>{t('rewards.stores.current')}</h3>
      {current.assignments.length === 0 ? (
        <p className="placeholder">{t('rewards.stores.none')}</p>
      ) : (
        <ul className="assignment-list" aria-labelledby={headingId}>
          {current.assignments.map((assignment) => {
            const removed = assignment.status === 'removed'
            return (
              <li key={assignment.partnerId}>
                <div>
                  <strong>{assignment.storeName}</strong>{' '}
                  <span className={`status ${removed ? 'status-closed' : 'status-open'}`}>
                    {t(removed ? 'rewards.stores.removed' : 'rewards.stores.active')}
                  </span>
                  {assignment.partnerStatus === 'deactivated' && (
                    <span className="hint"> {t('rewards.stores.storeDeactivated')}</span>
                  )}
                  {removed && (
                    <p className="hint">
                      {t('rewards.stores.reason', { reason: assignment.removalReason ?? '' })}
                      {assignment.removedAt && ` (${formatDate(assignment.removedAt)})`}
                    </p>
                  )}
                </div>
                {removed ? (
                  <button
                    type="button"
                    className="secondary"
                    disabled={busy}
                    aria-label={t('rewards.stores.assignAgainFor', { store: assignment.storeName })}
                    onClick={() => void assign([assignment.partnerId])}
                  >
                    {t('rewards.stores.assignAgain')}
                  </button>
                ) : (
                  <button
                    type="button"
                    className="secondary"
                    disabled={busy}
                    aria-label={t('rewards.stores.takeAwayFor', { store: assignment.storeName })}
                    onClick={() => setRemoving(assignment)}
                  >
                    {t('rewards.stores.takeAway')}
                  </button>
                )}
              </li>
            )
          })}
        </ul>
      )}

      <fieldset>
        <legend>{t('rewards.stores.add')}</legend>
        {stores.status === 'loading' && <p role="status">{t('partners.loading')}</p>}
        {stores.status === 'error' && <ApiErrorMessage error={stores.error} onRetry={reloadStores} />}
        {stores.status === 'ok' && addable.length === 0 && (
          <p className="hint">{t('rewards.stores.nothingToAdd')}</p>
        )}
        {addable.map((store) => (
          <label key={store.id} className="checkbox store-choice">
            <input
              type="checkbox"
              checked={chosen.includes(store.id)}
              onChange={(event) =>
                setChosen(
                  event.target.checked
                    ? [...chosen, store.id]
                    : chosen.filter((item) => item !== store.id),
                )
              }
            />
            {store.storeName}
          </label>
        ))}
        {addable.length > 0 && (
          <div className="button-row">
            <button
              type="button"
              disabled={busy || chosen.length === 0}
              onClick={() => void assign(chosen)}
            >
              {t('rewards.stores.addConfirm')}
            </button>
          </div>
        )}
      </fieldset>
      {error && <ApiErrorMessage error={error} />}
      <p className="hint">{t('rewards.reachHint')}</p>
      <div className="button-row">
        <button type="button" className="secondary" onClick={onClose}>
          {t('rewards.stores.close')}
        </button>
      </div>
    </Modal>
  )
}

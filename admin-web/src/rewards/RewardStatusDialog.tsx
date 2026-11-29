import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient } from '../api/hooks.ts'
import { type Reward, setRewardStatus } from '../api/rewards.ts'
import Modal from '../staff/Modal.tsx'
import { useAction } from '../staff/useAction.ts'

interface RewardStatusDialogProps {
  reward: Reward
  onChanged: (reward: Reward, message: string) => void
  onClose: () => void
}

/** Confirms deactivating or reactivating a reward; issued vouchers stay valid. */
export default function RewardStatusDialog({ reward, onChanged, onClose }: RewardStatusDialogProps) {
  const { t } = useTranslation()
  const api = useApiClient()
  const textId = useId()
  const { busy, error, run } = useAction()
  const deactivating = reward.status === 'active'
  const key = deactivating ? 'deactivate' : 'reactivate'

  const confirm = async () => {
    const done = await run(async () => {
      const changed = await setRewardStatus(api, reward.id, deactivating ? 'deactivated' : 'active')
      onChanged(changed, t(`rewards.actions.${key}Done`, { title: changed.title }))
    })
    if (done) onClose()
  }

  return (
    <Modal
      title={t(`rewards.actions.${key}Title`)}
      role="alertdialog"
      describedBy={textId}
      onClose={onClose}
    >
      <p id={textId}>{t(`rewards.actions.${key}Text`, { title: reward.title })}</p>
      {error && <ApiErrorMessage error={error} />}
      <div className="button-row">
        <button
          type="button"
          className={deactivating ? 'danger' : undefined}
          disabled={busy}
          onClick={() => void confirm()}
        >
          {t(`rewards.actions.${key}Confirm`)}
        </button>
        <button type="button" className="secondary" data-autofocus onClick={onClose}>
          {t('staff.actions.cancel')}
        </button>
      </div>
    </Modal>
  )
}

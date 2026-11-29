import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { useApiClient } from '../api/hooks.ts'
import { deactivateTourist, reactivateTourist, type Tourist } from '../api/tourists.ts'
import Modal from '../staff/Modal.tsx'
import { useAction } from '../staff/useAction.ts'
import TouristError from './TouristError.tsx'
import { touristName } from './touristName.ts'

interface TouristStatusDialogProps {
  tourist: Tourist
  onChanged: (tourist: Tourist, message: string) => void
  onClose: () => void
}

/** Confirms deactivating or reactivating a tourist account. */
export default function TouristStatusDialog({ tourist, onChanged, onClose }: TouristStatusDialogProps) {
  const { t } = useTranslation()
  const api = useApiClient()
  const textId = useId()
  const { busy, error, run } = useAction()
  const deactivating = tourist.status !== 'deactivated'
  const key = deactivating ? 'deactivate' : 'reactivate'
  const name = touristName(tourist, t)

  const confirm = async () => {
    const done = await run(async () => {
      const changed = await (deactivating ? deactivateTourist : reactivateTourist)(api, tourist.id)
      onChanged(changed, t(`tourists.actions.${key}Done`, { name }))
    })
    if (done) onClose()
  }

  return (
    <Modal
      title={t(`tourists.actions.${key}Title`)}
      role="alertdialog"
      describedBy={textId}
      onClose={onClose}
    >
      <p id={textId}>{t(`tourists.actions.${key}Text`, { name })}</p>
      {error && <TouristError error={error} />}
      <div className="button-row">
        <button
          type="button"
          className={deactivating ? 'danger' : undefined}
          disabled={busy}
          onClick={() => void confirm()}
        >
          {t(`tourists.actions.${key}Confirm`)}
        </button>
        <button type="button" className="secondary" data-autofocus onClick={onClose}>
          {t('tourists.actions.cancel')}
        </button>
      </div>
    </Modal>
  )
}

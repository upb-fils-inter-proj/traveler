import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient } from '../api/hooks.ts'
import { type Partner, setPartnerStatus } from '../api/partners.ts'
import Modal from '../staff/Modal.tsx'
import { useAction } from '../staff/useAction.ts'

interface PartnerStatusDialogProps {
  partner: Partner
  onChanged: (partner: Partner, message: string) => void
  onClose: () => void
}

/** Confirms deactivating or reactivating a store. The login account is not touched. */
export default function PartnerStatusDialog({
  partner,
  onChanged,
  onClose,
}: PartnerStatusDialogProps) {
  const { t } = useTranslation()
  const api = useApiClient()
  const textId = useId()
  const { busy, error, run } = useAction()
  const deactivating = partner.status === 'active'
  const key = deactivating ? 'deactivate' : 'reactivate'

  const confirm = async () => {
    const done = await run(async () => {
      const changed = await setPartnerStatus(api, partner.id, deactivating ? 'deactivated' : 'active')
      onChanged(changed, t(`partners.actions.${key}Done`, { store: changed.storeName }))
    })
    if (done) onClose()
  }

  return (
    <Modal
      title={t(`partners.actions.${key}Title`)}
      role="alertdialog"
      describedBy={textId}
      onClose={onClose}
    >
      <div id={textId}>
        <p>{t(`partners.actions.${key}Text`, { store: partner.storeName })}</p>
        <p>{t('partners.actions.accountSeparate', { email: partner.staffEmail })}</p>
      </div>
      {error && <ApiErrorMessage error={error} />}
      <div className="button-row">
        <button
          type="button"
          className={deactivating ? 'danger' : undefined}
          disabled={busy}
          onClick={() => void confirm()}
        >
          {t(`partners.actions.${key}Confirm`)}
        </button>
        <button type="button" className="secondary" data-autofocus onClick={onClose}>
          {t('staff.actions.cancel')}
        </button>
      </div>
    </Modal>
  )
}

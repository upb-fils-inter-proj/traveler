import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient } from '../api/hooks.ts'
import {
  changeStaffRole,
  createSetupLink,
  setStaffStatus,
  STAFF_ROLES,
  type StaffAccount,
} from '../api/staff.ts'
import { isPartnerRole, type StaffRole } from '../sections.ts'
import Modal from './Modal.tsx'
import { useRoleText } from './roleText.ts'
import SetupLinkPanel from './SetupLinkPanel.tsx'
import StoreSelect from './StoreSelect.tsx'
import { useAction } from './useAction.ts'

interface RowDialogProps {
  account: StaffAccount
  /** Receives the account as the server returns it after a change. */
  onChanged: (account: StaffAccount, message: string) => void
  onClose: () => void
}

export function ChangeRoleDialog({ account, onChanged, onClose }: RowDialogProps) {
  const { t } = useTranslation()
  const api = useApiClient()
  const roleText = useRoleText()
  const selectId = useId()
  const textId = useId()
  const { busy, error, run } = useAction()
  const storeId = useId()
  const [role, setRole] = useState<StaffRole>(account.role)
  const [partnerId, setPartnerId] = useState(account.partnerId ?? '')
  // A partner role needs a store: the one the account has, or the one chosen here.
  const needsStore = isPartnerRole(role) && partnerId === ''
  const unchanged = role === account.role && partnerId === (account.partnerId ?? '')

  const confirm = async () => {
    const done = await run(async () => {
      const changed = await changeStaffRole(
        api,
        account.id,
        role,
        isPartnerRole(role) ? partnerId : undefined,
      )
      onChanged(
        changed,
        t('staff.actions.roleChanged', { email: changed.email, role: roleText(changed.role) }),
      )
    })
    if (done) onClose()
  }

  return (
    <Modal title={t('staff.actions.roleTitle')} onClose={onClose} describedBy={textId}>
      <p id={textId}>{t('staff.actions.roleText', { email: account.email })}</p>
      <div className="field">
        <label htmlFor={selectId}>{t('staff.actions.newRole')}</label>
        <select
          id={selectId}
          value={role}
          disabled={busy}
          onChange={(event) => setRole(event.target.value as StaffRole)}
        >
          {STAFF_ROLES.map((item) => (
            <option key={item} value={item}>
              {roleText(item)}
            </option>
          ))}
        </select>
      </div>
      {isPartnerRole(role) && (
        <StoreSelect id={storeId} value={partnerId} onChange={setPartnerId} disabled={busy} />
      )}
      {!isPartnerRole(role) && <p className="hint">{t('staff.actions.storeCleared')}</p>}
      {role !== 'partner' && <p className="hint">{t('staff.form.twoFactorNote')}</p>}
      {error && <ApiErrorMessage error={error} />}
      <div className="button-row">
        <button
          type="button"
          disabled={busy || unchanged || needsStore}
          onClick={() => void confirm()}
        >
          {t('staff.actions.roleConfirm')}
        </button>
        <button type="button" className="secondary" onClick={onClose}>
          {t('staff.actions.cancel')}
        </button>
      </div>
    </Modal>
  )
}

export function StatusDialog({ account, onChanged, onClose }: RowDialogProps) {
  const { t } = useTranslation()
  const api = useApiClient()
  const textId = useId()
  const { busy, error, run } = useAction()
  const deactivating = account.status === 'active'
  const key = deactivating ? 'deactivate' : 'reactivate'

  const confirm = async () => {
    const done = await run(async () => {
      const changed = await setStaffStatus(api, account.id, deactivating ? 'deactivated' : 'active')
      onChanged(changed, t(`staff.actions.${key}Done`, { email: changed.email }))
    })
    if (done) onClose()
  }

  return (
    <Modal
      title={t(`staff.actions.${key}Title`)}
      role="alertdialog"
      describedBy={textId}
      onClose={onClose}
    >
      <p id={textId}>{t(`staff.actions.${key}Text`, { email: account.email })}</p>
      {error && <ApiErrorMessage error={error} />}
      <div className="button-row">
        <button
          type="button"
          className={deactivating ? 'danger' : undefined}
          disabled={busy}
          onClick={() => void confirm()}
        >
          {t(`staff.actions.${key}Confirm`)}
        </button>
        <button type="button" className="secondary" data-autofocus onClick={onClose}>
          {t('staff.actions.cancel')}
        </button>
      </div>
    </Modal>
  )
}

export function SetupLinkDialog({ account, onClose }: Omit<RowDialogProps, 'onChanged'>) {
  const { t } = useTranslation()
  const api = useApiClient()
  const textId = useId()
  const { busy, error, run } = useAction()
  const [link, setLink] = useState<string | null>(null)

  const confirm = () =>
    run(async () => {
      setLink(await createSetupLink(api, account.id))
    })

  if (link !== null) {
    return (
      <Modal title={t('staff.setupLink.newTitle')} onClose={onClose}>
        <p>{t('staff.setupLink.newFor', { email: account.email })}</p>
        <SetupLinkPanel link={link} onDone={onClose} />
      </Modal>
    )
  }

  return (
    <Modal
      title={t('staff.actions.setupTitle')}
      role="alertdialog"
      describedBy={textId}
      onClose={onClose}
    >
      <p id={textId}>{t('staff.actions.setupText', { email: account.email })}</p>
      {error && <ApiErrorMessage error={error} />}
      <div className="button-row">
        <button type="button" disabled={busy} onClick={() => void confirm()}>
          {t('staff.actions.setupConfirm')}
        </button>
        <button type="button" className="secondary" data-autofocus onClick={onClose}>
          {t('staff.actions.cancel')}
        </button>
      </div>
    </Modal>
  )
}

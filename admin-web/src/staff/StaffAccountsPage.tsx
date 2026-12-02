import { useId, useState } from 'react'
import FeatureNotice from '../features/FeatureNotice.tsx'
import { useFeature } from '../features/useFeature.ts'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { listStaff, type StaffAccount } from '../api/staff.ts'
import { useStaff } from '../auth/staff.ts'
import CreateStaffDialog from './CreateStaffDialog.tsx'
import { ChangeRoleDialog, SetupLinkDialog, StatusDialog } from './RowDialogs.tsx'
import { useRoleText } from './roleText.ts'

const INCLUDE_DEACTIVATED = 'includeDeactivated'

type DialogState =
  | { kind: 'create' }
  | { kind: 'role' | 'status' | 'setup'; account: StaffAccount }
  | null

function sortByEmail(accounts: StaffAccount[]): StaffAccount[] {
  return [...accounts].sort((a, b) => a.email.localeCompare(b.email))
}

/** Lists the staff accounts, with the actions of Traveler Administration. */
export default function StaffAccountsPage() {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const staff = useStaff()
  const staffFeature = useFeature('staff')
  const roleText = useRoleText()
  const headingId = useId()
  const [searchParams, setSearchParams] = useSearchParams()
  const includeDeactivated = searchParams.get(INCLUDE_DEACTIVATED) === 'true'
  const [accounts, setAccounts, reload] = useResource(`staff:${includeDeactivated}`, (signal) =>
    listStaff(api, includeDeactivated, signal),
  )
  const [dialog, setDialog] = useState<DialogState>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const formatDate = (value: string) =>
    new Intl.DateTimeFormat(i18n.resolvedLanguage, { dateStyle: 'medium', timeStyle: 'short' }).format(
      new Date(value),
    )
  const isOwn = (account: StaffAccount) =>
    account.email.toLowerCase() === staff.email.toLowerCase()

  const replaceRow = (changed: StaffAccount, message: string) => {
    if (accounts.status === 'ok') {
      setAccounts(accounts.data.map((item) => (item.id === changed.id ? changed : item)))
    }
    setNotice(message)
  }
  const addRow = (created: StaffAccount) => {
    if (accounts.status === 'ok') setAccounts(sortByEmail([...accounts.data, created]))
    setNotice(t('staff.create.listNotice', { email: created.email }))
  }
  const close = () => setDialog(null)

  return (
    <section aria-labelledby={headingId}>
      <div className="toolbar">
        <h2 id={headingId}>{t('staff.title')}</h2>
        <button
          type="button"
          disabled={!staffFeature.enabled}
          onClick={() => setDialog({ kind: 'create' })}
        >
          {t('staff.add')}
        </button>
      </div>
      <FeatureNotice message={staffFeature.message} />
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
        {t('staff.showDeactivated')}
      </label>
      {notice && <p role="status">{notice}</p>}

      {accounts.status === 'loading' && <p role="status">{t('staff.loading')}</p>}
      {accounts.status === 'error' && <ApiErrorMessage error={accounts.error} onRetry={reload} />}
      {accounts.status === 'ok' && accounts.data.length === 0 && (
        <p className="placeholder">{t('staff.empty')}</p>
      )}
      {accounts.status === 'ok' && accounts.data.length > 0 && (
        <>
          <p className="hint">{t('staff.ownRowHint')}</p>
          <div className="table-wrapper">
            <table aria-labelledby={headingId}>
              <thead>
                <tr>
                  <th scope="col">{t('staff.columns.email')}</th>
                  <th scope="col">{t('staff.columns.name')}</th>
                  <th scope="col">{t('staff.columns.role')}</th>
                  <th scope="col">{t('staff.columns.store')}</th>
                  <th scope="col">{t('staff.columns.status')}</th>
                  <th scope="col">{t('staff.columns.twoFactor')}</th>
                  <th scope="col">{t('staff.columns.created')}</th>
                  <th scope="col">{t('staff.columns.lastLogin')}</th>
                  <th scope="col">{t('staff.columns.actions')}</th>
                </tr>
              </thead>
              <tbody>
                {accounts.data.map((account) => {
                  const own = isOwn(account)
                  const deactivated = account.status === 'deactivated'
                  return (
                    <tr key={account.id} className={deactivated ? 'status-removed' : undefined}>
                      <td>
                        {account.email}
                        {own && <span className="you"> {t('staff.you')}</span>}
                      </td>
                      <td>{account.name ?? t('staff.noName')}</td>
                      <td>{roleText(account.role)}</td>
                      <td>{account.storeName ?? t('staff.noStore')}</td>
                      <td>
                        <span className={`status ${deactivated ? 'status-closed' : 'status-open'}`}>
                          {t(`staff.status.${account.status}`)}
                        </span>
                      </td>
                      <td>{account.twoFactorRequired ? t('staff.yes') : t('staff.no')}</td>
                      <td>{formatDate(account.createdAt)}</td>
                      <td>
                        {account.lastLoginAt ? formatDate(account.lastLoginAt) : t('staff.never')}
                      </td>
                      <td>
                        <div className="row-actions">
                          <button
                            type="button"
                            className="secondary"
                            disabled={own || deactivated || !staffFeature.enabled}
                            aria-label={t('staff.actions.roleFor', { email: account.email })}
                            onClick={() => setDialog({ kind: 'role', account })}
                          >
                            {t('staff.actions.role')}
                          </button>
                          <button
                            type="button"
                            className="secondary"
                            disabled={own || !staffFeature.enabled}
                            aria-label={t(
                              deactivated
                                ? 'staff.actions.reactivateFor'
                                : 'staff.actions.deactivateFor',
                              { email: account.email },
                            )}
                            onClick={() => setDialog({ kind: 'status', account })}
                          >
                            {t(deactivated ? 'staff.actions.reactivate' : 'staff.actions.deactivate')}
                          </button>
                          <button
                            type="button"
                            className="secondary"
                            disabled={deactivated || !staffFeature.enabled}
                            aria-label={t('staff.actions.setupFor', { email: account.email })}
                            onClick={() => setDialog({ kind: 'setup', account })}
                          >
                            {t('staff.actions.setup')}
                          </button>
                        </div>
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        </>
      )}

      {dialog?.kind === 'create' && <CreateStaffDialog onCreated={addRow} onClose={close} />}
      {dialog?.kind === 'role' && (
        <ChangeRoleDialog account={dialog.account} onChanged={replaceRow} onClose={close} />
      )}
      {dialog?.kind === 'status' && (
        <StatusDialog account={dialog.account} onChanged={replaceRow} onClose={close} />
      )}
      {dialog?.kind === 'setup' && <SetupLinkDialog account={dialog.account} onClose={close} />}
    </section>
  )
}

import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { listPartners, type Partner } from '../api/partners.ts'
import PartnerFormDialog from './PartnerFormDialog.tsx'
import PartnerStatusDialog from './PartnerStatusDialog.tsx'

const INCLUDE_DEACTIVATED = 'includeDeactivated'

type DialogState = { kind: 'create' } | { kind: 'edit' | 'status'; partner: Partner } | null

function sortByName(partners: Partner[]): Partner[] {
  return [...partners].sort((a, b) => a.storeName.localeCompare(b.storeName))
}

/** Lists the partner stores and onboards, edits and deactivates them. */
export default function PartnersPage() {
  const { t } = useTranslation()
  const api = useApiClient()
  const headingId = useId()
  const [searchParams, setSearchParams] = useSearchParams()
  const includeDeactivated = searchParams.get(INCLUDE_DEACTIVATED) === 'true'
  const [partners, setPartners, reload] = useResource(`partners:${includeDeactivated}`, (signal) =>
    listPartners(api, includeDeactivated, signal),
  )
  const [dialog, setDialog] = useState<DialogState>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const close = () => setDialog(null)

  const saved = (partner: Partner, created: boolean) => {
    if (partners.status === 'ok') {
      setPartners(
        created
          ? sortByName([...partners.data, partner])
          : sortByName(partners.data.map((item) => (item.id === partner.id ? partner : item))),
      )
    }
    setNotice(t(created ? 'partners.create.listNotice' : 'partners.edit.listNotice', { store: partner.storeName }))
  }
  const statusChanged = (changed: Partner, message: string) => {
    if (partners.status === 'ok') {
      setPartners(
        includeDeactivated || changed.status === 'active'
          ? partners.data.map((item) => (item.id === changed.id ? changed : item))
          : partners.data.filter((item) => item.id !== changed.id),
      )
    }
    setNotice(message)
  }

  return (
    <section aria-labelledby={headingId}>
      <div className="toolbar">
        <h2 id={headingId}>{t('partners.title')}</h2>
        <button type="button" onClick={() => setDialog({ kind: 'create' })}>
          {t('partners.add')}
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
        {t('partners.showDeactivated')}
      </label>
      {notice && <p role="status">{notice}</p>}

      {partners.status === 'loading' && <p role="status">{t('partners.loading')}</p>}
      {partners.status === 'error' && <ApiErrorMessage error={partners.error} onRetry={reload} />}
      {partners.status === 'ok' && partners.data.length === 0 && (
        <p className="placeholder">{t('partners.empty')}</p>
      )}
      {partners.status === 'ok' && partners.data.length > 0 && (
        <div className="table-wrapper">
          <table aria-labelledby={headingId}>
            <thead>
              <tr>
                <th scope="col">{t('partners.columns.store')}</th>
                <th scope="col">{t('partners.columns.address')}</th>
                <th scope="col">{t('partners.columns.accounts')}</th>
                <th scope="col">{t('partners.columns.contact')}</th>
                <th scope="col">{t('partners.columns.status')}</th>
                <th scope="col">{t('partners.columns.actions')}</th>
              </tr>
            </thead>
            <tbody>
              {partners.data.map((partner) => {
                const deactivated = partner.status === 'deactivated'
                return (
                  <tr key={partner.id} className={deactivated ? 'status-removed' : undefined}>
                    <th scope="row">{partner.storeName}</th>
                    <td>{partner.address}</td>
                    <td>
                      <ul className="plain-list">
                        {partner.staff.map((account) => (
                          <li key={account.id}>
                            {account.email}{' '}
                            <span className="hint">({t(`staff.roles.${account.role}`)})</span>
                          </li>
                        ))}
                      </ul>
                    </td>
                    <td>{partner.contactEmail}</td>
                    <td>
                      <span className={`status ${deactivated ? 'status-closed' : 'status-open'}`}>
                        {t(`staff.status.${partner.status}`)}
                      </span>
                    </td>
                    <td>
                      <div className="row-actions">
                        <button
                          type="button"
                          className="secondary"
                          aria-label={t('partners.actions.editFor', { store: partner.storeName })}
                          onClick={() => setDialog({ kind: 'edit', partner })}
                        >
                          {t('partners.actions.edit')}
                        </button>
                        <button
                          type="button"
                          className="secondary"
                          aria-label={t(
                            deactivated
                              ? 'partners.actions.reactivateFor'
                              : 'partners.actions.deactivateFor',
                            { store: partner.storeName },
                          )}
                          onClick={() => setDialog({ kind: 'status', partner })}
                        >
                          {t(deactivated ? 'partners.actions.reactivate' : 'partners.actions.deactivate')}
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

      {dialog?.kind === 'create' && (
        <PartnerFormDialog onSaved={saved} onClose={close} />
      )}
      {dialog?.kind === 'edit' && (
        <PartnerFormDialog partner={dialog.partner} onSaved={saved} onClose={close} />
      )}
      {dialog?.kind === 'status' && (
        <PartnerStatusDialog partner={dialog.partner} onChanged={statusChanged} onClose={close} />
      )}
    </section>
  )
}

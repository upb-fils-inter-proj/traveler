import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useApiClient, useResource } from '../api/hooks.ts'
import { listTourists, type Tourist } from '../api/tourists.ts'
import FeatureNotice from '../features/FeatureNotice.tsx'
import { useFeature } from '../features/useFeature.ts'
import '../stats/stats.css'
import TouristError from './TouristError.tsx'
import TouristStatusDialog from './TouristStatusDialog.tsx'
import { touristName } from './touristName.ts'

/**
 * Finds tourist accounts and deactivates or reactivates them. Shows the minimum personal data.
 * The accounts come from the tourist backend, so while the users feature is off the page only
 * says why.
 */
export default function TouristsPage() {
  const { t } = useTranslation()
  const users = useFeature('users')
  const headingId = useId()
  if (!users.enabled) {
    return (
      <section aria-labelledby={headingId}>
        <h2 id={headingId}>{t('tourists.title')}</h2>
        <FeatureNotice message={users.message} />
      </section>
    )
  }
  return <TouristsContent />
}

function TouristsContent() {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const headingId = useId()
  const searchId = useId()
  const [draft, setDraft] = useState('')
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const [tourists, setTourists, reload] = useResource(`tourists:${query}:${page}`, (signal) =>
    listTourists(api, query, page, signal),
  )
  const [selected, setSelected] = useState<Tourist | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const formatDate = (value: string) =>
    new Intl.DateTimeFormat(i18n.resolvedLanguage, { dateStyle: 'medium', timeStyle: 'short' }).format(
      new Date(value),
    )

  const search = (value: string) => {
    setQuery(value.trim())
    setPage(0)
    setNotice(null)
  }
  const changed = (tourist: Tourist, message: string) => {
    if (tourists.status === 'ok') {
      setTourists({
        ...tourists.data,
        items: tourists.data.items.map((item) => (item.id === tourist.id ? tourist : item)),
      })
    }
    setNotice(message)
  }

  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId}>{t('tourists.title')}</h2>
      <p className="hint">{t('tourists.intro')}</p>
      <form
        className="field-row filters"
        role="search"
        onSubmit={(event) => {
          event.preventDefault()
          search(draft)
        }}
      >
        <div className="field">
          <label htmlFor={searchId}>{t('tourists.search')}</label>
          <input
            id={searchId}
            type="search"
            maxLength={100}
            value={draft}
            onChange={(event) => setDraft(event.target.value)}
          />
        </div>
        <div className="field button-row">
          <button type="submit">{t('tourists.searchButton')}</button>
          {query !== '' && (
            <button
              type="button"
              className="secondary"
              onClick={() => {
                setDraft('')
                search('')
              }}
            >
              {t('tourists.clear')}
            </button>
          )}
        </div>
      </form>
      {notice && <p role="status">{notice}</p>}

      {tourists.status === 'loading' && <p role="status">{t('tourists.loading')}</p>}
      {tourists.status === 'error' && <TouristError error={tourists.error} onRetry={reload} />}
      {tourists.status === 'ok' && tourists.data.items.length === 0 && (
        <p className="placeholder" role="status">
          {query === '' ? t('tourists.empty') : t('tourists.noMatch', { query })}
        </p>
      )}
      {tourists.status === 'ok' && tourists.data.items.length > 0 && (
        <>
          <div className="table-wrapper">
            <table aria-labelledby={headingId}>
              <thead>
                <tr>
                  <th scope="col">{t('tourists.columns.name')}</th>
                  <th scope="col">{t('tourists.columns.phone')}</th>
                  <th scope="col">{t('tourists.columns.status')}</th>
                  <th scope="col">{t('tourists.columns.created')}</th>
                  <th scope="col">{t('tourists.columns.lastLogin')}</th>
                  <th scope="col">{t('tourists.columns.actions')}</th>
                </tr>
              </thead>
              <tbody>
                {tourists.data.items.map((tourist) => {
                  const deactivated = tourist.status === 'deactivated'
                  const name = touristName(tourist, t)
                  return (
                    <tr key={tourist.id} className={deactivated ? 'status-removed' : undefined}>
                      <th scope="row">{name}</th>
                      <td>{tourist.phoneMasked ?? t('tourists.noProfile')}</td>
                      <td>
                        <span className={`status ${deactivated ? 'status-closed' : 'status-open'}`}>
                          {t(`tourists.status.${tourist.status}`)}
                        </span>
                      </td>
                      <td>{formatDate(tourist.createdAt)}</td>
                      <td>
                        {tourist.lastLoginAt ? formatDate(tourist.lastLoginAt) : t('tourists.neverSignedIn')}
                      </td>
                      <td>
                        <button
                          type="button"
                          className="secondary"
                          aria-label={t(
                            deactivated ? 'tourists.actions.reactivateFor' : 'tourists.actions.deactivateFor',
                            { name },
                          )}
                          onClick={() => setSelected(tourist)}
                        >
                          {t(deactivated ? 'tourists.actions.reactivate' : 'tourists.actions.deactivate')}
                        </button>
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
          <nav className="paging" aria-label={t('tourists.paging.label')}>
            <button
              type="button"
              className="secondary"
              disabled={tourists.data.page <= 0}
              onClick={() => setPage(tourists.data.page - 1)}
            >
              {t('tourists.paging.previous')}
            </button>
            <span aria-live="polite">
              {t('tourists.paging.position', {
                page: tourists.data.page + 1,
                pages: Math.max(tourists.data.totalPages, 1),
              })}
            </span>
            <button
              type="button"
              className="secondary"
              disabled={tourists.data.page + 1 >= tourists.data.totalPages}
              onClick={() => setPage(tourists.data.page + 1)}
            >
              {t('tourists.paging.next')}
            </button>
          </nav>
        </>
      )}

      {selected && (
        <TouristStatusDialog tourist={selected} onChanged={changed} onClose={() => setSelected(null)} />
      )}
    </section>
  )
}

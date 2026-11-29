import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useSearchParams } from 'react-router'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { listAttractions } from '../api/attractions.ts'
import { useApiClient, useResource } from '../api/hooks.ts'
import { attractionPath, NEW_ATTRACTION_PATH } from '../sections.ts'
import DangerBadge from './DangerBadge.tsx'
import StatusLabel from './StatusLabel.tsx'

const INCLUDE_REMOVED = 'includeRemoved'
const DANGEROUS_ONLY = 'dangerousOnly'

export default function AttractionListPage() {
  const { t } = useTranslation()
  const api = useApiClient()
  const headingId = useId()
  const [searchParams, setSearchParams] = useSearchParams()
  const includeRemoved = searchParams.get(INCLUDE_REMOVED) === 'true'
  const dangerousOnly = searchParams.get(DANGEROUS_ONLY) === 'true'
  const [attractions, , reload] = useResource(`attractions:${includeRemoved}`, (signal) =>
    listAttractions(api, includeRemoved, signal),
  )

  const setFilter = (name: string, on: boolean) => {
    const next = new URLSearchParams(searchParams)
    if (on) next.set(name, 'true')
    else next.delete(name)
    setSearchParams(next, { replace: true })
  }
  const shown =
    attractions.status === 'ok'
      ? attractions.data.filter((attraction) => !dangerousOnly || attraction.dangerFlag)
      : []

  return (
    <section aria-labelledby={headingId}>
      <div className="toolbar">
        <h2 id={headingId}>{t('attractions.title')}</h2>
        <Link className="button" to={NEW_ATTRACTION_PATH}>
          {t('attractions.add')}
        </Link>
      </div>
      <div className="filters">
        <label className="checkbox">
          <input
            type="checkbox"
            checked={includeRemoved}
            onChange={(event) => setFilter(INCLUDE_REMOVED, event.target.checked)}
          />
          {t('attractions.showRemoved')}
        </label>
        <label className="checkbox">
          <input
            type="checkbox"
            checked={dangerousOnly}
            onChange={(event) => setFilter(DANGEROUS_ONLY, event.target.checked)}
          />
          {t('danger.filter')}
        </label>
      </div>

      {attractions.status === 'loading' && <p role="status">{t('attractions.loading')}</p>}
      {attractions.status === 'error' && (
        <ApiErrorMessage error={attractions.error} onRetry={reload} />
      )}
      {attractions.status === 'ok' && shown.length === 0 && (
        <p className="placeholder">
          {t(dangerousOnly ? 'danger.noneFlagged' : 'attractions.empty')}
        </p>
      )}
      {attractions.status === 'ok' && shown.length > 0 && (
        <div className="table-wrapper">
          <table aria-labelledby={headingId}>
            <thead>
              <tr>
                <th scope="col">{t('attractions.columns.nameRo')}</th>
                <th scope="col">{t('attractions.columns.nameEn')}</th>
                <th scope="col">{t('attractions.columns.status')}</th>
                <th scope="col" className="number">
                  {t('attractions.columns.points')}
                </th>
                <th scope="col" className="number">
                  {t('attractions.columns.version')}
                </th>
              </tr>
            </thead>
            <tbody>
              {shown.map((attraction) => (
                <tr key={attraction.id} className={`status-${attraction.status}`}>
                  <td>
                    <Link to={attractionPath(attraction.id)}>
                      {attraction.translations.ro.name}
                    </Link>
                  </td>
                  <td>{attraction.translations.en.name}</td>
                  <td>
                    <StatusLabel status={attraction.status} />
                    {attraction.dangerFlag && <DangerBadge attraction={attraction} />}
                  </td>
                  <td className="number">{attraction.pointValue}</td>
                  <td className="number">{attraction.version}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}

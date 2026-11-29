import { lazy, Suspense } from 'react'
import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { getStatistics, type StatsQuery, type StatsTotals } from '../api/statistics.ts'
import ChartBoundary from './ChartBoundary.tsx'
import { dayFormat, numberFormat } from './format.ts'

// Recharts is the biggest dependency of the app, so it is only loaded when a chart is shown.
const DaysChart = lazy(() => import('./DaysChart.tsx'))

const TOTALS: readonly (keyof StatsTotals)[] = [
  'claims',
  'routeInclusions',
  'redemptions',
  'pointsSpent',
]

/** Totals, the per-day chart and the per-attraction table. Each part loads without blocking the page. */
export default function OverviewTab({ query }: { query: StatsQuery }) {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const formatNumber = numberFormat(i18n.resolvedLanguage)
  const formatDay = dayFormat(i18n.resolvedLanguage)
  const [stats, , reload] = useResource(`stats:${query.attractionId}:${query.from}:${query.to}`, (signal) =>
    getStatistics(api, query, signal),
  )

  if (stats.status === 'loading') return <p role="status">{t('stats.loading')}</p>
  if (stats.status === 'error') return <ApiErrorMessage error={stats.error} onRetry={reload} />

  const { totals, days, attractions } = stats.data
  const empty = TOTALS.every((key) => totals[key] === 0)

  return (
    <>
      <p role="status" className="visually-hidden">
        {t('stats.updated', { from: formatDay(stats.data.from), to: formatDay(stats.data.to) })}
      </p>
      <h3>{t('stats.totals.title')}</h3>
      <dl className="stats-cards">
        {TOTALS.map((key) => (
          <div key={key} className="stats-card">
            <dt>{t(`stats.totals.${key}`)}</dt>
            <dd>{formatNumber(totals[key])}</dd>
          </div>
        ))}
      </dl>
      {empty && <p className="placeholder">{t('stats.empty')}</p>}

      <h3>{t('stats.chart.title')}</h3>
      {days.length > 0 && (
        <ChartBoundary fallback={<p role="status">{t('stats.chart.failed')}</p>}>
          <Suspense
            fallback={
              <p className="stats-chart-placeholder" role="status">
                {t('stats.chart.loading')}
              </p>
            }
          >
            <DaysChart days={days} from={stats.data.from} to={stats.data.to} />
          </Suspense>
        </ChartBoundary>
      )}
      <details className="stats-details">
        <summary>{t('stats.chart.tableToggle')}</summary>
        <div className="table-wrapper">
          <table>
            <caption className="visually-hidden">{t('stats.chart.tableCaption')}</caption>
            <thead>
              <tr>
                <th scope="col">{t('stats.chart.day')}</th>
                <th scope="col" className="number">{t('stats.totals.claims')}</th>
                <th scope="col" className="number">{t('stats.totals.routeInclusions')}</th>
                <th scope="col" className="number">{t('stats.totals.redemptions')}</th>
              </tr>
            </thead>
            <tbody>
              {days.map((day) => (
                <tr key={day.day}>
                  <th scope="row">{formatDay(day.day)}</th>
                  <td className="number">{formatNumber(day.claims)}</td>
                  <td className="number">{formatNumber(day.routeInclusions)}</td>
                  <td className="number">{formatNumber(day.redemptions)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>

      <h3>{t('stats.attractions.title')}</h3>
      {attractions.length === 0 ? (
        <p className="placeholder">{t('stats.attractions.empty')}</p>
      ) : (
        <div className="table-wrapper">
          <table>
            <caption className="visually-hidden">{t('stats.attractions.caption')}</caption>
            <thead>
              <tr>
                <th scope="col">{t('stats.attractions.name')}</th>
                <th scope="col" className="number">{t('stats.totals.claims')}</th>
                <th scope="col" className="number">{t('stats.totals.routeInclusions')}</th>
              </tr>
            </thead>
            <tbody>
              {attractions.map((attraction) => (
                <tr key={attraction.attractionId}>
                  <th scope="row">{attraction.name}</th>
                  <td className="number">{formatNumber(attraction.claims)}</td>
                  <td className="number">{formatNumber(attraction.routeInclusions)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  )
}

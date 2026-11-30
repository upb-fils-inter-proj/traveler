import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { getStoreStatistics } from '../api/myStore.ts'
import './scan.css'

const DEFAULT_DAYS = 30
const MAX_DAYS = 366
const DAY_MS = 86_400_000

/** A date as YYYY-MM-DD in the browser's time zone. */
function isoDate(date: Date): string {
  const month = String(date.getMonth() + 1).padStart(2, '0')
  const day = String(date.getDate()).padStart(2, '0')
  return `${date.getFullYear()}-${month}-${day}`
}

function defaultRange() {
  const today = new Date()
  const start = new Date(today.getFullYear(), today.getMonth(), today.getDate() - (DEFAULT_DAYS - 1))
  return { from: isoDate(start), to: isoDate(today) }
}

type RangeProblem = 'missing' | 'order' | 'tooLong' | null

function problemOf(from: string, to: string): RangeProblem {
  if (from === '' || to === '') return 'missing'
  if (from > to) return 'order'
  const days = (Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / DAY_MS + 1
  return days > MAX_DAYS ? 'tooLong' : null
}

/** The partner's own redemptions and points per reward and per day, as aggregated numbers. */
export default function MyStatisticsPage() {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const headingId = useId()
  const errorId = useId()
  const [initial] = useState(defaultRange)
  const [from, setFrom] = useState(initial.from)
  const [to, setTo] = useState(initial.to)
  const [applied, setApplied] = useState(initial)
  const problem = problemOf(from, to)

  const [stats, , reload] = useResource(`${applied.from}|${applied.to}`, (signal) =>
    getStoreStatistics(api, applied.from, applied.to, signal),
  )

  function change(nextFrom: string, nextTo: string) {
    setFrom(nextFrom)
    setTo(nextTo)
    if (problemOf(nextFrom, nextTo) === null) setApplied({ from: nextFrom, to: nextTo })
  }

  const formatDay = (value: string) =>
    new Intl.DateTimeFormat(i18n.resolvedLanguage, { dateStyle: 'medium', timeZone: 'UTC' }).format(
      new Date(`${value}T00:00:00Z`),
    )

  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId}>{t('partnerStats.title')}</h2>
      <p className="hint">{t('partnerStats.hint')}</p>

      <fieldset className="stats-range">
        <legend>{t('partnerStats.range')}</legend>
        <div className="field">
          <label htmlFor="stats-from">{t('partnerStats.from')}</label>
          <input
            id="stats-from"
            type="date"
            value={from}
            max={to || undefined}
            aria-invalid={problem !== null}
            aria-describedby={problem ? errorId : undefined}
            onChange={(event) => change(event.target.value, to)}
          />
        </div>
        <div className="field">
          <label htmlFor="stats-to">{t('partnerStats.to')}</label>
          <input
            id="stats-to"
            type="date"
            value={to}
            min={from || undefined}
            aria-invalid={problem !== null}
            aria-describedby={problem ? errorId : undefined}
            onChange={(event) => change(from, event.target.value)}
          />
        </div>
        {problem && (
          <p id={errorId} className="field-error" role="alert">
            {t(`partnerStats.errors.${problem}`, { max: MAX_DAYS })}
          </p>
        )}
      </fieldset>

      {stats.status === 'loading' && <p role="status">{t('partnerStats.loading')}</p>}
      {stats.status === 'error' && <ApiErrorMessage error={stats.error} onRetry={stats.error.code === 'NO_STORE' ? undefined : reload} />}
      {stats.status === 'ok' && stats.data.rewards.length === 0 && stats.data.days.every((d) => d.redemptions === 0) && (
        <p className="placeholder">{t('partnerStats.empty')}</p>
      )}
      {stats.status === 'ok' && stats.data.rewards.length > 0 && (
        <RewardsTable rewards={stats.data.rewards} />
      )}
      {stats.status === 'ok' && stats.data.days.length > 0 && (
        <DayBars days={stats.data.days} formatDay={formatDay} />
      )}
    </section>
  )
}

function RewardsTable({ rewards }: { rewards: { rewardId: string; title: string; redemptions: number; pointsSpent: number }[] }) {
  const { t } = useTranslation()
  const redemptions = rewards.reduce((sum, item) => sum + item.redemptions, 0)
  const points = rewards.reduce((sum, item) => sum + item.pointsSpent, 0)
  return (
    <>
      <h3>{t('partnerStats.perReward')}</h3>
      <div className="table-wrapper">
        <table aria-label={t('partnerStats.perReward')}>
          <thead>
            <tr>
              <th scope="col">{t('partnerStats.columns.reward')}</th>
              <th scope="col">{t('partnerStats.columns.redemptions')}</th>
              <th scope="col">{t('partnerStats.columns.points')}</th>
            </tr>
          </thead>
          <tbody>
            {rewards.map((item) => (
              <tr key={item.rewardId}>
                <th scope="row">{item.title}</th>
                <td>{item.redemptions}</td>
                <td>{item.pointsSpent}</td>
              </tr>
            ))}
          </tbody>
          <tfoot>
            <tr>
              <th scope="row">{t('partnerStats.total')}</th>
              <td>{redemptions}</td>
              <td>{points}</td>
            </tr>
          </tfoot>
        </table>
      </div>
    </>
  )
}

function DayBars({
  days,
  formatDay,
}: {
  days: { day: string; redemptions: number }[]
  formatDay: (value: string) => string
}) {
  const { t } = useTranslation()
  const max = Math.max(1, ...days.map((item) => item.redemptions))
  return (
    <>
      <h3>{t('partnerStats.perDay')}</h3>
      <ul className="bar-list" aria-label={t('partnerStats.perDay')}>
        {days.map((item) => (
          <li key={item.day}>
            <span className="bar-label">{formatDay(item.day)}</span>
            <span className="bar-track" aria-hidden="true">
              <span className="bar-fill" style={{ width: `${(item.redemptions / max) * 100}%` }} />
            </span>
            <span className="bar-value">{item.redemptions}</span>
          </li>
        ))}
      </ul>
    </>
  )
}

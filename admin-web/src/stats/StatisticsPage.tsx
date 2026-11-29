import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { listAttractions } from '../api/attractions.ts'
import { useApiClient, useResource } from '../api/hooks.ts'
import { checkRange, defaultRange } from '../api/statistics.ts'
import { useStaff } from '../auth/staff.ts'
import OverviewTab from './OverviewTab.tsx'
import RewardsTab from './RewardsTab.tsx'
import './stats.css'

type Tab = 'overview' | 'rewards'

/** Statistics for City Administrators and Traveler Administration. The Rewards tab is for the latter only. */
export default function StatisticsPage() {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const { role } = useStaff()
  const headingId = useId()
  const attractionId = useId()
  const fromId = useId()
  const toId = useId()
  const rangeErrorId = useId()
  const initial = defaultRange()
  const [attraction, setAttraction] = useState('')
  const [from, setFrom] = useState(initial.from)
  const [to, setTo] = useState(initial.to)
  const [tab, setTab] = useState<Tab>('overview')
  // The filter is a convenience: when the list cannot be loaded, "all attractions" still works.
  const [attractions] = useResource('stats-attractions', (signal) =>
    listAttractions(api, true, signal),
  )
  const canSeeRewards = role === 'traveler_admin'
  const problem = checkRange(from, to)
  const shown: Tab = canSeeRewards ? tab : 'overview'
  const tabs: Tab[] = canSeeRewards ? ['overview', 'rewards'] : ['overview']

  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId}>{t('stats.title')}</h2>
      <p className="hint">{t('stats.intro')}</p>

      <form className="field-row filters" aria-label={t('stats.filters')} onSubmit={(e) => e.preventDefault()}>
        {shown === 'overview' && (
          <div className="field">
            <label htmlFor={attractionId}>{t('stats.attraction')}</label>
            <select
              id={attractionId}
              value={attraction}
              onChange={(event) => setAttraction(event.target.value)}
            >
              <option value="">{t('stats.allAttractions')}</option>
              {(attractions.status === 'ok' ? attractions.data : []).map((item) => (
                <option key={item.id} value={item.id}>
                  {item.translations[i18n.resolvedLanguage === 'ro' ? 'ro' : 'en'].name}
                </option>
              ))}
            </select>
          </div>
        )}
        <div className="field">
          <label htmlFor={fromId}>{t('stats.from')}</label>
          <input
            id={fromId}
            type="date"
            value={from}
            max={to || undefined}
            aria-invalid={problem !== null}
            aria-describedby={problem === null ? undefined : rangeErrorId}
            onChange={(event) => setFrom(event.target.value)}
          />
        </div>
        <div className="field">
          <label htmlFor={toId}>{t('stats.to')}</label>
          <input
            id={toId}
            type="date"
            value={to}
            min={from || undefined}
            aria-invalid={problem !== null}
            aria-describedby={problem === null ? undefined : rangeErrorId}
            onChange={(event) => setTo(event.target.value)}
          />
        </div>
      </form>
      {problem === null ? (
        <p className="hint">{t('stats.rangeHint')}</p>
      ) : (
        <p id={rangeErrorId} className="field-error" role="alert">
          {t(`stats.range.${problem}`)}
        </p>
      )}

      {canSeeRewards && (
        <div className="stats-tabs" role="tablist" aria-label={t('stats.tabs.label')}>
          {tabs.map((name) => (
            <button
              key={name}
              type="button"
              role="tab"
              id={`${headingId}-tab-${name}`}
              aria-selected={shown === name}
              aria-controls={`${headingId}-panel`}
              className="secondary"
              onClick={() => setTab(name)}
            >
              {t(`stats.tabs.${name}`)}
            </button>
          ))}
        </div>
      )}
      <div
        id={`${headingId}-panel`}
        role={canSeeRewards ? 'tabpanel' : undefined}
        aria-labelledby={canSeeRewards ? `${headingId}-tab-${shown}` : undefined}
      >
        {problem === null &&
          (shown === 'overview' ? (
            <OverviewTab query={{ attractionId: attraction, from, to }} />
          ) : (
            <RewardsTab from={from} to={to} />
          ))}
      </div>
    </section>
  )
}

import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { useApiClient, useResource } from '../api/hooks.ts'
import { getRewardStatistics } from '../api/statistics.ts'
import { numberFormat } from './format.ts'

/** Redemptions per reward and store. Only Traveler Administration gets here. */
export default function RewardsTab({ from, to }: { from: string; to: string }) {
  const { t, i18n } = useTranslation()
  const api = useApiClient()
  const formatNumber = numberFormat(i18n.resolvedLanguage)
  const [stats, , reload] = useResource(`stats-rewards:${from}:${to}`, (signal) =>
    getRewardStatistics(api, { from, to }, signal),
  )

  if (stats.status === 'loading') return <p role="status">{t('stats.rewards.loading')}</p>
  if (stats.status === 'error') return <ApiErrorMessage error={stats.error} onRetry={reload} />

  const rows = stats.data.rewards
  const redemptions = rows.reduce((sum, row) => sum + row.redemptions, 0)
  const pointsSpent = rows.reduce((sum, row) => sum + row.pointsSpent, 0)

  return (
    <>
      <h3>{t('stats.rewards.title')}</h3>
      {rows.length === 0 ? (
        <p className="placeholder">{t('stats.rewards.empty')}</p>
      ) : (
        <div className="table-wrapper">
          <table>
            <caption className="visually-hidden">{t('stats.rewards.caption')}</caption>
            <thead>
              <tr>
                <th scope="col">{t('stats.rewards.reward')}</th>
                <th scope="col">{t('stats.rewards.store')}</th>
                <th scope="col" className="number">{t('stats.rewards.redemptions')}</th>
                <th scope="col" className="number">{t('stats.rewards.pointsSpent')}</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => (
                <tr key={`${row.rewardId}:${row.partnerId}`}>
                  <th scope="row">{row.title}</th>
                  <td>{row.storeName}</td>
                  <td className="number">{formatNumber(row.redemptions)}</td>
                  <td className="number">{formatNumber(row.pointsSpent)}</td>
                </tr>
              ))}
            </tbody>
            <tfoot>
              <tr>
                <th scope="row" colSpan={2}>{t('stats.rewards.total')}</th>
                <td className="number">{formatNumber(redemptions)}</td>
                <td className="number">{formatNumber(pointsSpent)}</td>
              </tr>
            </tfoot>
          </table>
        </div>
      )}
    </>
  )
}

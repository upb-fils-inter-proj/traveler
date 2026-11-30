import { useTranslation } from 'react-i18next'
import type { Attraction } from '../api/attractions.ts'

/** Red badge of a flagged attraction. The warning text is its tooltip. */
export default function DangerBadge({ attraction }: { attraction: Pick<Attraction, 'dangerMessage'> }) {
  const { t } = useTranslation()
  return (
    <span
      className="badge badge-danger"
      title={t('danger.badgeTitle', { message: attraction.dangerMessage ?? '' })}
    >
      <span aria-hidden="true">⚠ </span>
      {t('danger.badge')}
    </span>
  )
}

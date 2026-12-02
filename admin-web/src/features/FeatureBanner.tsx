import { useTranslation } from 'react-i18next'
import { useFeatureFlags } from './useFeature.ts'

/** Names the features that are unavailable for this role; nothing while all work. */
export default function FeatureBanner() {
  const { t } = useTranslation()
  const { unavailable } = useFeatureFlags()
  if (unavailable.length === 0) return null
  const names = unavailable.map((key) => t(`features.names.${key}`)).join(', ')
  return (
    <div className="feature-banner" role="status">
      {t('features.banner', { names })}
    </div>
  )
}

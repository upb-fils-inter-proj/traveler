import { useTranslation } from 'react-i18next'
import FeatureNotice from '../features/FeatureNotice.tsx'
import { useFeature } from '../features/useFeature.ts'
import { Link, NavLink, Outlet } from 'react-router'
import { useStaff } from '../auth/staff.ts'
import { PARTNER_PATH, PARTNER_SCAN_PATH, PARTNER_STATISTICS_PATH } from '../sections.ts'

/** The pages of the Partner section. Only a partner gets the scanner and the statistics. */
export default function PartnerLayout() {
  const { t } = useTranslation()
  const isPartner = useStaff().role === 'partner'
  const scanner = useFeature('scanner')
  return (
    <>
      {isPartner && (
        <>
          <p>
            {scanner.enabled ? (
              <Link to={PARTNER_SCAN_PATH} className="scan-launch">
                {t('scan.button')}
              </Link>
            ) : (
              <button type="button" className="scan-launch" disabled aria-describedby="scan-off">
                {t('scan.button')}
              </button>
            )}
          </p>
          <div id="scan-off">
            <FeatureNotice message={scanner.message} />
          </div>
          <div className="sub-menu" role="group" aria-label={t('partnerStats.menu')}>
            <ul>
              <li>
                <NavLink to={PARTNER_PATH} end>
                  {t('partnerStats.myStore')}
                </NavLink>
              </li>
              <li>
                <NavLink to={PARTNER_STATISTICS_PATH}>{t('partnerStats.title')}</NavLink>
              </li>
            </ul>
          </div>
        </>
      )}
      <Outlet />
    </>
  )
}

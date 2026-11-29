import { useTranslation } from 'react-i18next'
import { Outlet } from 'react-router'
import { canManageAttractions } from '../api/attractions.ts'
import { useStaff } from './staff.ts'

/**
 * Layout route that only renders the attraction screens for City
 * Administrators and Traveler Administration. The role comes from
 * RequireStaff, which has already loaded it.
 */
export default function RequireAttractionAccess() {
  const { t } = useTranslation()
  const { role } = useStaff()

  if (!canManageAttractions(role)) {
    return (
      <div className="notice" role="alert">
        <p className="notice-title">{t('access.deniedTitle')}</p>
        <p>{t('access.denied')}</p>
      </div>
    )
  }
  return <Outlet />
}

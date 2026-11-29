import { useTranslation } from 'react-i18next'
import { Outlet } from 'react-router'
import { fetchMe } from '../api/attractions.ts'
import { useApiClient, useResource } from '../api/hooks.ts'
import { isStaffRole } from '../sections.ts'
import LoadingScreen from './LoadingScreen.tsx'
import NoStaffAccessPage from './NoStaffAccessPage.tsx'
import StaffErrorPage from './StaffErrorPage.tsx'
import { StaffContext } from './staff.ts'

/**
 * Layout route that asks the admin backend who the user is, once, and only
 * renders its children for active staff. Anyone else (403, or a role this app
 * does not know) gets the no access screen, so no admin data is ever shown.
 * The staff member is available below through `useStaff`.
 */
export default function RequireStaff() {
  const { t } = useTranslation()
  const api = useApiClient()
  const [me, , reload] = useResource('me', (signal) => fetchMe(api, signal))

  if (me.status === 'loading') {
    return <LoadingScreen message={t('access.checking')} />
  }
  if (me.status === 'error') {
    return me.error.status === 403 ? (
      <NoStaffAccessPage />
    ) : (
      <StaffErrorPage error={me.error} onRetry={reload} />
    )
  }
  if (!isStaffRole(me.data.role)) {
    return <NoStaffAccessPage />
  }
  return (
    <StaffContext.Provider value={{ email: me.data.email, role: me.data.role }}>
      <Outlet />
    </StaffContext.Provider>
  )
}

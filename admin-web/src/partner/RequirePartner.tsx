import { Navigate, Outlet } from 'react-router'
import { useStaff } from '../auth/staff.ts'
import { PARTNER_PATH } from '../sections.ts'

/** The scanner and the store statistics belong to a partner's own store: nobody else sees them. */
export default function RequirePartner() {
  return useStaff().role === 'partner' ? <Outlet /> : <Navigate to={PARTNER_PATH} replace />
}

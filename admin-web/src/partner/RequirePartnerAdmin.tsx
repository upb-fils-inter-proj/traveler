import { Navigate, Outlet } from 'react-router'
import { useStaff } from '../auth/staff.ts'
import { PARTNER_PATH } from '../sections.ts'

/** The rewards of a store are managed by its partner admins only; a plain partner goes back. */
export default function RequirePartnerAdmin() {
  return useStaff().role === 'partner_admin' ? <Outlet /> : <Navigate to={PARTNER_PATH} replace />
}

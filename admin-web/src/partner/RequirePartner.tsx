import { Navigate, Outlet } from 'react-router'
import { useStaff } from '../auth/staff.ts'
import { isPartnerRole, PARTNER_PATH } from '../sections.ts'

/** The scanner and the store statistics belong to the accounts of a store: nobody else sees them. */
export default function RequirePartner() {
  return isPartnerRole(useStaff().role) ? <Outlet /> : <Navigate to={PARTNER_PATH} replace />
}

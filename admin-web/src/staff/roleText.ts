import { useTranslation } from 'react-i18next'
import type { StaffRole } from '../sections.ts'

const ROLE_KEYS = {
  city_admin: 'staff.roles.city_admin',
  partner: 'staff.roles.partner',
  partner_admin: 'staff.roles.partner_admin',
  traveler_admin: 'staff.roles.traveler_admin',
} as const

/** Translates a staff role. */
export function useRoleText() {
  const { t } = useTranslation()
  return (role: StaffRole) => t(ROLE_KEYS[role])
}

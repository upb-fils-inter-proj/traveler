import { STAFF_ROLES } from '../api/staff.ts'
import { isPartnerRole, type StaffRole } from '../sections.ts'

export const NAME_MAX = 120

export type StaffIssue =
  | 'emailRequired'
  | 'emailInvalid'
  | 'nameRequired'
  | 'nameTooLong'
  | 'roleRequired'
  | 'storeRequired'

export interface StaffFormValues {
  email: string
  name: string
  /** Empty until a role is chosen. */
  role: StaffRole | ''
  /** The store of the two partner roles. */
  partnerId: string
}

export const EMPTY_STAFF_FORM: StaffFormValues = { email: '', name: '', role: '', partnerId: '' }

const EMAIL_FORMAT = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

/**
 * The checks of the API contract: a valid email, a name of 1 to 120 characters, a role and, for
 * the two partner roles, a store.
 */
export function validateStaff(
  values: StaffFormValues,
): Partial<Record<keyof StaffFormValues, StaffIssue>> {
  const issues: Partial<Record<keyof StaffFormValues, StaffIssue>> = {}
  const email = values.email.trim()
  const name = values.name.trim()
  if (email === '') issues.email = 'emailRequired'
  else if (!EMAIL_FORMAT.test(email)) issues.email = 'emailInvalid'
  if (name === '') issues.name = 'nameRequired'
  else if (name.length > NAME_MAX) issues.name = 'nameTooLong'
  if (values.role === '' || !STAFF_ROLES.includes(values.role)) issues.role = 'roleRequired'
  else if (isPartnerRole(values.role) && values.partnerId === '') issues.partnerId = 'storeRequired'
  return issues
}

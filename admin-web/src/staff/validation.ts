import { STAFF_ROLES } from '../api/staff.ts'
import type { StaffRole } from '../sections.ts'

export const NAME_MAX = 120

export type StaffIssue =
  | 'emailRequired'
  | 'emailInvalid'
  | 'nameRequired'
  | 'nameTooLong'
  | 'roleRequired'

export interface StaffFormValues {
  email: string
  name: string
  /** Empty until a role is chosen. */
  role: StaffRole | ''
}

export const EMPTY_STAFF_FORM: StaffFormValues = { email: '', name: '', role: '' }

const EMAIL_FORMAT = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

/** The checks of the API contract: a valid email, a name of 1 to 120 characters and a role. */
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
  return issues
}

import type { LatLon } from '../api/attractions.ts'
import { parseDecimal } from '../attractions/formValues.ts'

export const STORE_NAME_MAX = 120
export const ADDRESS_MAX = 300
export const EMAIL_MAX = 254
export const ACCOUNT_NAME_MAX = 120

export type AccountChoice = 'new' | 'existing'

export interface PartnerFormValues {
  storeName: string
  address: string
  lat: string
  lon: string
  contactEmail: string
  account: AccountChoice
  accountEmail: string
  accountName: string
  staffUserId: string
}

export const EMPTY_PARTNER_FORM: PartnerFormValues = {
  storeName: '',
  address: '',
  lat: '',
  lon: '',
  contactEmail: '',
  account: 'new',
  accountEmail: '',
  accountName: '',
  staffUserId: '',
}

/** Field names as the API reports them. */
export type PartnerField =
  | 'storeName'
  | 'address'
  | 'location'
  | 'location.lat'
  | 'location.lon'
  | 'contactEmail'
  | 'newAccount.email'
  | 'newAccount.name'
  | 'staffUserId'

export const PARTNER_FIELDS: readonly PartnerField[] = [
  'storeName',
  'address',
  'location',
  'location.lat',
  'location.lon',
  'contactEmail',
  'newAccount.email',
  'newAccount.name',
  'staffUserId',
]

export type PartnerIssue =
  | { code: 'required' | 'emailInvalid' | 'number' | 'latitudeRange' | 'longitudeRange' | 'locationRequired' }
  | { code: 'tooLong'; max: number }

const EMAIL_FORMAT = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

function checkEmail(value: string, required: boolean): PartnerIssue | undefined {
  const email = value.trim()
  if (email === '') return required ? { code: 'required' } : undefined
  if (!EMAIL_FORMAT.test(email)) return { code: 'emailInvalid' }
  if (email.length > EMAIL_MAX) return { code: 'tooLong', max: EMAIL_MAX }
  return undefined
}

function checkText(value: string, max: number): PartnerIssue | undefined {
  const text = value.trim()
  if (text === '') return { code: 'required' }
  return text.length > max ? { code: 'tooLong', max } : undefined
}

/** The position of the pin when both coordinates are valid. */
export function pinOf(values: Pick<PartnerFormValues, 'lat' | 'lon'>): LatLon | null {
  const lat = parseDecimal(values.lat)
  const lon = parseDecimal(values.lon)
  if (lat === null || lon === null || Math.abs(lat) > 90 || Math.abs(lon) > 180) return null
  return { lat, lon }
}

/** The checks of the API contract, so most mistakes are caught before sending. */
export function validatePartner(
  values: PartnerFormValues,
  mode: 'create' | 'edit',
): Partial<Record<PartnerField, PartnerIssue>> {
  const issues: Partial<Record<PartnerField, PartnerIssue>> = {}
  const set = (field: PartnerField, issue: PartnerIssue | undefined) => {
    if (issue) issues[field] = issue
  }
  set('storeName', checkText(values.storeName, STORE_NAME_MAX))
  set('address', checkText(values.address, ADDRESS_MAX))

  const lat = values.lat.trim()
  const lon = values.lon.trim()
  if (lat === '' && lon === '') {
    issues.location = { code: 'locationRequired' }
  } else {
    const coordinate = (
      text: string,
      max: number,
      range: 'latitudeRange' | 'longitudeRange',
    ): PartnerIssue | undefined => {
      if (text === '') return { code: 'required' }
      const number = parseDecimal(text)
      if (number === null) return { code: 'number' }
      return Math.abs(number) > max ? { code: range } : undefined
    }
    set('location.lat', coordinate(lat, 90, 'latitudeRange'))
    set('location.lon', coordinate(lon, 180, 'longitudeRange'))
  }

  set('contactEmail', checkEmail(values.contactEmail, mode === 'edit'))
  if (mode === 'create') {
    if (values.account === 'new') {
      set('newAccount.email', checkEmail(values.accountEmail, true))
      set('newAccount.name', checkText(values.accountName, ACCOUNT_NAME_MAX))
    } else if (values.staffUserId === '') {
      issues.staffUserId = { code: 'required' }
    }
  }
  return issues
}

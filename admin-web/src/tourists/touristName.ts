import type { TFunction } from 'i18next'
import type { Tourist } from '../api/tourists.ts'

/** The full name, or a label with the account id while the profile is not completed. */
export function touristName(tourist: Tourist, t: TFunction): string {
  const name = [tourist.firstName, tourist.lastName].filter((part) => part).join(' ')
  return name !== '' ? name : t('tourists.unnamed', { id: tourist.id })
}

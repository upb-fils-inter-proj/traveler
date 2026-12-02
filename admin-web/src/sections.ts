/** Route of the City Administrator section, which holds the attractions. */
export const CITY_ADMINISTRATOR_PATH = '/city-administrator'

/** Route of the Traveler Administration section, which holds the staff accounts. */
export const TRAVELER_ADMINISTRATION_PATH = '/traveler-administration'

/** Route of the Partner section, which holds the account's own store. */
export const PARTNER_PATH = '/partner'

/** The staff roles the admin backend reports in `GET /admin/me`. */
export type StaffRole = 'city_admin' | 'traveler_admin' | 'partner' | 'partner_admin'

export function isStaffRole(role: string): role is StaffRole {
  return (
    role === 'city_admin' ||
    role === 'traveler_admin' ||
    role === 'partner' ||
    role === 'partner_admin'
  )
}

/** The two roles that belong to one store: a partner scans, a partner admin also manages rewards. */
export function isPartnerRole(role: StaffRole): role is 'partner' | 'partner_admin' {
  return role === 'partner' || role === 'partner_admin'
}

/** The administration sections, in the order of the side menu, with the roles that may use each. */
export const SECTIONS = [
  {
    path: CITY_ADMINISTRATOR_PATH,
    titleKey: 'sections.cityAdministrator',
    roles: ['city_admin', 'traveler_admin'],
  },
  { path: PARTNER_PATH, titleKey: 'sections.partner', roles: ['partner', 'partner_admin'] },
  {
    path: TRAVELER_ADMINISTRATION_PATH,
    titleKey: 'sections.travelerAdministration',
    roles: ['traveler_admin'],
  },
] as const satisfies readonly { path: string; titleKey: string; roles: readonly StaffRole[] }[]

/** The sections a role may use, in menu order. */
export function sectionsForRole(role: StaffRole) {
  return SECTIONS.filter((section) => (section.roles as readonly StaffRole[]).includes(role))
}

/** The section a role lands on: the first one it may use. */
export function defaultSectionPath(role: StaffRole): string {
  return sectionsForRole(role)[0]?.path ?? CITY_ADMINISTRATOR_PATH
}

/** Routes of the attraction screens, inside the City Administrator section. */
export const ATTRACTION_LIST_PATH = CITY_ADMINISTRATOR_PATH
export const NEW_ATTRACTION_PATH = `${CITY_ADMINISTRATOR_PATH}/attractions/new`

export function attractionPath(id: string): string {
  return `${CITY_ADMINISTRATOR_PATH}/attractions/${encodeURIComponent(id)}`
}

/** Pages of Traveler Administration. The staff accounts are the first one. */
export const STAFF_PATH = TRAVELER_ADMINISTRATION_PATH
export const PARTNERS_PATH = `${TRAVELER_ADMINISTRATION_PATH}/partners`
export const REWARDS_PATH = `${TRAVELER_ADMINISTRATION_PATH}/rewards`
export const REMOVALS_PATH = `${TRAVELER_ADMINISTRATION_PATH}/removals`

/** Pages of the Partner section, for the account's own store. */
export const PARTNER_REWARDS_PATH = `${PARTNER_PATH}/rewards`
export const PARTNER_SCAN_PATH = `${PARTNER_PATH}/scan`
export const PARTNER_STATISTICS_PATH = `${PARTNER_PATH}/statistics`

/** The statistics page, inside the City Administrator section. */
export const STATISTICS_PATH = `${CITY_ADMINISTRATOR_PATH}/statistics`

/** The tourist accounts page, inside Traveler Administration. */
export const TOURISTS_PATH = `${TRAVELER_ADMINISTRATION_PATH}/tourists`

import { useTranslation } from 'react-i18next'
import { NavLink, Outlet } from 'react-router'
import { useFeature } from '../features/useFeature.ts'
import {
  PARTNERS_PATH,
  REMOVALS_PATH,
  REWARDS_PATH,
  STAFF_PATH,
  TOURISTS_PATH,
} from '../sections.ts'

/** The pages of Traveler Administration, as a second-level menu above the page. */
export default function TravelerAdminLayout() {
  const { t } = useTranslation()
  const users = useFeature('users')
  const pages = [
    { to: STAFF_PATH, label: t('travelerAdmin.staff'), end: true },
    { to: PARTNERS_PATH, label: t('travelerAdmin.partners'), end: false },
    { to: REWARDS_PATH, label: t('travelerAdmin.rewards'), end: false },
    { to: REMOVALS_PATH, label: t('travelerAdmin.removals'), end: false },
    { to: TOURISTS_PATH, label: t('travelerAdmin.tourists'), end: false },
  ]
  return (
    <>
      <nav className="sub-menu" aria-label={t('travelerAdmin.menu')}>
        <ul>
          {pages.map((page) => (
            <li key={page.to}>
              {page.to === TOURISTS_PATH && !users.enabled ? (
                <span className="feature-disabled" aria-disabled="true" title={users.message ?? undefined}>
                  {page.label}
                </span>
              ) : (
                <NavLink to={page.to} end={page.end}>
                  {page.label}
                </NavLink>
              )}
            </li>
          ))}
        </ul>
      </nav>
      <Outlet />
    </>
  )
}

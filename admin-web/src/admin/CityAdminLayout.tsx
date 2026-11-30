import { useTranslation } from 'react-i18next'
import { NavLink, Outlet } from 'react-router'
import { ATTRACTION_LIST_PATH, STATISTICS_PATH } from '../sections.ts'

/** The pages of the City Administrator section: the attractions and the statistics. */
export default function CityAdminLayout() {
  const { t } = useTranslation()
  const pages = [
    { to: ATTRACTION_LIST_PATH, label: t('cityAdmin.attractions'), end: true },
    { to: STATISTICS_PATH, label: t('cityAdmin.statistics'), end: false },
  ]
  return (
    <>
      <nav className="sub-menu" aria-label={t('cityAdmin.menu')}>
        <ul>
          {pages.map((page) => (
            <li key={page.to}>
              <NavLink to={page.to} end={page.end}>
                {page.label}
              </NavLink>
            </li>
          ))}
        </ul>
      </nav>
      <Outlet />
    </>
  )
}

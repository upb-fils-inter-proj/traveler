import { useTranslation } from 'react-i18next'
import { NavLink } from 'react-router'
import { useStaff } from '../auth/staff.ts'
import { sectionsForRole } from '../sections.ts'

export default function SideMenu() {
  const { t } = useTranslation()
  const { role } = useStaff()

  return (
    <nav className="side-menu" aria-label={t('menu.label')}>
      <ul>
        {sectionsForRole(role).map((section) => (
          <li key={section.path}>
            <NavLink to={section.path}>{t(section.titleKey)}</NavLink>
          </li>
        ))}
      </ul>
    </nav>
  )
}

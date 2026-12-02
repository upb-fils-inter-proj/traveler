import { useTranslation } from 'react-i18next'
import { Outlet } from 'react-router'
import UserInfo from '../auth/UserInfo.tsx'
import FeatureBanner from '../features/FeatureBanner.tsx'
import FeatureFlagsProvider from '../features/FeatureFlagsProvider.tsx'
import LanguageSwitcher from '../i18n/LanguageSwitcher.tsx'
import SideMenu from './SideMenu.tsx'

/** Header, side menu and the page of the current section, with the banner of unavailable features. */
export default function AppLayout() {
  const { t } = useTranslation()

  return (
    <FeatureFlagsProvider>
      <div className="app-layout">
        <header className="app-header">
          <img className="app-logo" src="/traveler-logo.svg" alt={t('app.name')} />
          <div className="app-header-actions">
            <LanguageSwitcher />
            <UserInfo />
          </div>
        </header>
        <SideMenu />
        <main className="app-content">
          <FeatureBanner />
          <Outlet />
        </main>
      </div>
    </FeatureFlagsProvider>
  )
}

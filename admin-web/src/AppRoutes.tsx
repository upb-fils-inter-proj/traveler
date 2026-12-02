import { Navigate, Route, Routes } from 'react-router'
import AttractionListPage from './attractions/AttractionListPage.tsx'
import EditAttractionPage from './attractions/EditAttractionPage.tsx'
import NewAttractionPage from './attractions/NewAttractionPage.tsx'
import CallbackPage from './auth/CallbackPage.tsx'
import LoginPage from './auth/LoginPage.tsx'
import RequireAttractionAccess from './auth/RequireAttractionAccess.tsx'
import RequireAuth from './auth/RequireAuth.tsx'
import RequireSection from './auth/RequireSection.tsx'
import RequireStaff from './auth/RequireStaff.tsx'
import { useStaff } from './auth/staff.ts'
import AppLayout from './layout/AppLayout.tsx'
import CityAdminLayout from './admin/CityAdminLayout.tsx'
import TravelerAdminLayout from './admin/TravelerAdminLayout.tsx'
import { CALLBACK_PATH, LOGIN_PATH } from './paths.ts'
import MyRewardsPage from './partner/MyRewardsPage.tsx'
import MyStatisticsPage from './partner/MyStatisticsPage.tsx'
import MyStorePage from './partner/MyStorePage.tsx'
import PartnerLayout from './partner/PartnerLayout.tsx'
import RequirePartner from './partner/RequirePartner.tsx'
import RequirePartnerAdmin from './partner/RequirePartnerAdmin.tsx'
import ScanVoucherPage from './partner/ScanVoucherPage.tsx'
import PartnersPage from './partners/PartnersPage.tsx'
import RemovalsPage from './rewards/RemovalsPage.tsx'
import RewardsPage from './rewards/RewardsPage.tsx'
import SectionPage from './sections/SectionPage.tsx'
import {
  CITY_ADMINISTRATOR_PATH,
  defaultSectionPath,
  SECTIONS,
  TRAVELER_ADMINISTRATION_PATH,
} from './sections.ts'
import StaffAccountsPage from './staff/StaffAccountsPage.tsx'
import StatisticsPage from './stats/StatisticsPage.tsx'
import TouristsPage from './tourists/TouristsPage.tsx'

/** The root path opens the first section the user's role may use. */
function StaffHome() {
  return <Navigate to={defaultSectionPath(useStaff().role)} replace />
}

export default function AppRoutes() {
  return (
    <Routes>
      <Route path={LOGIN_PATH} element={<LoginPage />} />
      <Route path={CALLBACK_PATH} element={<CallbackPage />} />
      <Route element={<RequireAuth />}>
        <Route element={<RequireStaff />}>
          <Route element={<AppLayout />}>
            <Route index element={<StaffHome />} />
            {SECTIONS.map((section) => (
              <Route key={section.path} element={<RequireSection path={section.path} />}>
                {section.path === CITY_ADMINISTRATOR_PATH ? (
                  <Route
                    path={section.path}
                    element={
                      <SectionPage titleKey={section.titleKey}>
                        <RequireAttractionAccess />
                      </SectionPage>
                    }
                  >
                    <Route element={<CityAdminLayout />}>
                      <Route index element={<AttractionListPage />} />
                      <Route path="statistics" element={<StatisticsPage />} />
                    </Route>
                    <Route path="attractions/new" element={<NewAttractionPage />} />
                    <Route path="attractions/:id" element={<EditAttractionPage />} />
                  </Route>
                ) : section.path === TRAVELER_ADMINISTRATION_PATH ? (
                  <Route
                    path={section.path}
                    element={
                      <SectionPage titleKey={section.titleKey}>
                        <TravelerAdminLayout />
                      </SectionPage>
                    }
                  >
                    <Route index element={<StaffAccountsPage />} />
                    <Route path="partners" element={<PartnersPage />} />
                    <Route path="rewards" element={<RewardsPage />} />
                    <Route path="removals" element={<RemovalsPage />} />
                    <Route path="tourists" element={<TouristsPage />} />
                  </Route>
                ) : (
                  <Route
                    path={section.path}
                    element={
                      <SectionPage titleKey={section.titleKey}>
                        <PartnerLayout />
                      </SectionPage>
                    }
                  >
                    <Route index element={<MyStorePage />} />
                    <Route element={<RequirePartnerAdmin />}>
                      <Route path="rewards" element={<MyRewardsPage />} />
                    </Route>
                    <Route element={<RequirePartner />}>
                      <Route path="scan" element={<ScanVoucherPage />} />
                      <Route path="statistics" element={<MyStatisticsPage />} />
                    </Route>
                  </Route>
                )}
              </Route>
            ))}
          </Route>
        </Route>
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  )
}

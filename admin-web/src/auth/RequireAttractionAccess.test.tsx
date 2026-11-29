import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { describe, expect, it } from 'vitest'
import { setLanguage } from '../i18n/index.ts'
import type { StaffRole } from '../sections.ts'
import RequireAttractionAccess from './RequireAttractionAccess.tsx'
import { StaffContext } from './staff.ts'

function renderGuard(role: StaffRole) {
  return render(
    <StaffContext.Provider value={{ email: 'ana@example.test', role }}>
      <MemoryRouter initialEntries={['/city-administrator']}>
        <Routes>
          <Route path="/city-administrator" element={<RequireAttractionAccess />}>
            <Route index element={<p>attraction screens</p>} />
          </Route>
        </Routes>
      </MemoryRouter>
    </StaffContext.Provider>,
  )
}

describe('RequireAttractionAccess', () => {
  it.each<StaffRole>(['city_admin', 'traveler_admin'])(
    'shows the screens to the role %s',
    (role) => {
      renderGuard(role)

      expect(screen.getByText('attraction screens')).toBeInTheDocument()
    },
  )

  it('shows a no access message to a partner', () => {
    renderGuard('partner')

    expect(screen.getByText('No access')).toBeInTheDocument()
    expect(screen.queryByText('attraction screens')).not.toBeInTheDocument()
  })

  it('shows the no access message in Romanian to a partner', async () => {
    await setLanguage('ro')

    renderGuard('partner')

    expect(screen.getByText('Fără acces')).toBeInTheDocument()
    expect(screen.queryByText('attraction screens')).not.toBeInTheDocument()
  })
})

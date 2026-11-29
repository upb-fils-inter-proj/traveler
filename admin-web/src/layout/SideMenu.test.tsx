import { render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import { StaffContext } from '../auth/staff.ts'
import type { StaffRole } from '../sections.ts'
import SideMenu from './SideMenu.tsx'

function renderMenu(role: StaffRole, path = '/') {
  return render(
    <StaffContext.Provider value={{ email: 'ana@example.test', role }}>
      <MemoryRouter initialEntries={[path]}>
        <SideMenu />
      </MemoryRouter>
    </StaffContext.Provider>,
  )
}

function linkNames() {
  return within(screen.getByRole('navigation', { name: 'Main navigation' }))
    .getAllByRole('link')
    .map((link) => link.textContent)
}

describe('SideMenu', () => {
  it('lists the three sections to a Traveler administrator', () => {
    renderMenu('traveler_admin')

    const links = within(
      screen.getByRole('navigation', { name: 'Main navigation' }),
    ).getAllByRole('link')

    expect(links.map((link) => link.textContent)).toEqual([
      'City Administrator',
      'Partner',
      'Traveler Administration',
    ])
    expect(links.map((link) => link.getAttribute('href'))).toEqual([
      '/city-administrator',
      '/partner',
      '/traveler-administration',
    ])
  })

  it('lists only City Administrator to a city administrator', () => {
    renderMenu('city_admin')

    expect(linkNames()).toEqual(['City Administrator'])
  })

  it('lists only Partner to a partner', () => {
    renderMenu('partner')

    expect(linkNames()).toEqual(['Partner'])
  })

  it('marks the current section', () => {
    renderMenu('traveler_admin', '/partner')

    expect(screen.getByRole('link', { name: 'Partner' })).toHaveAttribute(
      'aria-current',
      'page',
    )
    expect(
      screen.getByRole('link', { name: 'City Administrator' }),
    ).not.toHaveAttribute('aria-current')
  })
})

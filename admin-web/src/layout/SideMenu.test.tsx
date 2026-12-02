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
  it('lists the two administration sections to a Traveler administrator', () => {
    renderMenu('traveler_admin')

    const links = within(
      screen.getByRole('navigation', { name: 'Main navigation' }),
    ).getAllByRole('link')

    // The Partner section belongs to the accounts of a store.
    expect(links.map((link) => link.textContent)).toEqual([
      'City Administrator',
      'Traveler Administration',
    ])
    expect(links.map((link) => link.getAttribute('href'))).toEqual([
      '/city-administrator',
      '/traveler-administration',
    ])
  })

  it('lists only City Administrator to a city administrator', () => {
    renderMenu('city_admin')

    expect(linkNames()).toEqual(['City Administrator'])
  })

  it.each(['partner', 'partner_admin'] as const)('lists only Partner to a %s', (role) => {
    renderMenu(role)

    expect(linkNames()).toEqual(['Partner'])
  })

  it('marks the current section', () => {
    renderMenu('traveler_admin', '/traveler-administration')

    expect(screen.getByRole('link', { name: 'Traveler Administration' })).toHaveAttribute(
      'aria-current',
      'page',
    )
    expect(
      screen.getByRole('link', { name: 'City Administrator' }),
    ).not.toHaveAttribute('aria-current')
  })
})

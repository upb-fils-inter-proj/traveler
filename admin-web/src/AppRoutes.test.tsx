import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AppRoutes from './AppRoutes.tsx'
import { CITY_ADMIN, mockFetch, reply } from './test/api.ts'
import { makeUser, mockAuth } from './test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

function mockStaff(me: { email: string; role: string }) {
  return mockFetch({
    'GET /admin/me': reply.json(me),
    'GET /admin/attractions?includeRemoved=false': reply.json({ items: [] }),
    'GET /admin/staff?includeDeactivated=false': reply.json({ items: [] }),
  })
}

function menuLinks() {
  return within(screen.getByRole('navigation', { name: 'Main navigation' })).getAllByRole('link').map((link) => link.textContent)
}

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

describe('AppRoutes', () => {
  beforeEach(() => {
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(
      mockAuth({ isAuthenticated: true, user: makeUser({ name: 'Ana Pop' }) }),
    )
    mockStaff(CITY_ADMIN)
  })

  it('opens the first section from the root path', async () => {
    renderAt('/')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'City Administrator' }),
    ).toBeInTheDocument()
  })

  it('shows the attractions in the City Administrator section', async () => {
    renderAt('/city-administrator')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'City Administrator' }),
    ).toBeInTheDocument()
    expect(await screen.findByRole('heading', { level: 2, name: 'Attractions' })).toBeInTheDocument()
    expect(document.title).toBe('City Administrator - Traveler Admin')
  })

  it('explains the Partner section to a Traveler administrator and links to the stores', async () => {
    mockStaff({ ...CITY_ADMIN, role: 'traveler_admin' })

    renderAt('/partner')

    expect(await screen.findByRole('heading', { level: 1, name: 'Partner' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Go to Partner stores' })).toHaveAttribute(
      'href',
      '/traveler-administration/partners',
    )
    expect(document.title).toBe('Partner - Traveler Admin')
  })

  it('shows the staff accounts in the Traveler Administration section', async () => {
    mockStaff({ ...CITY_ADMIN, role: 'traveler_admin' })

    renderAt('/traveler-administration')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Traveler Administration' }),
    ).toBeInTheDocument()
    expect(await screen.findByRole('heading', { level: 2, name: 'Staff accounts' })).toBeInTheDocument()
    expect(document.title).toBe('Traveler Administration - Traveler Admin')
  })

  it('moves between sections with the side menu', async () => {
    mockStaff({ ...CITY_ADMIN, role: 'traveler_admin' })
    renderAt('/city-administrator')

    await userEvent.click(await screen.findByRole('link', { name: 'Traveler Administration' }))

    expect(
      screen.getByRole('heading', { level: 1, name: 'Traveler Administration' }),
    ).toBeInTheDocument()
  })

  it('shows the signed-in user in the header', async () => {
    mockStaff({ ...CITY_ADMIN, role: 'partner' })
    renderAt('/partner')

    expect(await screen.findByText('Signed in as Ana Pop')).toBeInTheDocument()
  })

  it('sends an unknown path to the first section', async () => {
    renderAt('/no-such-page')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'City Administrator' }),
    ).toBeInTheDocument()
  })

  it('shows a user without a staff account only the no access screen', async () => {
    mockFetch({ 'GET /admin/me': reply.problem(403, 'Not a staff member') })

    renderAt('/city-administrator')

    expect(await screen.findByRole('heading', { name: 'No access' })).toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'City Administrator' })).not.toBeInTheDocument()
    expect(screen.queryByText('Traveler Admin')).not.toBeInTheDocument()
  })

  it('shows a partner only the Partner section', async () => {
    mockStaff({ ...CITY_ADMIN, role: 'partner' })

    renderAt('/')

    expect(await screen.findByRole('heading', { level: 1, name: 'Partner' })).toBeInTheDocument()
    expect(menuLinks()).toEqual(['Partner'])
  })

  it('shows a city administrator only the City Administrator section', async () => {
    renderAt('/')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'City Administrator' }),
    ).toBeInTheDocument()
    expect(menuLinks()).toEqual(['City Administrator'])
  })

  it('shows a Traveler administrator all three sections', async () => {
    mockStaff({ ...CITY_ADMIN, role: 'traveler_admin' })

    renderAt('/')

    expect(await screen.findByRole('navigation', { name: 'Main navigation' })).toBeInTheDocument()
    expect(menuLinks()).toEqual(['City Administrator', 'Partner', 'Traveler Administration'])
  })

  it.each([
    ['partner', '/city-administrator', 'Partner'],
    ['partner', '/traveler-administration', 'Partner'],
    ['city_admin', '/partner', 'City Administrator'],
    ['city_admin', '/traveler-administration', 'City Administrator'],
  ])('sends the role %s from %s to %s', async (role, path, title) => {
    mockStaff({ ...CITY_ADMIN, role })

    renderAt(path)

    expect(await screen.findByRole('heading', { level: 1, name: title })).toBeInTheDocument()
    expect(menuLinks()).toEqual([title])
  })

  it('offers to try again when the access check fails, without the menu', async () => {
    mockFetch({ 'GET /admin/me': reply.problem(503, 'Database down') })

    renderAt('/partner')

    expect(await screen.findByRole('button', { name: 'Try again' })).toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
  })

  it('keeps a signed-out visitor out of the sections', () => {
    vi.mocked(useAuth).mockReturnValue(mockAuth())

    renderAt('/partner')

    expect(screen.getByRole('button', { name: 'Sign in' })).toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
  })
})

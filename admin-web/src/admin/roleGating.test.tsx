import { render, screen } from '@testing-library/react'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AppRoutes from '../AppRoutes.tsx'
import { CITY_ADMIN, mockFetch, PARTNER, reply } from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

const TRAVELER_ADMIN_PATHS = [
  '/traveler-administration',
  '/traveler-administration/partners',
  '/traveler-administration/rewards',
  '/traveler-administration/removals',
]

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

describe('role gating of the partner and reward screens', () => {
  beforeEach(() => {
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it.each(TRAVELER_ADMIN_PATHS)('sends a partner away from %s to the Partner section', async (path) => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(PARTNER),
      'GET /admin/my-store': reply.json({}),
      'GET /admin/my-store/rewards': reply.json({ items: [] }),
    })
    renderAt(path)

    expect(await screen.findByRole('heading', { level: 1, name: 'Partner' })).toBeInTheDocument()
    expect(screen.queryByRole('navigation', { name: 'Traveler Administration pages' })).not.toBeInTheDocument()
    expect(fetchMock.mock.calls.some(([url]) => String(url).startsWith('/admin/partners'))).toBe(false)
    expect(fetchMock.mock.calls.some(([url]) => String(url).startsWith('/admin/rewards'))).toBe(false)
  })

  it.each([...TRAVELER_ADMIN_PATHS, '/partner'])(
    'sends a city administrator away from %s to the City Administrator section',
    async (path) => {
      const fetchMock = mockFetch({
        'GET /admin/me': reply.json(CITY_ADMIN),
        'GET /admin/attractions?includeRemoved=false': reply.json({ items: [] }),
      })
      renderAt(path)

      expect(
        await screen.findByRole('heading', { level: 1, name: 'City Administrator' }),
      ).toBeInTheDocument()
      expect(fetchMock.mock.calls.some(([url]) => String(url).includes('partners'))).toBe(false)
      expect(fetchMock.mock.calls.some(([url]) => String(url).includes('my-store'))).toBe(false)
      expect(fetchMock.mock.calls.some(([url]) => String(url).includes('reward'))).toBe(false)
    },
  )
})

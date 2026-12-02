import { render, screen } from '@testing-library/react'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AppRoutes from '../AppRoutes.tsx'
import { makePartner, mockFetch, PARTNER, PARTNER_ADMIN, reply, requestsTo } from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

function renderPage(path = '/partner') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

describe('MyStorePage', () => {
  beforeEach(() => {
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it('shows a partner the store, the scanner and the statistics but no rewards', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(PARTNER),
      'GET /admin/my-store': reply.json(makePartner()),
    })
    renderPage()

    expect(await screen.findByRole('heading', { level: 2, name: 'Cafe Central' })).toBeInTheDocument()
    expect(screen.getByText('Strada Republicii 1, Sinaia')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Scan voucher' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'My statistics' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Rewards' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Go to the rewards of your store' })).not.toBeInTheDocument()
    expect(requestsTo(fetchMock, 'GET', '/admin/my-store/rewards')).toHaveLength(0)
  })

  it('shows a partner admin the rewards besides the scanner and the statistics', async () => {
    mockFetch({
      'GET /admin/me': reply.json(PARTNER_ADMIN),
      'GET /admin/my-store': reply.json(makePartner()),
    })
    renderPage()

    expect(await screen.findByRole('heading', { level: 2, name: 'Cafe Central' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Scan voucher' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'My statistics' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Rewards' })).toHaveAttribute('href', '/partner/rewards')
    expect(screen.getByRole('link', { name: 'Go to the rewards of your store' })).toHaveAttribute(
      'href',
      '/partner/rewards',
    )
  })

  it('says when the store is deactivated', async () => {
    mockFetch({
      'GET /admin/me': reply.json(PARTNER),
      'GET /admin/my-store': reply.json(makePartner({ status: 'deactivated' })),
    })
    renderPage()

    expect(
      await screen.findByText('Your store is deactivated. Contact Traveler Administration.'),
    ).toBeInTheDocument()
  })

  it.each([PARTNER, PARTNER_ADMIN])('tells the account %o without a store to contact Traveler Administration', async (staff) => {
    mockFetch({
      'GET /admin/me': reply.json(staff),
      'GET /admin/my-store': reply.problem(404, undefined, undefined, 'NO_STORE'),
    })
    renderPage()

    expect(
      await screen.findByText('Your account has no store yet. Contact Traveler Administration.'),
    ).toBeInTheDocument()
  })
})

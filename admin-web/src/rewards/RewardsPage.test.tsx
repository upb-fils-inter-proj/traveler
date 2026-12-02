import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AppRoutes from '../AppRoutes.tsx'
import { makeReward, mockFetch, reply, TRAVELER_ADMIN } from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

const LIST = '/admin/rewards?includeDeactivated=false'
const LIST_ALL = '/admin/rewards?includeDeactivated=true'
const COFFEE = makeReward()
const TOUR = makeReward({
  id: 'r2',
  title: 'Castle tour',
  pointCost: 400,
  voucherValidDays: 60,
  status: 'deactivated',
  partnerId: 'p2',
  storeName: 'Bakery Peles',
  removalReason: 'We stopped selling it',
  removedAt: '2026-12-15T09:00:00Z',
})

let user: ReturnType<typeof userEvent.setup>

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/traveler-administration/rewards']}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

describe('RewardsPage (Traveler Administration, read only)', () => {
  beforeEach(() => {
    user = userEvent.setup()
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it('lists every reward with its store, points, validity and status', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
      [`GET ${LIST_ALL}`]: reply.json({ items: [TOUR, COFFEE] }),
    })
    renderPage()

    expect(await screen.findByRole('heading', { level: 2, name: 'Rewards' })).toBeInTheDocument()
    const row = within((await screen.findByText('Free coffee')).closest('tr') as HTMLElement)
    expect(row.getByText('Cafe Central')).toBeInTheDocument()
    expect(row.getByText('150')).toBeInTheDocument()
    expect(row.getByText('30')).toBeInTheDocument()
    expect(row.getByText('Active')).toBeInTheDocument()
    expect(screen.queryByText('Castle tour')).not.toBeInTheDocument()

    await user.click(screen.getByLabelText('Show deactivated rewards'))

    const tour = within((await screen.findByText('Castle tour')).closest('tr') as HTMLElement)
    expect(tour.getByText('Bakery Peles')).toBeInTheDocument()
    expect(tour.getByText('Deactivated')).toBeInTheDocument()
    expect(tour.getByText(/Reason: We stopped selling it/)).toBeInTheDocument()
  })

  it('has no way to create, edit, deactivate or assign a reward', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
    })
    renderPage()
    await screen.findByText('Free coffee')

    expect(screen.getByText(/can only view them here/)).toBeInTheDocument()
    expect(within(screen.getByRole('table')).queryByRole('button')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /reward/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('columnheader', { name: 'Actions' })).not.toBeInTheDocument()
    expect(screen.queryByText('New reward')).not.toBeInTheDocument()
  })

  it('says so when there are no rewards', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [] }),
    })
    renderPage()

    expect(await screen.findByText('There are no rewards to show.')).toBeInTheDocument()
  })

  it('marks a reward of a deactivated store', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [makeReward({ storeStatus: 'deactivated' })] }),
    })
    renderPage()

    expect(await screen.findByText('(store deactivated)')).toBeInTheDocument()
  })

  it('shows a request error with a retry', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.problem(502, 'Down'),
    })
    renderPage()

    expect(await screen.findByRole('button', { name: 'Try again' })).toBeInTheDocument()
  })
})

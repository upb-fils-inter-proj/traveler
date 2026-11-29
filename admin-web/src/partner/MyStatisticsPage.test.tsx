import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AppRoutes from '../AppRoutes.tsx'
import { CITY_ADMIN, mockFetch, PARTNER, reply, TRAVELER_ADMIN } from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

const STATS = {
  from: '2026-12-01',
  to: '2026-12-30',
  rewards: [
    { rewardId: 'r1', title: 'Free coffee', redemptions: 12, pointsSpent: 1800 },
    { rewardId: 'r2', title: 'Castle tour', redemptions: 3, pointsSpent: 900 },
  ],
  days: [
    { day: '2026-12-01', redemptions: 4 },
    { day: '2026-12-02', redemptions: 11 },
  ],
}

let user: ReturnType<typeof userEvent.setup>

function renderPage(path = '/partner/statistics') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

function statisticsRequests(fetchMock: ReturnType<typeof mockFetch>) {
  return fetchMock.mock.calls.map(([input]) => String(input)).filter((url) => url.startsWith('/admin/my-store/statistics'))
}

describe('MyStatisticsPage', () => {
  beforeEach(() => {
    user = userEvent.setup()
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
    vi.useFakeTimers({ toFake: ['Date'], now: new Date(2026, 11, 30, 12, 0) })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('asks for the last 30 days and shows redemptions and points per reward, plus per day', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(PARTNER),
      'GET /admin/my-store/statistics?from=2026-12-01&to=2026-12-30': reply.json(STATS),
    })
    renderPage()

    const table = within(await screen.findByRole('table', { name: 'Redemptions per reward' }))
    const coffee = within(table.getByText('Free coffee').closest('tr') as HTMLElement)
    expect(coffee.getByText('12')).toBeInTheDocument()
    expect(coffee.getByText('1800')).toBeInTheDocument()
    const total = within(table.getByText('Total').closest('tr') as HTMLElement)
    expect(total.getByText('15')).toBeInTheDocument()
    expect(total.getByText('2700')).toBeInTheDocument()
    const days = within(screen.getByRole('list', { name: 'Redemptions per day' }))
    expect(days.getAllByRole('listitem')).toHaveLength(2)
    expect(days.getByText('11')).toBeInTheDocument()
    expect(screen.getByLabelText('From')).toHaveValue('2026-12-01')
    expect(screen.getByLabelText('To')).toHaveValue('2026-12-30')
    expect(statisticsRequests(fetchMock)).toHaveLength(1)
  })

  it('loads the new range when a date changes, and refuses an invalid range', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(PARTNER),
      'GET /admin/my-store/statistics?from=2026-12-01&to=2026-12-30': reply.json(STATS),
      'GET /admin/my-store/statistics?from=2026-12-10&to=2026-12-30': reply.json({ ...STATS, rewards: [], days: [] }),
    })
    renderPage()
    await screen.findByRole('table', { name: 'Redemptions per reward' })

    const from = screen.getByLabelText('From')
    await user.clear(from)
    await user.type(from, '2026-12-10')
    expect(await screen.findByText('No voucher was used at your store in this period.')).toBeInTheDocument()

    await user.clear(from)
    await user.type(from, '2025-01-01')
    expect(await screen.findByText('The period can be at most 366 days.')).toBeInTheDocument()
    expect(screen.getByLabelText('From')).toHaveAttribute('aria-invalid', 'true')
    expect(statisticsRequests(fetchMock).every((url) => !url.includes('2025'))).toBe(true)
  })

  it('shows the no store message for a 404 NO_STORE, without Try again', async () => {
    mockFetch({
      'GET /admin/me': reply.json(PARTNER),
      'GET /admin/my-store/statistics?from=2026-12-01&to=2026-12-30': reply.problem(404, undefined, undefined, 'NO_STORE'),
    })
    renderPage()

    expect(
      await screen.findByText('Your account has no store yet. Contact Traveler Administration.'),
    ).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Try again' })).not.toBeInTheDocument()
  })

  it('shows the no store message for a 403 NO_STORE', async () => {
    mockFetch({
      'GET /admin/me': reply.json(PARTNER),
      'GET /admin/my-store/statistics?from=2026-12-01&to=2026-12-30': reply.problem(403, undefined, undefined, 'NO_STORE'),
    })
    renderPage()

    expect(await screen.findByText(/has no store yet/)).toBeInTheDocument()
  })

  it.each([
    ['a traveler administrator', TRAVELER_ADMIN],
    ['a city administrator', CITY_ADMIN],
  ])('does not show the statistics to %s', async (_name, staff) => {
    const fetchMock = mockFetch({ 'GET /admin/me': reply.json(staff) })
    renderPage()

    await screen.findByRole('heading', { level: 1 })
    expect(screen.queryByRole('heading', { name: 'My statistics' })).not.toBeInTheDocument()
    expect(statisticsRequests(fetchMock)).toHaveLength(0)
  })
})

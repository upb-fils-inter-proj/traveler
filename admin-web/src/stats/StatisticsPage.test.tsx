import { fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import i18n from '../i18n/index.ts'
import AppRoutes from '../AppRoutes.tsx'
import { CITY_ADMIN, makeAttraction, mockFetch, PARTNER, reply, TRAVELER_ADMIN } from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))
// Recharts needs a real layout; the stand-in only keeps what the chart is given.
vi.mock('./DaysChart.tsx', () => ({
  default: ({ days }: { days: unknown[] }) => <div data-testid="chart">{days.length} days in the chart</div>,
}))

const ATTRACTIONS = '/admin/attractions?includeRemoved=true'
const DEFAULT_QUERY = '/admin/statistics?from=2026-10-31&to=2026-11-29'
const STATS = {
  from: '2026-10-31',
  to: '2026-11-29',
  attractions: [
    { attractionId: 'a1', name: 'Peleș Castle', claims: 1200, routeInclusions: 340 },
    { attractionId: 'a2', name: 'Sinaia Monastery', claims: 80, routeInclusions: 5 },
  ],
  days: [
    { day: '2026-11-28', claims: 20, routeInclusions: 4, redemptions: 1 },
    { day: '2026-11-29', claims: 30, routeInclusions: 6, redemptions: 2 },
  ],
  totals: { claims: 1280, routeInclusions: 345, redemptions: 3, pointsSpent: 4500 },
}
const EMPTY = {
  ...STATS,
  attractions: [],
  days: [],
  totals: { claims: 0, routeInclusions: 0, redemptions: 0, pointsSpent: 0 },
}
const REWARDS = {
  from: '2026-10-31',
  to: '2026-11-29',
  rewards: [
    { rewardId: 'r1', title: 'Free coffee', partnerId: 'p1', storeName: 'Cafe Central', redemptions: 7, pointsSpent: 1050 },
    { rewardId: 'r2', title: 'Castle tour', partnerId: 'p2', storeName: 'Bakery Peles', redemptions: 2, pointsSpent: 600 },
  ],
}

function renderPage(path = '/city-administrator/statistics') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

function routes(me: { email: string; role: string }, extra: Record<string, ReturnType<typeof reply.json>> = {}) {
  return {
    'GET /admin/me': reply.json(me),
    [`GET ${ATTRACTIONS}`]: reply.json({
      items: [makeAttraction(), makeAttraction({ id: 'a2', translations: { ro: { name: 'Mănăstirea Sinaia', description: '', history: null, sources: null }, en: { name: 'Sinaia Monastery', description: '', history: null, sources: null } } })],
    }),
    ...extra,
  }
}

function urlsCalled(fetchMock: ReturnType<typeof mockFetch>) {
  return fetchMock.mock.calls.map(([url]) => String(url))
}

describe('StatisticsPage', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(2026, 10, 29, 10, 0, 0))
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('asks for the last 30 days of all attractions and shows totals, chart and table', async () => {
    const fetchMock = mockFetch(routes(CITY_ADMIN, { [`GET ${DEFAULT_QUERY}`]: reply.json(STATS) }))
    renderPage()

    expect(await screen.findByRole('heading', { level: 2, name: 'Statistics' })).toBeInTheDocument()
    const totals = within(await screen.findByRole('heading', { name: 'Totals' }).then((h) => h.nextElementSibling as HTMLElement))
    expect(totals.getByText('Claims').nextElementSibling).toHaveTextContent('1,280')
    expect(totals.getByText('Route inclusions').nextElementSibling).toHaveTextContent('345')
    expect(totals.getByText('Redemptions').nextElementSibling).toHaveTextContent('3')
    expect(totals.getByText('Points spent').nextElementSibling).toHaveTextContent('4,500')
    expect(await screen.findByTestId('chart')).toHaveTextContent('2 days in the chart')
    const row = within(screen.getByText('Peleș Castle', { selector: 'th' }).closest('tr') as HTMLElement)
    expect(row.getByText('1,200')).toBeInTheDocument()
    expect(row.getByText('340')).toBeInTheDocument()
    expect(urlsCalled(fetchMock)).toContain(DEFAULT_QUERY)
    expect(screen.getByLabelText('From')).toHaveValue('2026-10-31')
    expect(screen.getByLabelText('To')).toHaveValue('2026-11-29')
  })

  it('also gives the daily numbers as a table next to the chart', async () => {
    mockFetch(routes(CITY_ADMIN, { [`GET ${DEFAULT_QUERY}`]: reply.json(STATS) }))
    renderPage()

    const table = await screen.findByRole('table', { name: 'Claims, route inclusions and redemptions per day', hidden: true })
    const row = within(within(table).getByRole('rowheader', { name: 'Nov 29, 2026', hidden: true }).closest('tr') as HTMLElement)
    expect(row.getAllByRole('cell', { hidden: true }).map((cell) => cell.textContent)).toEqual(['30', '6', '2'])
  })

  it('builds the query from the attraction and the date range', async () => {
    const one = '/admin/statistics?attractionId=a2&from=2026-11-01&to=2026-11-15'
    const fetchMock = mockFetch(
      routes(CITY_ADMIN, {
        [`GET ${DEFAULT_QUERY}`]: reply.json(STATS),
        [`GET /admin/statistics?attractionId=a2&from=2026-10-31&to=2026-11-29`]: reply.json(STATS),
        [`GET /admin/statistics?attractionId=a2&from=2026-11-01&to=2026-11-29`]: reply.json(STATS),
        [`GET ${one}`]: reply.json({ ...STATS, from: '2026-11-01', to: '2026-11-15' }),
      }),
    )
    renderPage()
    await screen.findByTestId('chart')
    await screen.findByRole('option', { name: 'Sinaia Monastery' })

    await userEvent.setup().selectOptions(screen.getByLabelText('Attraction'), 'a2')
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-11-01' } })
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-11-15' } })

    expect(await screen.findByText(/Statistics for Nov 1, 2026 to Nov 15, 2026 loaded/)).toBeInTheDocument()
    expect(urlsCalled(fetchMock)).toContain(one)
  })

  it('does not ask for a range longer than 366 days', async () => {
    const fetchMock = mockFetch(routes(CITY_ADMIN, { [`GET ${DEFAULT_QUERY}`]: reply.json(STATS) }))
    renderPage()
    await screen.findByTestId('chart')

    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2025-01-01' } })

    expect(await screen.findByRole('alert')).toHaveTextContent('The range can be at most 366 days.')
    expect(urlsCalled(fetchMock).filter((url) => url.startsWith('/admin/statistics'))).toEqual([DEFAULT_QUERY])
  })

  it('shows an empty state when nothing happened in the period', async () => {
    mockFetch(routes(CITY_ADMIN, { [`GET ${DEFAULT_QUERY}`]: reply.json(EMPTY) }))
    renderPage()

    expect(await screen.findByText('There is no activity in this period.')).toBeInTheDocument()
    expect(screen.getByText('There are no numbers for this period.')).toBeInTheDocument()
    expect(screen.queryByTestId('chart')).not.toBeInTheDocument()
  })

  it('shows a failure with a retry and does not block the filters', async () => {
    let attempts = 0
    mockFetch(
      routes(CITY_ADMIN, {
        [`GET ${DEFAULT_QUERY}`]: () => (attempts++ === 0 ? reply.problem(500)() : reply.json(STATS)()),
      }),
    )
    renderPage()

    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(screen.getByLabelText('From')).toBeEnabled()
    await userEvent.setup().click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByTestId('chart')).toBeInTheDocument()
  })

  it('shows no names or accounts of tourists', async () => {
    mockFetch(routes(CITY_ADMIN, { [`GET ${DEFAULT_QUERY}`]: reply.json(STATS) }))
    renderPage()
    await screen.findByTestId('chart')

    expect(screen.queryByText(/tourist/i)).toBeInTheDocument() // only in the explanation
    expect(screen.getByText(/No names, accounts or positions of tourists are shown/)).toBeInTheDocument()
    expect(screen.queryByRole('columnheader', { name: /name|account|position|phone/i })).toBeNull()
  })

  it('gives a city administrator no Rewards tab and no Tourist accounts', async () => {
    const fetchMock = mockFetch(routes(CITY_ADMIN, { [`GET ${DEFAULT_QUERY}`]: reply.json(STATS) }))
    renderPage()
    await screen.findByTestId('chart')

    expect(screen.queryByRole('tab', { name: 'Rewards' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Tourist accounts' })).not.toBeInTheDocument()
    expect(urlsCalled(fetchMock).some((url) => url.startsWith('/admin/statistics/rewards'))).toBe(false)
  })

  it('keeps a city administrator out of the tourist accounts', async () => {
    const fetchMock = mockFetch(routes(CITY_ADMIN))
    renderPage('/traveler-administration/tourists')

    expect(await screen.findByRole('heading', { level: 1, name: 'City Administrator' })).toBeInTheDocument()
    expect(urlsCalled(fetchMock).some((url) => url.startsWith('/admin/tourists'))).toBe(false)
  })

  it('sends a partner away from the statistics', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(PARTNER),
      'GET /admin/my-store': reply.json({}),
      'GET /admin/my-store/rewards': reply.json({ items: [] }),
    })
    renderPage()

    expect(await screen.findByRole('heading', { level: 1, name: 'Partner' })).toBeInTheDocument()
    expect(urlsCalled(fetchMock).some((url) => url.startsWith('/admin/statistics'))).toBe(false)
  })

  it('shows Traveler Administration the Rewards tab with redemptions per reward and store', async () => {
    const fetchMock = mockFetch(
      routes(TRAVELER_ADMIN, {
        [`GET ${DEFAULT_QUERY}`]: reply.json(STATS),
        'GET /admin/statistics/rewards?from=2026-10-31&to=2026-11-29': reply.json(REWARDS),
      }),
    )
    renderPage()
    await screen.findByTestId('chart')

    await userEvent.setup().click(screen.getByRole('tab', { name: 'Rewards' }))

    const row = within((await screen.findByText('Free coffee', { selector: 'th' })).closest('tr') as HTMLElement)
    expect(row.getByText('Cafe Central')).toBeInTheDocument()
    expect(row.getByText('7')).toBeInTheDocument()
    expect(row.getByText('1,050')).toBeInTheDocument()
    expect(screen.queryByLabelText('Attraction')).not.toBeInTheDocument()
    expect(urlsCalled(fetchMock)).toContain('/admin/statistics/rewards?from=2026-10-31&to=2026-11-29')
  })

  it('formats numbers and dates in Romanian', async () => {
    await i18n.changeLanguage('ro')
    mockFetch(routes(CITY_ADMIN, { [`GET ${DEFAULT_QUERY}`]: reply.json(STATS) }))
    renderPage()

    expect(await screen.findByRole('heading', { level: 2, name: 'Statistici' })).toBeInTheDocument()
    expect(await screen.findByText('1.280')).toBeInTheDocument()
    expect(screen.getByRole('rowheader', { name: '29 nov. 2026', hidden: true })).toBeInTheDocument()
  })
})

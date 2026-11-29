import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Tourist } from '../api/tourists.ts'
import AppRoutes from '../AppRoutes.tsx'
import { mockFetch, reply, requestsTo, TRAVELER_ADMIN } from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

function makeTourist(overrides: Partial<Tourist> = {}): Tourist {
  return {
    id: 't1',
    firstName: 'Ana',
    lastName: 'Popescu',
    phoneMasked: '+40 7** *** 123',
    status: 'active',
    createdAt: '2026-11-01T10:00:00Z',
    lastLoginAt: '2026-11-20T08:30:00Z',
    ...overrides,
  }
}

const ANA = makeTourist()
const MIHAI = makeTourist({
  id: 't2',
  firstName: 'Mihai',
  lastName: 'Ionescu',
  status: 'deactivated',
  lastLoginAt: null,
})
const FIRST = '/admin/tourists?page=0&size=20'
let user: ReturnType<typeof userEvent.setup>

function page(items: Tourist[], extra: Record<string, number> = {}) {
  return reply.json({ items, page: 0, size: 20, total: items.length, ...extra })
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/traveler-administration/tourists']}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

describe('TouristsPage', () => {
  beforeEach(() => {
    user = userEvent.setup()
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it('lists the minimum data and links the page in the sub-menu', async () => {
    mockFetch({ 'GET /admin/me': reply.json(TRAVELER_ADMIN), [`GET ${FIRST}`]: page([ANA, MIHAI]) })
    renderPage()

    expect(await screen.findByRole('heading', { level: 2, name: 'Tourist accounts' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Tourist accounts' })).toHaveAttribute('aria-current', 'page')
    const row = within((await screen.findByText('Ana Popescu', { selector: 'th' })).closest('tr') as HTMLElement)
    expect(row.getByText('+40 7** *** 123')).toBeInTheDocument()
    expect(row.getByText('Active')).toBeInTheDocument()
    expect(row.getByText(/Nov 1, 2026/)).toBeInTheDocument()
    expect(row.getByText(/Nov 20, 2026/)).toBeInTheDocument()
    expect(screen.getByText('Never')).toBeInTheDocument()
    expect(screen.getAllByRole('columnheader').map((cell) => cell.textContent)).toEqual([
      'Name',
      'Phone (masked)',
      'Status',
      'Created',
      'Last sign-in',
      'Actions',
    ])
  })

  it('shows an account without a profile by its id and without a phone', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${FIRST}`]: page([makeTourist({ id: 't9', firstName: null, lastName: null, phoneMasked: null, status: 'profile_pending' })]),
    })
    renderPage()

    expect(await screen.findByText('Account t9', { selector: 'th' })).toBeInTheDocument()
    expect(screen.getByText('Profile not completed')).toBeInTheDocument()
    expect(screen.getByText('Profile pending')).toBeInTheDocument()
  })

  it('searches by name or id and starts again from the first page', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${FIRST}`]: page([ANA, MIHAI]),
      'GET /admin/tourists?query=mihai&page=0&size=20': page([MIHAI]),
      'GET /admin/tourists?query=zzz&page=0&size=20': page([]),
    })
    renderPage()
    await screen.findByText('Ana Popescu')

    await user.type(screen.getByLabelText('Search by name or account id'), ' mihai{Enter}')
    expect(await screen.findByText('Mihai Ionescu')).toBeInTheDocument()
    expect(screen.queryByText('Ana Popescu')).not.toBeInTheDocument()
    expect(requestsTo(fetchMock, 'GET', '/admin/tourists?query=mihai&page=0&size=20')).toHaveLength(1)

    await user.clear(screen.getByLabelText('Search by name or account id'))
    await user.type(screen.getByLabelText('Search by name or account id'), 'zzz')
    await user.click(screen.getByRole('button', { name: 'Search' }))
    expect(await screen.findByText('No tourist account matches “zzz”.')).toBeInTheDocument()
  })

  it('pages through the accounts, reading the count as total or totalItems', async () => {
    const second = makeTourist({ id: 't3', firstName: 'Elena', lastName: 'Radu' })
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${FIRST}`]: reply.json({ items: [ANA], page: 0, size: 20, totalItems: 25, totalPages: 2 }),
      'GET /admin/tourists?page=1&size=20': reply.json({ items: [second], page: 1, size: 20, total: 25 }),
    })
    renderPage()
    await screen.findByText('Ana Popescu')
    expect(screen.getByText('Page 1 of 2')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Previous' })).toBeDisabled()

    await user.click(screen.getByRole('button', { name: 'Next' }))

    expect(await screen.findByText('Elena Radu')).toBeInTheDocument()
    expect(screen.getByText('Page 2 of 2')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Previous' })).toBeEnabled()
  })

  it('deactivates an account only after a confirmation that explains the effect', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${FIRST}`]: page([ANA]),
      'POST /admin/tourists/t1/deactivate': reply.json({ ...ANA, status: 'deactivated' }),
    })
    renderPage()
    await screen.findByText('Ana Popescu')

    await user.click(screen.getByRole('button', { name: 'Deactivate the account of Ana Popescu' }))
    const dialog = within(screen.getByRole('alertdialog', { name: 'Deactivate this account?' }))
    expect(dialog.getByText(/loses access within 1 minute and is signed out of the app/)).toBeInTheDocument()
    expect(requestsTo(fetchMock, 'POST', '/admin/tourists/t1/deactivate')).toHaveLength(0)

    await user.click(dialog.getByRole('button', { name: 'Deactivate account' }))

    expect(await screen.findByText(/The account of Ana Popescu was deactivated/)).toHaveAttribute('role', 'status')
    expect(requestsTo(fetchMock, 'POST', '/admin/tourists/t1/deactivate')).toHaveLength(1)
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    expect(screen.getByText('Deactivated')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Reactivate the account of Ana Popescu' })).toBeInTheDocument()
  })

  it('does nothing when the confirmation is cancelled', async () => {
    const fetchMock = mockFetch({ 'GET /admin/me': reply.json(TRAVELER_ADMIN), [`GET ${FIRST}`]: page([ANA]) })
    renderPage()
    await screen.findByText('Ana Popescu')

    await user.click(screen.getByRole('button', { name: 'Deactivate the account of Ana Popescu' }))
    await user.click(screen.getByRole('button', { name: 'Cancel' }))

    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    expect(fetchMock.mock.calls.some(([, init]) => init?.method === 'POST')).toBe(false)
  })

  it('reactivates an account after a confirmation', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${FIRST}`]: page([MIHAI]),
      'POST /admin/tourists/t2/reactivate': reply.json({ ...MIHAI, status: 'active' }),
    })
    renderPage()
    await screen.findByText('Mihai Ionescu')

    await user.click(screen.getByRole('button', { name: 'Reactivate the account of Mihai Ionescu' }))
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Reactivate account' }))

    expect(await screen.findByText('The account of Mihai Ionescu was reactivated.')).toBeInTheDocument()
    expect(requestsTo(fetchMock, 'POST', '/admin/tourists/t2/reactivate')).toHaveLength(1)
    expect(screen.getByText('Active')).toBeInTheDocument()
  })

  it('shows the 502 message with a retry when the tourist backend is unavailable', async () => {
    let attempts = 0
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${FIRST}`]: () => (attempts++ === 0 ? reply.problem(502)() : page([ANA])()),
    })
    renderPage()

    expect(await screen.findByRole('alert')).toHaveTextContent('The tourist service did not answer. Nothing was changed.')
    await user.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByText('Ana Popescu')).toBeInTheDocument()
  })

  it('keeps the dialog open with the 502 message when deactivating fails', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${FIRST}`]: page([ANA]),
      'POST /admin/tourists/t1/deactivate': reply.problem(502),
    })
    renderPage()
    await screen.findByText('Ana Popescu')

    await user.click(screen.getByRole('button', { name: 'Deactivate the account of Ana Popescu' }))
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Deactivate account' }))

    expect(await within(screen.getByRole('alertdialog')).findByRole('alert')).toHaveTextContent(
      'The tourist service did not answer',
    )
    expect(requestsTo(fetchMock, 'POST', '/admin/tourists/t1/deactivate')).toHaveLength(1)
    expect(screen.getByText('Active')).toBeInTheDocument()
  })
})

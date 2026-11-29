import { fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { RewardAssignment } from '../api/rewards.ts'
import AppRoutes from '../AppRoutes.tsx'
import {
  makePartner,
  makeReward,
  mockFetch,
  reply,
  requestsTo,
  TRAVELER_ADMIN,
} from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

const LIST = '/admin/rewards?includeDeactivated=false'
const LIST_ALL = '/admin/rewards?includeDeactivated=true'
const STORES = '/admin/partners?includeDeactivated=false'
const CAFE = makePartner()
const BAKERY = makePartner({ id: 'p2', storeName: 'Bakery Peles' })
const COFFEE = makeReward()
const ASSIGNMENT: RewardAssignment = {
  partnerId: 'p1',
  storeName: 'Cafe Central',
  partnerStatus: 'active',
  status: 'active',
  removalReason: null,
  removedAt: null,
  removedBy: null,
}
const TOUR = makeReward({
  id: 'r2',
  title: 'Castle tour',
  pointCost: 500,
  voucherValidDays: 90,
  status: 'deactivated',
  assignments: [],
})

let user: ReturnType<typeof userEvent.setup>

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/traveler-administration/rewards']}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

function bodyOf(init: RequestInit | undefined): Record<string, unknown> {
  return JSON.parse(String(init?.body)) as Record<string, unknown>
}

async function loaded() {
  await screen.findByRole('heading', { level: 2, name: 'Rewards' })
  await screen.findByText(COFFEE.title)
}

function rowOf(title: string) {
  return within(screen.getByText(title).closest('tr') as HTMLElement)
}

describe('RewardsPage', () => {
  beforeEach(() => {
    user = userEvent.setup()
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it('lists the rewards with points, validity, active stores and status', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
      [`GET ${LIST_ALL}`]: reply.json({ items: [COFFEE, TOUR] }),
    })
    renderPage()
    await loaded()

    expect(screen.getAllByRole('columnheader').map((cell) => cell.textContent)).toEqual([
      'Reward',
      'Points',
      'Voucher validity (days)',
      'Active stores',
      'Status',
      'Actions',
    ])
    const coffee = rowOf(COFFEE.title)
    expect(coffee.getByText('150')).toBeInTheDocument()
    expect(coffee.getByText('30')).toBeInTheDocument()
    expect(coffee.getByText('1')).toBeInTheDocument()
    expect(coffee.getByText('Active')).toBeInTheDocument()
    expect(screen.getByText('Changes reach the mobile app within a minute.')).toBeInTheDocument()

    await user.click(screen.getByLabelText('Show deactivated rewards'))

    expect((await screen.findByText(TOUR.title)).closest('tr')).toHaveTextContent('Deactivated')
  })

  it('creates a reward with its stores', async () => {
    const created = makeReward({ id: 'r3', title: 'Hot chocolate', pointCost: 80 })
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
      [`GET ${STORES}`]: reply.json({ items: [BAKERY, CAFE] }),
      'POST /admin/rewards': reply.json(created, 201),
    })
    renderPage()
    await loaded()

    await user.click(screen.getByRole('button', { name: 'New reward' }))
    const dialog = within(screen.getByRole('dialog', { name: 'New reward' }))
    expect(dialog.getByLabelText('Voucher validity (days)')).toHaveValue('30')
    await user.type(dialog.getByLabelText('Title'), '  Hot chocolate ')
    await user.type(dialog.getByLabelText('Description'), 'A cup of hot chocolate')
    await user.type(dialog.getByLabelText('Point cost'), '80')
    await user.click(await dialog.findByLabelText(/Cafe Central/))
    fireEvent.change(dialog.getByLabelText('Available from'), { target: { value: '2026-12-20T08:00' } })
    await user.click(dialog.getByRole('button', { name: 'Create reward' }))

    expect(await screen.findByText('The reward Hot chocolate was created.')).toBeInTheDocument()
    expect(screen.getByText('Hot chocolate')).toBeInTheDocument()
    const body = bodyOf(requestsTo(fetchMock, 'POST', '/admin/rewards')[0])
    expect(body).toEqual({
      title: 'Hot chocolate',
      description: 'A cup of hot chocolate',
      pointCost: 80,
      voucherValidDays: 30,
      availableFrom: new Date('2026-12-20T08:00').toISOString(),
      partnerIds: ['p1'],
    })
  })

  it('checks the fields before sending anything', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
      [`GET ${STORES}`]: reply.json({ items: [CAFE] }),
    })
    renderPage()
    await loaded()

    await user.click(screen.getByRole('button', { name: 'New reward' }))
    const dialog = within(screen.getByRole('dialog', { name: 'New reward' }))
    await user.type(dialog.getByLabelText('Point cost'), '2.5')
    await user.clear(dialog.getByLabelText('Voucher validity (days)'))
    await user.type(dialog.getByLabelText('Voucher validity (days)'), '4000')
    fireEvent.change(dialog.getByLabelText('Available from'), { target: { value: '2026-12-20T08:00' } })
    fireEvent.change(dialog.getByLabelText('Available until'), { target: { value: '2026-12-19T08:00' } })
    await user.click(dialog.getByRole('button', { name: 'Create reward' }))

    expect(dialog.getByText('Some fields need attention.')).toBeInTheDocument()
    expect(dialog.getByLabelText('Title')).toBeInvalid()
    expect(dialog.getByLabelText('Description')).toBeInvalid()
    expect(dialog.getByLabelText('Point cost')).toHaveAccessibleDescription(/Enter a whole number greater than 0\./)
    expect(dialog.getByLabelText('Voucher validity (days)')).toHaveAccessibleDescription(
      /Enter a number between 1 and 3650\./,
    )
    expect(dialog.getByLabelText('Available until')).toHaveAccessibleDescription(
      'The end must be after the start.',
    )
    expect(requestsTo(fetchMock, 'POST', '/admin/rewards')).toHaveLength(0)
  })

  it('shows the server field errors and the deactivated store code', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
      [`GET ${STORES}`]: reply.json({ items: [CAFE] }),
      'POST /admin/rewards': reply.problem(409, undefined, undefined, 'PARTNER_DEACTIVATED'),
    })
    renderPage()
    await loaded()
    await user.click(screen.getByRole('button', { name: 'New reward' }))
    const dialog = within(screen.getByRole('dialog', { name: 'New reward' }))
    await user.type(dialog.getByLabelText('Title'), 'Tea')
    await user.type(dialog.getByLabelText('Description'), 'A tea')
    await user.type(dialog.getByLabelText('Point cost'), '10')
    await user.click(dialog.getByRole('button', { name: 'Create reward' }))

    expect(
      await dialog.findByText('One of the chosen stores is deactivated. Reactivate it or choose another store.'),
    ).toBeInTheDocument()
  })

  it('edits a reward without touching its stores', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
      'PUT /admin/rewards/r1': reply.json({ ...COFFEE, title: 'Free espresso', pointCost: 120 }),
    })
    renderPage()
    await loaded()

    await user.click(screen.getByRole('button', { name: 'Edit Free coffee' }))
    const dialog = within(screen.getByRole('dialog', { name: 'Edit reward' }))
    expect(dialog.getByLabelText('Title')).toHaveValue('Free coffee')
    await user.clear(dialog.getByLabelText('Title'))
    await user.type(dialog.getByLabelText('Title'), 'Free espresso')
    await user.clear(dialog.getByLabelText('Point cost'))
    await user.type(dialog.getByLabelText('Point cost'), '120')
    await user.click(dialog.getByRole('button', { name: 'Save reward' }))

    expect(await screen.findByText('The reward Free espresso was saved.')).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'PUT', '/admin/rewards/r1')[0])).toEqual({
      title: 'Free espresso',
      description: COFFEE.description,
      pointCost: 120,
      voucherValidDays: 30,
    })
    expect(rowOf('Free espresso').getByText('120')).toBeInTheDocument()
  })

  it('assigns more stores to a reward', async () => {
    const both = makeReward({
      assignments: [
        ASSIGNMENT,
        { ...ASSIGNMENT, partnerId: 'p2', storeName: 'Bakery Peles' },
      ],
    })
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
      [`GET ${STORES}`]: reply.json({ items: [BAKERY, CAFE] }),
      'POST /admin/rewards/r1/assignments': reply.json(both),
    })
    renderPage()
    await loaded()

    await user.click(screen.getByRole('button', { name: 'Stores of Free coffee' }))
    const dialog = within(screen.getByRole('dialog', { name: 'Stores of Free coffee' }))
    await user.click(await dialog.findByLabelText('Bakery Peles'))
    expect(dialog.queryByLabelText('Cafe Central')).not.toBeInTheDocument()
    await user.click(dialog.getByRole('button', { name: 'Add selected stores' }))

    expect(await dialog.findByRole('button', { name: 'Take Bakery Peles away' })).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'POST', '/admin/rewards/r1/assignments')[0])).toEqual({
      partnerIds: ['p2'],
    })
    await user.click(dialog.getByRole('button', { name: 'Close' }))
    expect(rowOf('Free coffee').getByText('2')).toBeInTheDocument()
  })

  it('takes a store away with a reason and can assign it again', async () => {
    const removed = makeReward({
      assignments: [
        {
          ...ASSIGNMENT,
          status: 'removed',
          removalReason: 'Machine is broken for a month',
          removedAt: '2026-12-15T09:00:00Z',
          removedBy: 's10',
        },
      ],
    })
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
      [`GET ${STORES}`]: reply.json({ items: [CAFE] }),
      'POST /admin/rewards/r1/assignments/p1/removal': reply.json(removed),
      'POST /admin/rewards/r1/assignments': reply.json(COFFEE),
    })
    renderPage()
    await loaded()
    await user.click(screen.getByRole('button', { name: 'Stores of Free coffee' }))
    await user.click(await screen.findByRole('button', { name: 'Take Cafe Central away' }))

    const reason = within(screen.getByRole('alertdialog', { name: 'Take the reward away from this store?' }))
    await user.type(reason.getByLabelText('Reason'), 'too short')
    expect(reason.getByText('Write at least 10 characters.')).toBeInTheDocument()
    expect(reason.getByRole('button', { name: 'Take away' })).toBeDisabled()
    await user.type(reason.getByLabelText('Reason'), ' no more, 10+')
    await user.click(reason.getByRole('button', { name: 'Take away' }))

    const dialog = within(await screen.findByRole('dialog', { name: 'Stores of Free coffee' }))
    expect(await dialog.findByText(/Reason: Machine is broken for a month/)).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'POST', '/admin/rewards/r1/assignments/p1/removal')[0])).toEqual({
      reason: 'too short no more, 10+',
    })

    await user.click(dialog.getByRole('button', { name: 'Assign again to Cafe Central' }))

    expect(await dialog.findByRole('button', { name: 'Take Cafe Central away' })).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'POST', '/admin/rewards/r1/assignments')[0])).toEqual({
      partnerIds: ['p1'],
    })
  })

  it('deactivates a reward after confirmation and explains that vouchers stay valid', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
      'PUT /admin/rewards/r1/status': reply.json({ ...COFFEE, status: 'deactivated' }),
    })
    renderPage()
    await loaded()

    await user.click(screen.getByRole('button', { name: 'Deactivate Free coffee' }))
    const dialog = within(screen.getByRole('alertdialog', { name: 'Deactivate this reward?' }))
    expect(dialog.getByText(/Vouchers already issued stay valid/)).toBeInTheDocument()
    expect(requestsTo(fetchMock, 'PUT', '/admin/rewards/r1/status')).toHaveLength(0)
    await user.click(dialog.getByRole('button', { name: 'Deactivate reward' }))

    expect(await screen.findByText('The reward Free coffee was deactivated.')).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'PUT', '/admin/rewards/r1/status')[0])).toEqual({
      status: 'deactivated',
    })
    expect(screen.queryByRole('button', { name: 'Edit Free coffee' })).not.toBeInTheDocument()
  })

  it('reactivates a deactivated reward', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [COFFEE] }),
      [`GET ${LIST_ALL}`]: reply.json({ items: [COFFEE, TOUR] }),
      'PUT /admin/rewards/r2/status': reply.json({ ...TOUR, status: 'active' }),
    })
    renderPage()
    await loaded()
    await user.click(screen.getByLabelText('Show deactivated rewards'))
    await screen.findByText(TOUR.title)

    await user.click(screen.getByRole('button', { name: 'Reactivate Castle tour' }))
    await user.click(
      within(screen.getByRole('alertdialog', { name: 'Reactivate this reward?' })).getByRole('button', {
        name: 'Reactivate reward',
      }),
    )

    expect(await screen.findByText('The reward Castle tour was reactivated.')).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'PUT', '/admin/rewards/r2/status')[0])).toEqual({
      status: 'active',
    })
  })

  it('shows the error when the list cannot be loaded', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.problem(403, 'Nope'),
    })
    renderPage()

    expect(await screen.findByText('You are not allowed to do this.')).toBeInTheDocument()
  })
})

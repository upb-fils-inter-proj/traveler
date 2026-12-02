import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AppRoutes from '../AppRoutes.tsx'
import {
  makePartner,
  makePartnerReward,
  mockFetch,
  PARTNER_ADMIN,
  reply,
  requestsTo,
} from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

const COFFEE = makePartnerReward()
const TOUR = makePartnerReward({
  rewardId: 'r2',
  title: 'Castle tour',
  rewardStatus: 'deactivated',
  assignmentStatus: 'removed',
  removalReason: 'We stopped selling it',
  removedAt: '2026-12-15T09:00:00Z',
})
const MY_REWARDS = '/admin/my-store/rewards'
const ME = {
  'GET /admin/me': reply.json(PARTNER_ADMIN),
  'GET /admin/my-store': reply.json(makePartner()),
}

let user: ReturnType<typeof userEvent.setup>

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/partner/rewards']}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

function bodyOf(init: RequestInit | undefined): Record<string, unknown> {
  return JSON.parse(String(init?.body)) as Record<string, unknown>
}

describe('MyRewardsPage', () => {
  beforeEach(() => {
    user = userEvent.setup()
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it('lists the rewards of the own store, deactivated ones with the reason', async () => {
    mockFetch({ ...ME, [`GET ${MY_REWARDS}`]: reply.json({ items: [COFFEE, TOUR] }) })
    renderPage()

    expect(await screen.findByRole('heading', { level: 2, name: 'Rewards of your store' })).toBeInTheDocument()
    const coffee = within((await screen.findByText('Free coffee')).closest('tr') as HTMLElement)
    expect(coffee.getByText('Active')).toBeInTheDocument()
    expect(coffee.getByRole('button', { name: 'Edit Free coffee' })).toBeInTheDocument()
    expect(coffee.getByRole('button', { name: 'Deactivate Free coffee' })).toBeInTheDocument()
    const tour = within(screen.getByText('Castle tour').closest('tr') as HTMLElement)
    expect(tour.getByText('Deactivated')).toBeInTheDocument()
    expect(tour.getByText(/Reason: We stopped selling it/)).toBeInTheDocument()
    expect(tour.queryByRole('button')).not.toBeInTheDocument()
  })

  it('says so when the store has no rewards yet', async () => {
    mockFetch({ ...ME, [`GET ${MY_REWARDS}`]: reply.json({ items: [] }) })
    renderPage()

    expect(await screen.findByText('Your store has no rewards yet. Create the first one.')).toBeInTheDocument()
  })

  it('creates a reward for the own store without sending any store', async () => {
    const created = makePartnerReward({ rewardId: 'r3', title: 'Hot chocolate', pointCost: 90 })
    const fetchMock = mockFetch({
      ...ME,
      [`GET ${MY_REWARDS}`]: reply.json({ items: [COFFEE] }),
      [`POST ${MY_REWARDS}`]: reply.json(created, 201),
    })
    renderPage()
    await screen.findByText('Free coffee')
    await user.click(screen.getByRole('button', { name: 'New reward' }))

    const dialog = within(screen.getByRole('dialog', { name: 'New reward' }))
    expect(dialog.queryByText('Stores')).not.toBeInTheDocument()
    await user.type(dialog.getByLabelText('Title'), 'Hot chocolate')
    await user.type(dialog.getByLabelText('Description'), 'A cup of hot chocolate')
    await user.type(dialog.getByLabelText('Point cost'), '90')
    await user.click(dialog.getByRole('button', { name: 'Create reward' }))

    expect(await screen.findByText('The reward Hot chocolate was created.')).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'POST', MY_REWARDS)[0])).toEqual({
      title: 'Hot chocolate',
      description: 'A cup of hot chocolate',
      pointCost: 90,
      voucherValidDays: 30,
    })
    expect(screen.getByText('Hot chocolate')).toBeInTheDocument()
  })

  it('checks the fields before sending anything', async () => {
    const fetchMock = mockFetch({ ...ME, [`GET ${MY_REWARDS}`]: reply.json({ items: [] }) })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'New reward' }))
    const dialog = within(screen.getByRole('dialog', { name: 'New reward' }))

    await user.click(dialog.getByRole('button', { name: 'Create reward' }))

    expect(dialog.getAllByText('Fill in this field.').length).toBeGreaterThanOrEqual(3)
    expect(requestsTo(fetchMock, 'POST', MY_REWARDS)).toHaveLength(0)
  })

  it('edits a reward of the own store', async () => {
    const edited = makePartnerReward({ title: 'Big coffee', pointCost: 200 })
    const fetchMock = mockFetch({
      ...ME,
      [`GET ${MY_REWARDS}`]: reply.json({ items: [COFFEE] }),
      [`PUT ${MY_REWARDS}/r1`]: reply.json(edited),
    })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'Edit Free coffee' }))
    const dialog = within(screen.getByRole('dialog', { name: 'Edit reward' }))

    await user.clear(dialog.getByLabelText('Title'))
    await user.type(dialog.getByLabelText('Title'), 'Big coffee')
    await user.clear(dialog.getByLabelText('Point cost'))
    await user.type(dialog.getByLabelText('Point cost'), '200')
    await user.click(dialog.getByRole('button', { name: 'Save reward' }))

    expect(await screen.findByText('The reward Big coffee was saved.')).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'PUT', `${MY_REWARDS}/r1`)[0])).toMatchObject({
      title: 'Big coffee',
      pointCost: 200,
    })
    expect(screen.getByText('Big coffee', { selector: 'th' })).toBeInTheDocument()
  })

  it('deactivates a reward with a reason, validating the minimum length', async () => {
    const deactivated = makePartnerReward({
      rewardStatus: 'deactivated',
      assignmentStatus: 'removed',
      removalReason: 'The machine is broken',
      removedAt: '2026-12-16T09:00:00Z',
    })
    const fetchMock = mockFetch({
      ...ME,
      [`GET ${MY_REWARDS}`]: reply.json({ items: [COFFEE] }),
      [`POST ${MY_REWARDS}/r1/removal`]: reply.json(deactivated),
    })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'Deactivate Free coffee' }))

    const dialog = within(screen.getByRole('alertdialog', { name: 'Deactivate this reward?' }))
    const confirm = dialog.getByRole('button', { name: 'Deactivate reward' })
    expect(confirm).toBeDisabled()
    await user.type(dialog.getByLabelText('Reason'), '   short   ')
    expect(dialog.getByLabelText('Reason')).toHaveAccessibleDescription(/Write at least 10 characters\./)
    expect(confirm).toBeDisabled()
    await user.clear(dialog.getByLabelText('Reason'))
    await user.type(dialog.getByLabelText('Reason'), '  The machine is broken ')
    expect(confirm).toBeEnabled()
    await user.click(confirm)

    expect(await screen.findByText('The reward Free coffee was deactivated.')).toBeInTheDocument()
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'POST', `${MY_REWARDS}/r1/removal`)[0])).toEqual({
      reason: 'The machine is broken',
    })
    expect(screen.getByText(/Reason: The machine is broken/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Deactivate Free coffee' })).not.toBeInTheDocument()
  })

  it('shows the server reason error on the field', async () => {
    mockFetch({
      ...ME,
      [`GET ${MY_REWARDS}`]: reply.json({ items: [COFFEE] }),
      [`POST ${MY_REWARDS}/r1/removal`]: reply.problem(400, 'Invalid', [
        { field: 'reason', message: 'must have at least 10 characters' },
      ]),
    })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'Deactivate Free coffee' }))
    const dialog = within(screen.getByRole('alertdialog'))
    await user.type(dialog.getByLabelText('Reason'), 'long enough reason')
    await user.click(dialog.getByRole('button', { name: 'Deactivate reward' }))

    expect(await dialog.findByLabelText('Reason')).toHaveAccessibleDescription(
      /must have at least 10 characters/,
    )
  })

  it.each([
    ['REWARD_DEACTIVATED', 'This reward is deactivated and cannot be changed.'],
    [
      'STORE_DEACTIVATED',
      'The store is deactivated, so its rewards cannot be changed. Contact Traveler Administration.',
    ],
  ])('explains the code %s', async (code, message) => {
    mockFetch({
      ...ME,
      [`GET ${MY_REWARDS}`]: reply.json({ items: [COFFEE] }),
      [`POST ${MY_REWARDS}/r1/removal`]: reply.problem(409, undefined, undefined, code),
    })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'Deactivate Free coffee' }))
    const dialog = within(screen.getByRole('alertdialog'))
    await user.type(dialog.getByLabelText('Reason'), 'long enough reason')
    await user.click(dialog.getByRole('button', { name: 'Deactivate reward' }))

    expect(await dialog.findByText(message)).toBeInTheDocument()
  })

  it('blocks the changes while the store is deactivated', async () => {
    mockFetch({
      'GET /admin/me': reply.json(PARTNER_ADMIN),
      'GET /admin/my-store': reply.json(makePartner({ status: 'deactivated' })),
      [`GET ${MY_REWARDS}`]: reply.json({ items: [COFFEE] }),
    })
    renderPage()

    expect(await screen.findByRole('button', { name: 'Edit Free coffee' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Deactivate Free coffee' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'New reward' })).toBeDisabled()
  })
})

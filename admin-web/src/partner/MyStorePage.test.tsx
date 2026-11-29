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
  PARTNER,
  reply,
  requestsTo,
  TRAVELER_ADMIN,
} from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

const COFFEE = makePartnerReward()
const TOUR = makePartnerReward({
  rewardId: 'r2',
  title: 'Castle tour',
  assignmentStatus: 'removed',
  removalReason: 'We stopped selling it',
  removedAt: '2026-12-15T09:00:00Z',
})
const ME = { 'GET /admin/me': reply.json(PARTNER), 'GET /admin/my-store': reply.json(makePartner()) }

let user: ReturnType<typeof userEvent.setup>

function renderPage(path = '/partner') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

describe('MyStorePage', () => {
  beforeEach(() => {
    user = userEvent.setup()
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it('shows the own store with its rewards, removed ones marked with the reason', async () => {
    mockFetch({ ...ME, 'GET /admin/my-store/rewards': reply.json({ items: [COFFEE, TOUR] }) })
    renderPage()

    expect(await screen.findByRole('heading', { level: 2, name: 'Cafe Central' })).toBeInTheDocument()
    expect(screen.getByText('Strada Republicii 1, Sinaia')).toBeInTheDocument()
    const coffee = within((await screen.findByText('Free coffee')).closest('tr') as HTMLElement)
    expect(coffee.getByText('Offered')).toBeInTheDocument()
    expect(coffee.getByRole('button', { name: 'Remove Free coffee' })).toBeInTheDocument()
    const tour = within(screen.getByText('Castle tour').closest('tr') as HTMLElement)
    expect(tour.getByText('Removed')).toBeInTheDocument()
    expect(tour.getByText(/Reason: We stopped selling it/)).toBeInTheDocument()
    expect(tour.queryByRole('button')).not.toBeInTheDocument()
  })

  it('removes a reward with a reason, validating the minimum length', async () => {
    const removed = makePartnerReward({
      assignmentStatus: 'removed',
      removalReason: 'The machine is broken',
      removedAt: '2026-12-16T09:00:00Z',
    })
    const fetchMock = mockFetch({
      ...ME,
      'GET /admin/my-store/rewards': reply.json({ items: [COFFEE] }),
      'POST /admin/my-store/rewards/r1/removal': reply.json(removed),
    })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'Remove Free coffee' }))

    const dialog = within(screen.getByRole('alertdialog', { name: 'Remove this reward from your store?' }))
    const confirm = dialog.getByRole('button', { name: 'Remove reward' })
    expect(confirm).toBeDisabled()
    await user.type(dialog.getByLabelText('Reason'), '   short   ')
    expect(dialog.getByLabelText('Reason')).toHaveAccessibleDescription(/Write at least 10 characters\./)
    expect(confirm).toBeDisabled()
    await user.clear(dialog.getByLabelText('Reason'))
    await user.type(dialog.getByLabelText('Reason'), '  The machine is broken ')
    expect(confirm).toBeEnabled()
    await user.click(confirm)

    expect(await screen.findByText('The reward Free coffee was removed from your store.')).toBeInTheDocument()
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    expect(JSON.parse(String(requestsTo(fetchMock, 'POST', '/admin/my-store/rewards/r1/removal')[0]?.body))).toEqual({
      reason: 'The machine is broken',
    })
    expect(screen.getByText(/Reason: The machine is broken/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Remove Free coffee' })).not.toBeInTheDocument()
  })

  it('shows the server reason error on the field', async () => {
    mockFetch({
      ...ME,
      'GET /admin/my-store/rewards': reply.json({ items: [COFFEE] }),
      'POST /admin/my-store/rewards/r1/removal': reply.problem(400, 'Invalid', [
        { field: 'reason', message: 'must have at least 10 characters' },
      ]),
    })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'Remove Free coffee' }))
    const dialog = within(screen.getByRole('alertdialog'))
    await user.type(dialog.getByLabelText('Reason'), 'long enough reason')
    await user.click(dialog.getByRole('button', { name: 'Remove reward' }))

    expect(await dialog.findByLabelText('Reason')).toHaveAccessibleDescription(
      /must have at least 10 characters/,
    )
  })

  it.each([
    ['ALREADY_REMOVED', 409, 'This reward was already removed from the store.'],
    [
      'STORE_DEACTIVATED',
      409,
      'The store is deactivated, so its rewards cannot be changed. Contact Traveler Administration.',
    ],
  ])('explains the code %s', async (code, status, message) => {
    mockFetch({
      ...ME,
      'GET /admin/my-store/rewards': reply.json({ items: [COFFEE] }),
      'POST /admin/my-store/rewards/r1/removal': reply.problem(status, undefined, undefined, code),
    })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'Remove Free coffee' }))
    const dialog = within(screen.getByRole('alertdialog'))
    await user.type(dialog.getByLabelText('Reason'), 'long enough reason')
    await user.click(dialog.getByRole('button', { name: 'Remove reward' }))

    expect(await dialog.findByText(message)).toBeInTheDocument()
  })

  it('tells a partner without a store to contact Traveler Administration', async () => {
    mockFetch({
      'GET /admin/me': reply.json(PARTNER),
      'GET /admin/my-store': reply.problem(404, undefined, undefined, 'NO_STORE'),
      'GET /admin/my-store/rewards': reply.problem(404, undefined, undefined, 'NO_STORE'),
    })
    renderPage()

    expect(
      await screen.findByText('Your account has no store yet. Contact Traveler Administration.'),
    ).toBeInTheDocument()
  })

  it('does not ask a traveler administrator for a store, and links to the partner stores', async () => {
    const fetchMock = mockFetch({ 'GET /admin/me': reply.json(TRAVELER_ADMIN) })
    renderPage()

    expect(await screen.findByRole('link', { name: 'Go to Partner stores' })).toHaveAttribute(
      'href',
      '/traveler-administration/partners',
    )
    expect(requestsTo(fetchMock, 'GET', '/admin/my-store')).toHaveLength(0)
  })
})

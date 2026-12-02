import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Removal } from '../api/rewards.ts'
import AppRoutes from '../AppRoutes.tsx'
import { makePartner, makeReward, mockFetch, reply, requestsTo, TRAVELER_ADMIN } from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

const BY_PARTNER: Removal = {
  rewardId: 'r1',
  rewardTitle: 'Free coffee',
  partnerId: 'p1',
  storeName: 'Cafe Central',
  reason: 'The machine is broken for a month',
  removedAt: '2026-12-15T09:00:00Z',
  removedBy: { id: 's10', email: 'cafe@example.test', role: 'partner' },
}
const BY_ADMIN: Removal = {
  ...BY_PARTNER,
  rewardId: 'r2',
  rewardTitle: 'Castle tour',
  partnerId: 'p2',
  storeName: 'Bakery Peles',
  reason: 'Contract ended with the store',
  removedBy: { id: 's0', email: TRAVELER_ADMIN.email, role: 'traveler_admin' },
}

const BY_PARTNER_ADMIN: Removal = {
  ...BY_PARTNER,
  rewardId: 'r3',
  rewardTitle: 'Hot chocolate',
  reason: 'Out of stock for the season',
  removedBy: { id: 's11', email: 'owner@example.test', role: 'partner_admin' },
}
const AUTOMATIC: Removal = {
  ...BY_PARTNER,
  rewardId: 'r4',
  rewardTitle: 'Old offer',
  reason: 'Removed automatically: each reward now belongs to one store only.',
  removedBy: { id: null, email: null, role: null },
}

const base = {
  'GET /admin/me': reply.json(TRAVELER_ADMIN),
  'GET /admin/partners?includeDeactivated=true': reply.json({
    items: [makePartner(), makePartner({ id: 'p2', storeName: 'Bakery Peles' })],
  }),
  'GET /admin/rewards?includeDeactivated=true': reply.json({
    items: [makeReward(), makeReward({ id: 'r2', title: 'Castle tour' })],
  }),
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/traveler-administration/removals']}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

describe('RemovalsPage', () => {
  beforeEach(() => {
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it('lists the removals with reason, store, who and when', async () => {
    mockFetch({
      ...base,
      'GET /admin/reward-removals': reply.json({ items: [BY_PARTNER, BY_ADMIN] }),
    })
    renderPage()

    expect(await screen.findByRole('heading', { level: 2, name: 'Reward removals' })).toBeInTheDocument()
    const partnerRow = within((await screen.findByText('Free coffee', { selector: 'th' })).closest('tr') as HTMLElement)
    expect(partnerRow.getByText('The machine is broken for a month')).toBeInTheDocument()
    expect(partnerRow.getByText('Cafe Central')).toBeInTheDocument()
    expect(partnerRow.getByText('cafe@example.test')).toBeInTheDocument()
    expect(partnerRow.getByText('(Partner)')).toBeInTheDocument()
    expect(partnerRow.getByText(/Dec 15, 2026/)).toBeInTheDocument()
    const adminRow = within(screen.getByText('Castle tour', { selector: 'th' }).closest('tr') as HTMLElement)
    expect(adminRow.getByText('Contract ended with the store')).toBeInTheDocument()
    expect(adminRow.getByText('(Traveler Administration)')).toBeInTheDocument()
  })

  it('names a partner admin and shows an automatic removal as such', async () => {
    mockFetch({
      ...base,
      'GET /admin/reward-removals': reply.json({ items: [BY_PARTNER_ADMIN, AUTOMATIC] }),
    })
    renderPage()

    const adminRow = within((await screen.findByText('Hot chocolate', { selector: 'th' })).closest('tr') as HTMLElement)
    expect(adminRow.getByText('owner@example.test')).toBeInTheDocument()
    expect(adminRow.getByText('(Partner admin)')).toBeInTheDocument()
    const automatic = within(screen.getByText('Old offer', { selector: 'th' }).closest('tr') as HTMLElement)
    expect(automatic.getByText(/Removed automatically/)).toBeInTheDocument()
    expect(automatic.getByText('Automatic (stores took over their rewards)')).toBeInTheDocument()
  })

  it('filters by store and by reward', async () => {
    const fetchMock = mockFetch({
      ...base,
      'GET /admin/reward-removals': reply.json({ items: [BY_PARTNER, BY_ADMIN] }),
      'GET /admin/reward-removals?partnerId=p1': reply.json({ items: [BY_PARTNER] }),
      'GET /admin/reward-removals?partnerId=p1&rewardId=r2': reply.json({ items: [] }),
    })
    renderPage()
    await screen.findByText('Castle tour', { selector: 'th' })

    await userEvent.selectOptions(await screen.findByLabelText('Store'), 'Cafe Central')
    await screen.findByText('Free coffee', { selector: 'th' })
    expect(screen.queryByText('Castle tour', { selector: 'th' })).not.toBeInTheDocument()
    expect(requestsTo(fetchMock, 'GET', '/admin/reward-removals?partnerId=p1')).toHaveLength(1)

    await userEvent.selectOptions(screen.getByLabelText('Reward'), 'Castle tour')
    expect(await screen.findByText('No reward was removed.')).toBeInTheDocument()
  })

  it('shows an error with a retry when the history cannot be loaded', async () => {
    mockFetch({ ...base, 'GET /admin/reward-removals': reply.problem(500, 'Boom') })
    renderPage()

    expect(await screen.findByText('Something went wrong (error 500).')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument()
  })
})

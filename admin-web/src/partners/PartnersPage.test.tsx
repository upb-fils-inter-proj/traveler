import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { LatLon } from '../api/attractions.ts'
import AppRoutes from '../AppRoutes.tsx'
import {
  makePartner,
  mockFetch,
  reply,
  requestsTo,
  TRAVELER_ADMIN,
} from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))
// Leaflet needs a real browser; the stand-in places the pin like a map click.
vi.mock('../attractions/LocationMap.tsx', () => ({
  default: ({ onChange }: { onChange: (position: LatLon) => void }) => (
    <button type="button" onClick={() => onChange({ lat: 45.3512, lon: 25.5501 })}>
      Place pin on map
    </button>
  ),
}))

const LIST = '/admin/partners?includeDeactivated=false'
const LIST_ALL = '/admin/partners?includeDeactivated=true'
const CAFE = makePartner()
const BAKERY = makePartner({
  id: 'p2',
  storeName: 'Bakery Peles',
  staff: [{ id: 's11', email: 'bakery@example.test', role: 'partner_admin', status: 'active' }],
  status: 'deactivated',
})
const SETUP_LINK = 'https://auth.example.test/recovery/partner123'

let user: ReturnType<typeof userEvent.setup>

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/traveler-administration/partners']}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

function bodyOf(init: RequestInit | undefined): Record<string, unknown> {
  return JSON.parse(String(init?.body)) as Record<string, unknown>
}

async function openOnboarding() {
  await screen.findByText(CAFE.storeName)
  await user.click(screen.getByRole('button', { name: 'New partner store' }))
  return within(screen.getByRole('dialog', { name: 'New partner store' }))
}

async function fillStore(dialog: ReturnType<typeof within>) {
  await user.type(dialog.getByLabelText('Store name'), 'Pastry House')
  await user.type(dialog.getByLabelText('Address'), 'Bulevardul Carol I 5, Sinaia')
  await user.click(dialog.getByRole('button', { name: 'Place pin on map' }))
}

describe('PartnersPage', () => {
  beforeEach(() => {
    user = userEvent.setup()
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it('lists the stores and shows deactivated ones on request', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [CAFE] }),
      [`GET ${LIST_ALL}`]: reply.json({ items: [BAKERY, CAFE] }),
    })
    renderPage()

    expect(await screen.findByRole('heading', { level: 2, name: 'Partner stores' })).toBeInTheDocument()
    const row = within((await screen.findByText(CAFE.storeName)).closest('tr') as HTMLElement)
    expect(row.getByText(CAFE.address)).toBeInTheDocument()
    // Every account of the store is listed with its role.
    expect(row.getByText('owner@example.test')).toBeInTheDocument()
    expect(row.getByText('cafe@example.test')).toBeInTheDocument()
    expect(row.getByText('(Partner admin)')).toBeInTheDocument()
    expect(row.getByText('(Partner)')).toBeInTheDocument()
    expect(row.getByText('Active')).toBeInTheDocument()
    expect(screen.queryByText(BAKERY.storeName)).not.toBeInTheDocument()

    await user.click(screen.getByLabelText('Show deactivated stores'))

    const bakery = within((await screen.findByText(BAKERY.storeName)).closest('tr') as HTMLElement)
    expect(bakery.getByText('Deactivated')).toBeInTheDocument()
  })

  it('links the pages of Traveler Administration with a second-level menu', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [] }),
    })
    renderPage()

    const menu = within(await screen.findByRole('navigation', { name: 'Traveler Administration pages' }))
    expect(menu.getAllByRole('link').map((link) => link.textContent)).toEqual([
      'Staff accounts',
      'Partner stores',
      'Rewards',
      'Reward removals',
      'Tourist accounts',
    ])
    expect(menu.getByRole('link', { name: 'Partner stores' })).toHaveAttribute('aria-current', 'page')
    expect(await screen.findByText('There are no partner stores to show.')).toBeInTheDocument()
  })

  it('onboards a store with its first partner admin and shows the setup link once', async () => {
    const created = makePartner({
      id: 'p3',
      storeName: 'Pastry House',
      staff: [{ id: 's12', email: 'pastry@example.test', role: 'partner_admin', status: 'active' }],
    })
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [CAFE] }),
      'POST /admin/partners': reply.json({ partner: created, setupLink: SETUP_LINK }, 201),
    })
    renderPage()
    const dialog = await openOnboarding()

    await fillStore(dialog)
    expect(dialog.getByText('First partner admin')).toBeInTheDocument()
    // There is no choice of an existing account any more: every store starts with a new one.
    expect(dialog.queryByLabelText('Use an existing partner account')).not.toBeInTheDocument()
    await user.type(dialog.getByLabelText('Account email'), 'pastry@example.test')
    await user.type(dialog.getByLabelText('Account holder name'), 'Maria Pastry')
    expect(dialog.getByText(/within a minute/)).toBeInTheDocument()
    await user.click(dialog.getByRole('button', { name: 'Create store' }))

    const linkDialog = within(await screen.findByRole('dialog', { name: 'Store created' }))
    expect(linkDialog.getByLabelText('Setup link')).toHaveValue(SETUP_LINK)
    expect(linkDialog.getByText('This link is shown only once')).toBeInTheDocument()
    expect(linkDialog.getByText(/first partner admin pastry@example.test/)).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'POST', '/admin/partners')[0])).toEqual({
      storeName: 'Pastry House',
      address: 'Bulevardul Carol I 5, Sinaia',
      location: { lat: 45.3512, lon: 25.5501 },
      newAccount: { email: 'pastry@example.test', name: 'Maria Pastry' },
    })

    await user.click(linkDialog.getByRole('button', { name: 'Close' }))

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.queryByDisplayValue(SETUP_LINK)).not.toBeInTheDocument()
    expect(screen.getByText('The store Pastry House was created.')).toBeInTheDocument()
    expect(screen.getByText('Pastry House')).toBeInTheDocument()
  })

  it('shows validation errors on the fields before sending anything', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [CAFE] }),
    })
    renderPage()
    const dialog = await openOnboarding()

    await user.type(dialog.getByLabelText('Store name'), 'x'.repeat(121))
    await user.type(dialog.getByLabelText('Contact email (optional)'), 'not-an-email')
    await user.type(dialog.getByLabelText('Account email'), 'broken')
    await user.click(dialog.getByRole('button', { name: 'Create store' }))

    expect(dialog.getByText('Some fields need attention.')).toBeInTheDocument()
    expect(dialog.getByLabelText('Store name')).toHaveAccessibleDescription(/Use at most 120 characters\./)
    expect(dialog.getByLabelText('Store name')).toBeInvalid()
    expect(dialog.getByLabelText('Address')).toHaveAccessibleDescription('At most 300 characters. Fill in this field.')
    expect(dialog.getByText('Place the pin on the map or enter the coordinates.')).toBeInTheDocument()
    expect(dialog.getByLabelText('Contact email (optional)')).toHaveAccessibleDescription(/valid email address/)
    expect(dialog.getByLabelText('Account email')).toHaveAccessibleDescription(/valid email address/)
    expect(dialog.getByLabelText('Account holder name')).toBeInvalid()
    expect(requestsTo(fetchMock, 'POST', '/admin/partners')).toHaveLength(0)
  })

  it('shows the email already taken on the account field', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [CAFE] }),
      'POST /admin/partners': reply.problem(409, 'Email taken', undefined, 'EMAIL_TAKEN'),
    })
    renderPage()
    const dialog = await openOnboarding()
    await fillStore(dialog)
    await user.type(dialog.getByLabelText('Account email'), 'cafe@example.test')
    await user.type(dialog.getByLabelText('Account holder name'), 'Someone')
    await user.click(dialog.getByRole('button', { name: 'Create store' }))

    expect(await dialog.findByLabelText('Account email')).toHaveAccessibleDescription(
      'This email address is already used by another account.',
    )
  })

  it('tells that the identity provider did not answer', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [CAFE] }),
      'POST /admin/partners': reply.problem(502, 'The identity provider did not answer'),
    })
    renderPage()
    const dialog = await openOnboarding()
    await fillStore(dialog)
    await user.type(dialog.getByLabelText('Account email'), 'p@example.test')
    await user.type(dialog.getByLabelText('Account holder name'), 'Someone')
    await user.click(dialog.getByRole('button', { name: 'Create store' }))

    expect(
      await dialog.findByText('The identity provider did not answer. Nothing was changed. Try again in a moment.'),
    ).toBeInTheDocument()
  })

  it('edits a store', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [CAFE] }),
      'PUT /admin/partners/p1': reply.json({ ...CAFE, storeName: 'Cafe Nou' }),
    })
    renderPage()
    await screen.findByText(CAFE.storeName)

    await user.click(screen.getByRole('button', { name: 'Edit Cafe Central' }))
    const dialog = within(screen.getByRole('dialog', { name: 'Edit partner store' }))
    expect(dialog.getByLabelText('Latitude')).toHaveValue('45.35')
    await user.clear(dialog.getByLabelText('Store name'))
    await user.type(dialog.getByLabelText('Store name'), 'Cafe Nou')
    await user.click(dialog.getByRole('button', { name: 'Save store' }))

    expect(await screen.findByText('The store Cafe Nou was saved.')).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'PUT', '/admin/partners/p1')[0])).toEqual({
      storeName: 'Cafe Nou',
      address: CAFE.address,
      location: CAFE.location,
      contactEmail: CAFE.contactEmail,
    })
  })

  it('deactivates a store after confirmation and says the account is separate', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [CAFE] }),
      'PUT /admin/partners/p1/status': reply.json({ ...CAFE, status: 'deactivated' }),
    })
    renderPage()
    await screen.findByText(CAFE.storeName)

    await user.click(screen.getByRole('button', { name: 'Deactivate Cafe Central' }))
    const dialog = within(screen.getByRole('alertdialog', { name: 'Deactivate this store?' }))
    expect(dialog.getByText(/does not deactivate the login accounts of the store/)).toBeInTheDocument()
    expect(requestsTo(fetchMock, 'PUT', '/admin/partners/p1/status')).toHaveLength(0)
    await user.click(dialog.getByRole('button', { name: 'Deactivate store' }))

    expect(await screen.findByText('The store Cafe Central was deactivated.')).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'PUT', '/admin/partners/p1/status')[0])).toEqual({
      status: 'deactivated',
    })
    expect(screen.queryByText(CAFE.address)).not.toBeInTheDocument()
  })
})

import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createApiClient } from '../api/client.ts'
import AppRoutes from '../AppRoutes.tsx'
import i18n from '../i18n/index.ts'
import {
  CITY_ADMIN,
  makeAttraction,
  makePartner,
  makeStaff,
  mockFetch,
  PARTNER,
  PARTNER_ADMIN,
  reply,
  TRAVELER_ADMIN,
} from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'
import { FEATURE_POLL_MS } from './FeatureFlagsProvider.tsx'
import { onFeatureUnavailable } from './unavailable.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))
vi.mock('../attractions/LocationMap.tsx', () => ({ default: () => <p>map</p> }))
vi.mock('../partner/QrScanner.tsx', () => ({
  default: ({ onDecode }: { onDecode: (text: string) => void }) => (
    <button type="button" onClick={() => onDecode('TRVV1.good')}>
      see good
    </button>
  ),
}))

const FEATURES = 'GET /admin/features'
const KEYS = ['scanner', 'danger', 'users', 'staff', 'photos']

/** The answer of GET /admin/features with the given features off (reason `unavailable`). */
function flags(off: Record<string, 'unavailable' | 'maintenance'> = {}) {
  return {
    flags: KEYS.map((key) => ({
      key,
      enabled: !(key in off),
      reason: key in off ? off[key] : null,
    })),
    updatedAt: '2026-12-20T10:00:00Z',
  }
}

/** The flags the server answers now: tests change it between polls. */
let current = flags()
let user: ReturnType<typeof userEvent.setup>

function featureReads(fetchMock: ReturnType<typeof mockFetch>) {
  return fetchMock.mock.calls.filter(([url]) => String(url) === '/admin/features').length
}

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

/** Moves the clock of the poll only: the rest of the page keeps real timers. */
async function pollOnce() {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(FEATURE_POLL_MS)
  })
}

function setVisibility(state: 'visible' | 'hidden') {
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state })
  document.dispatchEvent(new Event('visibilitychange'))
}

const PARTNER_ROUTES = {
  'GET /admin/me': reply.json(PARTNER),
  'GET /admin/my-store': reply.json(makePartner()),
}
const ADMIN_ROUTES = {
  'GET /admin/me': reply.json(TRAVELER_ADMIN),
  'GET /admin/staff?includeDeactivated=false': reply.json({ items: [makeStaff()] }),
}

describe('feature flags in the app layout', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    user = userEvent.setup()
    current = flags()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
    setVisibility('visible')
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('shows no banner while every feature works', async () => {
    const fetchMock = mockFetch({ ...ADMIN_ROUTES, [FEATURES]: () => reply.json(current)() })
    renderAt('/traveler-administration')

    await screen.findByText('bob@example.test')
    expect(featureReads(fetchMock)).toBe(1)
    expect(screen.queryByText(/Temporarily unavailable/)).not.toBeInTheDocument()
  })

  it('names the unavailable features of a Traveler Administrator', async () => {
    current = flags({ staff: 'unavailable', users: 'maintenance', scanner: 'unavailable' })
    mockFetch({ ...ADMIN_ROUTES, [FEATURES]: () => reply.json(current)() })
    renderAt('/traveler-administration')

    // The scanner is not a feature of this role, so it is not named.
    expect(
      await screen.findByText(
        'Temporarily unavailable: tourist accounts, staff accounts. Everything else keeps working.',
      ),
    ).toBeInTheDocument()
  })

  it('shows a partner only the features of a partner', async () => {
    current = flags({ staff: 'unavailable', danger: 'unavailable' })
    mockFetch({ ...PARTNER_ROUTES, [FEATURES]: () => reply.json(current)() })
    renderAt('/partner')

    await screen.findByRole('link', { name: 'Scan voucher' })
    await act(async () => {})
    expect(screen.queryByText(/Temporarily unavailable/)).not.toBeInTheDocument()
  })

  it('names the scanner to a partner admin and not the staff accounts', async () => {
    current = flags({ staff: 'unavailable', scanner: 'unavailable' })
    mockFetch({
      ...PARTNER_ROUTES,
      'GET /admin/me': reply.json(PARTNER_ADMIN),
      [FEATURES]: () => reply.json(current)(),
    })
    renderAt('/partner')

    expect(
      await screen.findByText(
        'Temporarily unavailable: voucher scanning. Everything else keeps working.',
      ),
    ).toBeInTheDocument()
  })

  it('shows the banner in Romanian when the language is Romanian', async () => {
    await i18n.changeLanguage('ro')
    current = flags({ staff: 'unavailable' })
    mockFetch({ ...ADMIN_ROUTES, [FEATURES]: () => reply.json(current)() })
    renderAt('/traveler-administration')

    expect(
      await screen.findByText(
        'Temporar indisponibil: conturile de personal. Restul funcționează normal.',
      ),
    ).toBeInTheDocument()
  })

  it('reads the flags every 10 seconds, and the banner and the entry points follow without a reload', async () => {
    current = flags({ scanner: 'unavailable' })
    const fetchMock = mockFetch({ ...PARTNER_ROUTES, [FEATURES]: () => reply.json(current)() })
    renderAt('/partner')

    expect(await screen.findByText(/Temporarily unavailable: voucher scanning/)).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Scan voucher' })).not.toBeInTheDocument()
    const button = screen.getByRole('button', { name: 'Scan voucher' })
    expect(button).toBeDisabled()
    expect(screen.getByText('Voucher scanning is temporarily unavailable. Try again in a moment.')).toBeInTheDocument()

    current = flags()
    await pollOnce()

    await waitFor(() =>
      expect(screen.queryByText(/Temporarily unavailable/)).not.toBeInTheDocument(),
    )
    expect(screen.getByRole('link', { name: 'Scan voucher' })).toBeEnabled()
    expect(featureReads(fetchMock)).toBe(2)

    current = flags({ scanner: 'maintenance' })
    await pollOnce()
    expect(await screen.findByText(/Temporarily unavailable: voucher scanning/)).toBeInTheDocument()
    expect(screen.getByText('Voucher scanning is switched off for maintenance.')).toBeInTheDocument()
  })

  it('does not read while the page is hidden and reads again when it is visible', async () => {
    const fetchMock = mockFetch({ ...ADMIN_ROUTES, [FEATURES]: () => reply.json(current)() })
    renderAt('/traveler-administration')
    await screen.findByText('bob@example.test')
    expect(featureReads(fetchMock)).toBe(1)

    setVisibility('hidden')
    await pollOnce()
    await pollOnce()
    expect(featureReads(fetchMock)).toBe(1)

    current = flags({ staff: 'unavailable' })
    setVisibility('visible')
    expect(await screen.findByText(/Temporarily unavailable: staff accounts/)).toBeInTheDocument()
    expect(featureReads(fetchMock)).toBe(2)
  })

  it('keeps the last answer when a read fails', async () => {
    current = flags({ staff: 'unavailable' })
    let failing = false
    mockFetch({
      ...ADMIN_ROUTES,
      [FEATURES]: () => (failing ? reply.problem(500)() : reply.json(current)()),
    })
    renderAt('/traveler-administration')
    expect(await screen.findByText(/Temporarily unavailable: staff accounts/)).toBeInTheDocument()

    failing = true
    await pollOnce()
    await act(async () => {})
    expect(screen.getByText(/Temporarily unavailable: staff accounts/)).toBeInTheDocument()
  })

  it('reads the flags at once when a call answers 503 FEATURE_UNAVAILABLE', async () => {
    const fetchMock = mockFetch({
      ...PARTNER_ROUTES,
      [FEATURES]: () => reply.json(current)(),
      'POST /admin/my-store/vouchers/redeem': () => {
        // The monitor has just switched the scanner off.
        current = flags({ scanner: 'unavailable' })
        return reply.problem(503, 'This feature is temporarily unavailable.', undefined, 'FEATURE_UNAVAILABLE')()
      },
    })
    renderAt('/partner/scan')
    await user.click(await screen.findByRole('button', { name: 'see good' }))

    // No timer was advanced: the second read comes from the 503.
    const page = screen.getByRole('region', { name: 'Scan voucher' })
    expect(
      await within(page).findByText('Voucher scanning is temporarily unavailable. Try again in a moment.'),
    ).toBeInTheDocument()
    expect(featureReads(fetchMock)).toBe(2)
  })

  it('disables the scanner page, and enables it again', async () => {
    current = flags({ scanner: 'unavailable' })
    mockFetch({ ...PARTNER_ROUTES, [FEATURES]: () => reply.json(current)() })
    renderAt('/partner/scan')

    const page = await screen.findByRole('region', { name: 'Scan voucher' })
    expect(await within(page).findByText(/temporarily unavailable/)).toBeInTheDocument()
    expect(within(page).getByRole('button', { name: 'Check code' })).toBeDisabled()

    current = flags()
    await pollOnce()
    await waitFor(() => expect(within(page).queryByText(/temporarily unavailable/)).not.toBeInTheDocument())
  })

  it('disables the danger controls and the photo upload of an attraction', async () => {
    current = flags({ danger: 'unavailable', photos: 'unavailable' })
    mockFetch({
      'GET /admin/me': reply.json(CITY_ADMIN),
      'GET /admin/attractions/a1': reply.json(makeAttraction()),
      [FEATURES]: () => reply.json(current)(),
    })
    renderAt('/city-administrator/attractions/a1')

    await screen.findByRole('heading', { name: 'Attraction: Castelul Peleș' })
    expect(await screen.findByRole('button', { name: 'Flag as dangerous' })).toBeDisabled()
    expect(screen.getByLabelText('Upload a photo')).toBeDisabled()
    expect(
      screen.getByText(/Temporarily unavailable: danger flags, photo upload/),
    ).toBeInTheDocument()

    current = flags()
    await pollOnce()
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Flag as dangerous' })).toBeEnabled(),
    )
    expect(screen.getByLabelText('Upload a photo')).toBeEnabled()
  })

  it('disables the staff actions while the staff feature is off but still lists the accounts', async () => {
    current = flags({ staff: 'unavailable' })
    mockFetch({ ...ADMIN_ROUTES, [FEATURES]: () => reply.json(current)() })
    renderAt('/traveler-administration')

    await screen.findByText('bob@example.test')
    expect(await screen.findByRole('button', { name: 'New staff account' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Change role of bob@example.test' })).toBeDisabled()

    current = flags()
    await pollOnce()
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'New staff account' })).toBeEnabled(),
    )
    expect(screen.getByRole('button', { name: 'Change role of bob@example.test' })).toBeEnabled()
  })

  it('replaces the tourist accounts section while the users feature is off', async () => {
    current = flags({ users: 'unavailable' })
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [FEATURES]: () => reply.json(current)(),
      'GET /admin/tourists?query=&page=0&size=20': reply.json({
        items: [],
        page: 0,
        size: 20,
        totalItems: 0,
        totalPages: 0,
      }),
    })
    renderAt('/traveler-administration/tourists')

    expect(
      await screen.findByText('Tourist accounts is temporarily unavailable. Try again in a moment.'),
    ).toBeInTheDocument()
    expect(screen.queryByRole('search')).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Tourist accounts' })).not.toBeInTheDocument()

    current = flags()
    await pollOnce()
    expect(await screen.findByRole('search')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Tourist accounts' })).toBeInTheDocument()
  })
})

describe('the API client', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('tells the flag client about a 503 FEATURE_UNAVAILABLE and not about other errors', async () => {
    const heard: (string | null)[] = []
    const stop = onFeatureUnavailable((feature) => heard.push(feature))
    const answers = [
      new Response(JSON.stringify({ status: 503, code: 'FEATURE_UNAVAILABLE', feature: 'staff' }), {
        status: 503,
        headers: { 'Content-Type': 'application/problem+json' },
      }),
      new Response(JSON.stringify({ status: 503, code: 'OTHER' }), {
        status: 503,
        headers: { 'Content-Type': 'application/problem+json' },
      }),
      new Response('{}', { status: 502, headers: { 'Content-Type': 'application/json' } }),
    ]
    vi.stubGlobal('fetch', vi.fn(async () => answers.shift() as Response))
    const api = createApiClient(() => 'token')

    await expect(api.send('/admin/staff')).rejects.toMatchObject({ status: 503 })
    await expect(api.send('/admin/staff')).rejects.toMatchObject({ status: 503 })
    await expect(api.send('/admin/staff')).rejects.toMatchObject({ status: 502 })
    stop()

    expect(heard).toEqual(['staff'])
  })
})

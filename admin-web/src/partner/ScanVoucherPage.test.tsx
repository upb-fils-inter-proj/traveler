import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AppRoutes from '../AppRoutes.tsx'
import { CITY_ADMIN, makePartner, mockFetch, PARTNER, reply, requestsTo, TRAVELER_ADMIN } from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))
// The camera and the QR decoding are not testable in jsdom: the scanner is replaced by buttons
// that report a code, the same way the map is replaced in the attraction tests.
vi.mock('./QrScanner.tsx', () => ({
  default: ({
    onDecode,
    onProblem,
    paused,
    label,
  }: {
    onDecode: (text: string) => void
    onProblem: (problem: string) => void
    paused: boolean
    label: string
  }) => (
    <div aria-label={label} data-paused={paused}>
      <button type="button" onClick={() => onDecode('TRVV1.good')}>
        see good
      </button>
      <button type="button" onClick={() => onDecode('TRVV1.other')}>
        see other
      </button>
      <button type="button" onClick={() => onDecode('https://example.test/not-ours')}>
        see foreign
      </button>
      <button type="button" onClick={() => onProblem('denied')}>
        deny camera
      </button>
    </div>
  ),
}))

const REDEEM = 'POST /admin/my-store/vouchers/redeem'
const ME = { 'GET /admin/me': reply.json(PARTNER) }
const VOUCHER = {
  voucherId: 'v1',
  rewardTitle: 'Free coffee',
  pointsSpent: 150,
  issuedAt: '2026-12-01T10:00:00Z',
  usedAt: '2026-12-20T09:30:00Z',
}

let user: ReturnType<typeof userEvent.setup>

function renderPage(path = '/partner/scan') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

function conflict(code: string, extra: Record<string, unknown> = {}) {
  return () =>
    new Response(JSON.stringify({ title: 'Conflict', status: 409, code, ...extra }), {
      status: 409,
      headers: { 'Content-Type': 'application/problem+json' },
    })
}

describe('ScanVoucherPage', () => {
  beforeEach(() => {
    user = userEvent.setup()
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('opens from a large button in the Partner section', async () => {
    mockFetch({ ...ME, 'GET /admin/my-store': reply.json(makePartner()), 'GET /admin/my-store/rewards': reply.json({ items: [] }) })
    renderPage('/partner')
    await user.click(await screen.findByRole('link', { name: 'Scan voucher' }))

    expect(await screen.findByRole('region', { name: 'Scan voucher' })).toBeInTheDocument()
    expect(await screen.findByLabelText(/Camera view/)).toBeInTheDocument()
  })

  it('shows the green accepted screen with the reward and points, and sends the code', async () => {
    const fetchMock = mockFetch({ ...ME, [REDEEM]: reply.json(VOUCHER) })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'see good' }))

    const result = await screen.findByRole('alert')
    expect(result).toHaveAttribute('aria-live', 'assertive')
    expect(result).toHaveClass('scan-result-good')
    expect(within(result).getByRole('heading', { name: 'Accepted' })).toBeInTheDocument()
    expect(within(result).getByText('Free coffee')).toBeInTheDocument()
    expect(within(result).getByText('Points spent: 150')).toBeInTheDocument()
    expect(within(result).getByRole('button', { name: 'Scan next' })).toHaveFocus()
    expect(JSON.parse(String(requestsTo(fetchMock, 'POST', '/admin/my-store/vouchers/redeem')[0]?.body))).toEqual({
      qrToken: 'TRVV1.good',
    })
  })

  it.each([
    ['VOUCHER_USED', { usedAt: '2026-12-20T09:30:00Z' }, 'Already used', /Used on .*2026/, 'scan-result-bad'],
    ['VOUCHER_EXPIRED', { expiresAt: '2027-01-15T00:00:00Z' }, 'Expired', /Expired on .*2027/, 'scan-result-bad'],
    ['WRONG_STORE', {}, 'Wrong store', 'This voucher belongs to another store.', 'scan-result-bad'],
    ['INVALID_VOUCHER', {}, 'Not a Traveler voucher', /not a Traveler voucher/, 'scan-result-neutral'],
  ])('shows the full-screen answer for %s', async (code, extra, title, detail, tone) => {
    mockFetch({ ...ME, [REDEEM]: conflict(code, extra) })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'see good' }))

    const result = await screen.findByRole('alert')
    expect(result).toHaveClass(tone)
    expect(within(result).getByRole('heading', { name: title })).toBeInTheDocument()
    expect(within(result).getByText(detail)).toBeInTheDocument()
  })

  it('Scan next goes back to scanning and the next code is checked', async () => {
    const fetchMock = mockFetch({ ...ME, [REDEEM]: reply.json(VOUCHER) })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'see good' }))
    await user.click(await screen.findByRole('button', { name: 'Scan next' }))

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getByLabelText(/Camera view/)).toHaveAttribute('data-paused', 'false')
    await user.click(screen.getByRole('button', { name: 'see other' }))
    expect(await screen.findByRole('heading', { name: 'Accepted' })).toBeInTheDocument()
    expect(requestsTo(fetchMock, 'POST', '/admin/my-store/vouchers/redeem')).toHaveLength(2)
  })

  it('ignores the same code seen again right after Scan next', async () => {
    const fetchMock = mockFetch({ ...ME, [REDEEM]: reply.json(VOUCHER) })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'see good' }))
    await user.click(await screen.findByRole('button', { name: 'Scan next' }))
    await user.click(screen.getByRole('button', { name: 'see good' }))

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(requestsTo(fetchMock, 'POST', '/admin/my-store/vouchers/redeem')).toHaveLength(1)
  })

  it('checks a code typed by hand', async () => {
    const fetchMock = mockFetch({ ...ME, [REDEEM]: reply.json(VOUCHER) })
    renderPage()
    const submit = await screen.findByRole('button', { name: 'Check code' })
    expect(submit).toBeDisabled()
    await user.type(screen.getByLabelText('Voucher code (without the camera)'), '  TRVV1.typed ')
    await user.click(submit)

    expect(await screen.findByRole('heading', { name: 'Accepted' })).toBeInTheDocument()
    expect(JSON.parse(String(requestsTo(fetchMock, 'POST', '/admin/my-store/vouchers/redeem')[0]?.body))).toEqual({
      qrToken: 'TRVV1.typed',
    })
  })

  it.each(['scan', 'manual'])('rejects a code that is not a Traveler voucher without asking the server (%s)', async (how) => {
    const fetchMock = mockFetch({ ...ME })
    renderPage()
    if (how === 'scan') {
      await user.click(await screen.findByRole('button', { name: 'see foreign' }))
    } else {
      await user.type(await screen.findByLabelText('Voucher code (without the camera)'), 'hello')
      await user.click(screen.getByRole('button', { name: 'Check code' }))
    }

    expect(await screen.findByRole('heading', { name: 'Not a Traveler voucher' })).toBeInTheDocument()
    expect(requestsTo(fetchMock, 'POST', '/admin/my-store/vouchers/redeem')).toHaveLength(0)
  })

  it('explains how to allow the camera and keeps the manual entry', async () => {
    mockFetch({ ...ME })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'deny camera' }))

    expect(screen.getByText(/The camera is blocked/)).toBeInTheDocument()
    expect(screen.getByText(/set Camera to Allow/)).toBeInTheDocument()
    expect(screen.queryByLabelText(/Camera view/)).not.toBeInTheDocument()
    expect(screen.getByLabelText('Voucher code (without the camera)')).toBeInTheDocument()
  })

  it('shows the 502 message with Try again, which sends the same code again', async () => {
    let calls = 0
    mockFetch({
      ...ME,
      [REDEEM]: () => (++calls === 1 ? reply.problem(502, undefined, undefined, 'TOURIST_BACKEND_UNAVAILABLE')() : reply.json(VOUCHER)()),
    })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'see good' }))

    expect(await screen.findByRole('heading', { name: 'Could not check the voucher' })).toBeInTheDocument()
    expect(screen.getByText('The voucher service did not answer. Nothing was changed.')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await screen.findByRole('heading', { name: 'Accepted' })).toBeInTheDocument()
    expect(calls).toBe(2)
  })

  it('sends a new Idempotency-Key per code and reuses it when retrying the same code', async () => {
    let calls = 0
    const fetchMock = mockFetch({
      ...ME,
      [REDEEM]: () => (++calls === 1 ? reply.problem(502, undefined, undefined, 'TOURIST_BACKEND_UNAVAILABLE')() : reply.json(VOUCHER)()),
    })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'see good' }))
    await user.click(await screen.findByRole('button', { name: 'Try again' }))
    await user.click(await screen.findByRole('button', { name: 'Scan next' }))
    await user.click(screen.getByRole('button', { name: 'see other' }))
    await screen.findByRole('heading', { name: 'Accepted' })

    const keys = requestsTo(fetchMock, 'POST', '/admin/my-store/vouchers/redeem').map((init) =>
      new Headers(init.headers).get('Idempotency-Key'),
    )
    expect(keys).toHaveLength(3)
    expect(keys[0]).toBeTruthy()
    expect(keys[1]).toBe(keys[0])
    expect(keys[2]).toBeTruthy()
    expect(keys[2]).not.toBe(keys[0])
  })

  it('shows progress, then a timeout with Try again when the server is too slow', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init: RequestInit = {}) => {
        if (String(input) === '/admin/me') return reply.json(PARTNER)()
        return new Promise<Response>((_resolve, reject) => {
          init.signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')))
        })
      }),
    )
    renderPage()
    const see = await screen.findByRole('button', { name: 'see good' })
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    await act(async () => see.click())

    expect(screen.getByText('Checking the voucher…')).toBeInTheDocument()
    expect(screen.queryByText('Still checking, please wait.')).not.toBeInTheDocument()
    await act(async () => vi.advanceTimersByTime(2_500))
    expect(screen.getByText('Still checking, please wait.')).toBeInTheDocument()
    await act(async () => vi.advanceTimersByTime(8_000))

    expect(screen.getByRole('heading', { name: 'Could not check the voucher' })).toBeInTheDocument()
    expect(screen.getByText('The check took too long.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument()
  })

  it('tells a partner whose store is deactivated to contact Traveler Administration, without Try again', async () => {
    mockFetch({ ...ME, [REDEEM]: conflict('STORE_DEACTIVATED', {}) })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'see good' }))

    const result = await screen.findByRole('alert')
    expect(result).toHaveClass('scan-result-neutral')
    expect(within(result).getByRole('heading', { name: 'Store deactivated' })).toBeInTheDocument()
    expect(within(result).getByText(/vouchers cannot be scanned/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Try again' })).not.toBeInTheDocument()
  })

  it('tells a partner without a store to contact Traveler Administration', async () => {
    mockFetch({ ...ME, [REDEEM]: reply.problem(403, undefined, undefined, 'NO_STORE') })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'see good' }))

    expect(await screen.findByRole('heading', { name: 'No store' })).toBeInTheDocument()
    expect(screen.getByText(/has no store yet/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Try again' })).not.toBeInTheDocument()
  })

  it.each([
    ['a traveler administrator', TRAVELER_ADMIN],
    ['a city administrator', CITY_ADMIN],
  ])('does not show the scanner to %s', async (_name, staff) => {
    mockFetch({ 'GET /admin/me': reply.json(staff) })
    renderPage('/partner/scan')

    if (staff === CITY_ADMIN) {
      expect(await screen.findByRole('heading', { level: 1, name: 'City Administrator' })).toBeInTheDocument()
    } else {
      expect(await screen.findByRole('link', { name: 'Go to Partner stores' })).toBeInTheDocument()
    }
    expect(screen.queryByRole('region', { name: 'Scan voucher' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Scan voucher' })).not.toBeInTheDocument()
  })
})

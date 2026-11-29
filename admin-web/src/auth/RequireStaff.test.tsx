import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter, Route, Routes } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { setLanguage } from '../i18n/index.ts'
import { CITY_ADMIN, mockFetch, reply } from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'
import RequireStaff from './RequireStaff.tsx'
import { useStaff } from './staff.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

function Probe() {
  const { email, role } = useStaff()
  return (
    <p>
      protected page for {email} as {role}
    </p>
  )
}

function renderGate() {
  return render(
    <MemoryRouter initialEntries={['/']}>
      <Routes>
        <Route element={<RequireStaff />}>
          <Route index element={<Probe />} />
        </Route>
      </Routes>
    </MemoryRouter>,
  )
}

describe('RequireStaff', () => {
  const signoutRedirect = vi.fn().mockResolvedValue(undefined)

  beforeEach(() => {
    signoutRedirect.mockClear()
    vi.mocked(useAuth).mockReturnValue(
      mockAuth({
        isAuthenticated: true,
        user: makeUser({ name: 'Ana Pop', email: 'ana@example.test' }),
        signoutRedirect,
      }),
    )
  })

  it('shares the staff member with the page', async () => {
    const fetchMock = mockFetch({ 'GET /admin/me': reply.json(CITY_ADMIN) })

    renderGate()

    expect(screen.getByRole('status')).toBeInTheDocument()
    expect(
      await screen.findByText('protected page for ana@example.test as city_admin'),
    ).toBeInTheDocument()
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('blocks a user without a staff account with a no access screen', async () => {
    mockFetch({ 'GET /admin/me': reply.problem(403, 'Not a staff member') })

    renderGate()

    expect(await screen.findByRole('heading', { name: 'No access' })).toBeInTheDocument()
    expect(screen.getByText(/not a Traveler staff account/)).toBeInTheDocument()
    expect(screen.getByText(/A Traveler administrator can give you access/)).toBeInTheDocument()
    expect(screen.getByText('Signed in as ana@example.test')).toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
    expect(screen.queryByText(/protected page/)).not.toBeInTheDocument()
  })

  it('signs out from the no access screen', async () => {
    mockFetch({ 'GET /admin/me': reply.problem(403) })

    renderGate()
    await userEvent.click(await screen.findByRole('button', { name: 'Sign out' }))

    expect(signoutRedirect).toHaveBeenCalledTimes(1)
  })

  it('shows the no access screen in Romanian', async () => {
    await setLanguage('ro')
    mockFetch({ 'GET /admin/me': reply.problem(403) })

    renderGate()

    expect(await screen.findByRole('heading', { name: 'Fără acces' })).toBeInTheDocument()
    expect(screen.getByText(/nu este un cont de personal Traveler/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Deconectare' })).toBeInTheDocument()
  })

  it('blocks a role the app does not know', async () => {
    mockFetch({ 'GET /admin/me': reply.json({ ...CITY_ADMIN, role: 'tourist' }) })

    renderGate()

    expect(await screen.findByRole('heading', { name: 'No access' })).toBeInTheDocument()
    expect(screen.queryByText(/protected page/)).not.toBeInTheDocument()
  })

  it('offers to try again when the server cannot be reached', async () => {
    const fetchMock = vi.fn().mockRejectedValueOnce(new TypeError('offline'))
    fetchMock.mockImplementation(async () => reply.json(CITY_ADMIN)())
    vi.stubGlobal('fetch', fetchMock)

    renderGate()

    expect(await screen.findByText(/server could not be reached/)).toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
    expect(screen.queryByText(/protected page/)).not.toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await screen.findByText(/protected page for/)).toBeInTheDocument()
  })

  it('offers to try again when the server fails', async () => {
    const fetchMock = mockFetch({ 'GET /admin/me': reply.problem(503, 'Database down') })

    renderGate()

    expect(await screen.findByText('Server message: Database down')).toBeInTheDocument()
    expect(screen.queryByText(/protected page/)).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }))
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })
})

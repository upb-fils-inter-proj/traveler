import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AppRoutes from '../AppRoutes.tsx'
import { CITY_ADMIN, makeAttraction, mockFetch, reply, requestsTo } from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'
import type { LocationMapProps } from './LocationMap.tsx'

const mapProps = vi.hoisted(() => vi.fn())

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))
vi.mock('./LocationMap.tsx', () => ({
  default: (props: LocationMapProps) => {
    mapProps(props)
    return <p>map</p>
  },
}))

const user = userEvent.setup()
const ATTRACTION_URL = '/admin/attractions/a1'
const DANGER_URL = `${ATTRACTION_URL}/danger`
const safe = makeAttraction()
const flagged = makeAttraction({
  dangerFlag: true,
  dangerMessage: 'Drum închis din cauza unei alunecări de teren',
  dangerRadiusM: 150,
  version: 43,
})

function renderAttraction() {
  return render(
    <MemoryRouter initialEntries={['/city-administrator/attractions/a1']}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

async function opened() {
  await screen.findByRole('heading', { name: 'Attraction: Castelul Peleș' })
}

function bodyOf(init: RequestInit | undefined): unknown {
  return JSON.parse(String(init?.body))
}

function lastMapProps(): LocationMapProps {
  return mapProps.mock.lastCall?.[0] as LocationMapProps
}

function routes(attraction = safe, danger = reply.json({})) {
  return {
    'GET /admin/me': reply.json(CITY_ADMIN),
    [`GET ${ATTRACTION_URL}`]: reply.json(attraction),
    [`PUT ${DANGER_URL}`]: danger,
  }
}

async function openDialog() {
  await user.click(screen.getByRole('button', { name: 'Flag as dangerous' }))
  return screen.getByRole('dialog')
}

describe('Danger badge and filter', () => {
  beforeEach(() => {
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  const waterfall = makeAttraction({
    id: 'a2',
    dangerFlag: true,
    dangerMessage: 'Cădere de pietre',
    translations: {
      ro: { name: 'Cascada Urlătoarea', description: 'Cascadă.', history: null, sources: null },
      en: { name: 'Urlătoarea Waterfall', description: 'Waterfall.', history: null, sources: null },
    },
  })

  function renderList(url = '/city-administrator') {
    return render(
      <MemoryRouter initialEntries={[url]}>
        <AppRoutes />
      </MemoryRouter>,
    )
  }

  const listRoutes = {
    'GET /admin/me': reply.json(CITY_ADMIN),
    'GET /admin/attractions?includeRemoved=false': reply.json({ items: [safe, waterfall] }),
  }

  it('shows a red badge only on flagged attractions', async () => {
    mockFetch(listRoutes)
    renderList()

    const flaggedRow = (await screen.findByRole('link', { name: 'Cascada Urlătoarea' })).closest('tr')
    const safeRow = screen.getByRole('link', { name: 'Castelul Peleș' }).closest('tr')
    const badge = within(flaggedRow as HTMLElement).getByText('Dangerous')
    expect(badge.closest('.badge-danger')).toHaveAttribute('title', 'Danger warning: Cădere de pietre')
    expect(within(safeRow as HTMLElement).queryByText('Dangerous')).not.toBeInTheDocument()
  })

  it('filters to the dangerous attractions', async () => {
    mockFetch(listRoutes)
    renderList()
    await screen.findByRole('link', { name: 'Castelul Peleș' })

    await user.click(screen.getByRole('checkbox', { name: 'Dangerous only' }))

    expect(screen.queryByRole('link', { name: 'Castelul Peleș' })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Cascada Urlătoarea' })).toBeInTheDocument()

    await user.click(screen.getByRole('checkbox', { name: 'Dangerous only' }))
    expect(screen.getByRole('link', { name: 'Castelul Peleș' })).toBeInTheDocument()
  })

  it('says so when nothing is flagged', async () => {
    mockFetch({
      ...listRoutes,
      'GET /admin/attractions?includeRemoved=false': reply.json({ items: [safe] }),
    })
    renderList('/city-administrator?dangerousOnly=true')

    expect(await screen.findByText('No attraction is flagged as dangerous.')).toBeInTheDocument()
    expect(screen.getByRole('checkbox', { name: 'Dangerous only' })).toBeChecked()
  })
})

describe('Safety panel', () => {
  beforeEach(() => {
    mapProps.mockClear()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it('shows the current state', async () => {
    mockFetch(routes(flagged))
    renderAttraction()
    await opened()

    expect(screen.getByText(/Flagged as dangerous/)).toBeInTheDocument()
    expect(
      screen.getByText('Warning text: Drum închis din cauza unei alunecări de teren'),
    ).toBeInTheDocument()
    expect(screen.getByText('Warning radius: 150 m')).toBeInTheDocument()
  })

  it('draws the red circle on the edit page map only while flagged', async () => {
    mockFetch(routes(safe))
    const { unmount } = renderAttraction()
    await opened()
    expect(lastMapProps()).toMatchObject({ dangerRadiusM: null })
    unmount()

    mockFetch(routes(flagged))
    renderAttraction()
    await opened()
    expect(lastMapProps()).toMatchObject({
      dangerRadiusM: 150,
      position: { lat: 45.36009, lon: 25.54273 },
    })
  })

  it('previews the radius on the map in the dialog, starting from 100 m', async () => {
    mockFetch(routes(safe))
    renderAttraction()
    await opened()
    const dialog = await openDialog()

    await vi.waitFor(() =>
      expect(lastMapProps()).toMatchObject({
        dangerRadiusM: 100,
        disabled: true,
        position: { lat: 45.36009, lon: 25.54273 },
      }),
    )
    const radius = within(dialog).getByLabelText('Danger radius (meters)')
    expect(radius).toHaveValue(100)
    await user.clear(radius)
    await user.type(radius, '250')
    expect(lastMapProps()).toMatchObject({ dangerRadiusM: 250 })
    expect(within(dialog).getByRole('slider', { name: 'Danger radius, slider' })).toHaveValue('250')
  })

  it('requires the warning text and links the error to the field', async () => {
    const fetchMock = mockFetch(routes(safe))
    renderAttraction()
    await opened()
    const dialog = await openDialog()

    await user.click(within(dialog).getByRole('button', { name: 'Flag as dangerous' }))

    const message = within(dialog).getByLabelText('Warning text')
    expect(message).toBeInvalid()
    expect(message).toHaveAccessibleDescription(/Write the warning text/)
    expect(requestsTo(fetchMock, 'PUT', DANGER_URL)).toHaveLength(0)

    await user.type(message, '   ')
    await user.click(within(dialog).getByRole('button', { name: 'Flag as dangerous' }))
    expect(message).toBeInvalid()
    expect(requestsTo(fetchMock, 'PUT', DANGER_URL)).toHaveLength(0)
  })

  it('limits the warning text to 500 characters', async () => {
    const fetchMock = mockFetch(routes(safe))
    renderAttraction()
    await opened()
    const dialog = await openDialog()

    await user.click(within(dialog).getByLabelText('Warning text'))
    await user.paste('a'.repeat(501))
    await user.click(within(dialog).getByRole('button', { name: 'Flag as dangerous' }))

    expect(within(dialog).getByLabelText('Warning text')).toHaveAccessibleDescription(
      /at most 500 characters/,
    )
    expect(requestsTo(fetchMock, 'PUT', DANGER_URL)).toHaveLength(0)
  })

  it.each(['9', '2001', '1.5', ''])('rejects the radius %j', async (value) => {
    const fetchMock = mockFetch(routes(safe))
    renderAttraction()
    await opened()
    const dialog = await openDialog()
    await user.type(within(dialog).getByLabelText('Warning text'), 'Drum închis')
    const radius = within(dialog).getByLabelText('Danger radius (meters)')
    await user.clear(radius)
    if (value !== '') await user.type(radius, value)

    await user.click(within(dialog).getByRole('button', { name: 'Flag as dangerous' }))

    expect(radius).toBeInvalid()
    expect(radius).toHaveAccessibleDescription(/whole number of meters between 10 and 2000/)
    expect(requestsTo(fetchMock, 'PUT', DANGER_URL)).toHaveLength(0)
  })

  it.each(['10', '2000'])('accepts the radius limit %s', async (value) => {
    const fetchMock = mockFetch(
      routes(
        safe,
        reply.json({
          attraction: flagged,
          propagation: { status: 'immediate', affectedTourists: 0, pointsAwarded: 10 },
        }),
      ),
    )
    renderAttraction()
    await opened()
    const dialog = await openDialog()
    await user.type(within(dialog).getByLabelText('Warning text'), 'Drum închis')
    const radius = within(dialog).getByLabelText('Danger radius (meters)')
    await user.clear(radius)
    await user.type(radius, value)
    await user.click(within(dialog).getByRole('button', { name: 'Flag as dangerous' }))

    await vi.waitFor(() => expect(requestsTo(fetchMock, 'PUT', DANGER_URL)).toHaveLength(1))
  })

  it('sends the flag and reports the tourists who got the points', async () => {
    const fetchMock = mockFetch(
      routes(
        safe,
        reply.json({
          attraction: flagged,
          propagation: { status: 'immediate', affectedTourists: 7, pointsAwarded: 10 },
        }),
      ),
    )
    renderAttraction()
    await opened()
    const dialog = await openDialog()
    await user.type(
      within(dialog).getByLabelText('Warning text'),
      '  Drum închis din cauza unei alunecări de teren  ',
    )
    const radius = within(dialog).getByLabelText('Danger radius (meters)')
    await user.clear(radius)
    await user.type(radius, '150')
    await user.click(within(dialog).getByRole('button', { name: 'Flag as dangerous' }))

    expect(
      await screen.findByText('Tourists were warned. Tourists who received the points: 7.'),
    ).toBeInTheDocument()
    expect(screen.getByText('Tourists were warned. Tourists who received the points: 7.').parentElement).toHaveAttribute('role', 'status')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'PUT', DANGER_URL)[0])).toEqual({
      dangerFlag: true,
      dangerMessage: 'Drum închis din cauza unei alunecări de teren',
      dangerRadiusM: 150,
    })
    expect(screen.getByText('Warning radius: 150 m')).toBeInTheDocument()
    expect(lastMapProps()).toMatchObject({ dangerRadiusM: 150 })
  })

  it('says the flag will reach the app within a minute when it is pending', async () => {
    mockFetch(
      routes(
        safe,
        reply.json({
          attraction: flagged,
          propagation: { status: 'pending', affectedTourists: null, pointsAwarded: null },
        }),
      ),
    )
    renderAttraction()
    await opened()
    const dialog = await openDialog()
    await user.type(within(dialog).getByLabelText('Warning text'), 'Drum închis')
    await user.click(within(dialog).getByRole('button', { name: 'Flag as dangerous' }))

    expect(
      await screen.findByText('The flag is saved and will reach the app within a minute.'),
    ).toBeInTheDocument()
    expect(screen.queryByText(/received the points/)).not.toBeInTheDocument()
  })

  it('asks before removing the flag, then sends dangerFlag false', async () => {
    const fetchMock = mockFetch(
      routes(
        flagged,
        reply.json({
          attraction: safe,
          propagation: { status: 'immediate', affectedTourists: null, pointsAwarded: null },
        }),
      ),
    )
    renderAttraction()
    await opened()

    await user.click(screen.getByRole('button', { name: 'Remove flag' }))
    const confirm = screen.getByRole('alertdialog', { name: 'Remove the danger flag?' })
    await user.click(within(confirm).getByRole('button', { name: 'Cancel' }))
    expect(requestsTo(fetchMock, 'PUT', DANGER_URL)).toHaveLength(0)

    await user.click(screen.getByRole('button', { name: 'Remove flag' }))
    await user.click(
      within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Remove flag' }),
    )

    expect(await screen.findByText('The danger flag was removed.')).toBeInTheDocument()
    expect(bodyOf(requestsTo(fetchMock, 'PUT', DANGER_URL)[0])).toEqual({ dangerFlag: false })
    expect(screen.getByText(/No danger warning is active/)).toBeInTheDocument()
    expect(lastMapProps()).toMatchObject({ dangerRadiusM: null })
  })

  it('explains a 409 for a removed attraction and keeps the dialog open', async () => {
    mockFetch(routes(safe, reply.problem(409, 'Attraction is removed')))
    renderAttraction()
    await opened()
    const dialog = await openDialog()
    await user.type(within(dialog).getByLabelText('Warning text'), 'Drum închis')
    await user.click(within(dialog).getByRole('button', { name: 'Flag as dangerous' }))

    expect(
      await within(dialog).findByText(
        'This attraction was removed, so its danger flag can no longer be changed.',
      ),
    ).toBeInTheDocument()
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('shows server field errors next to the fields', async () => {
    mockFetch(
      routes(
        safe,
        reply.problem(400, undefined, [
          { field: 'dangerRadiusM', message: 'must be between 10 and 2000' },
        ]),
      ),
    )
    renderAttraction()
    await opened()
    const dialog = await openDialog()
    await user.type(within(dialog).getByLabelText('Warning text'), 'Drum închis')
    await user.click(within(dialog).getByRole('button', { name: 'Flag as dangerous' }))

    expect(await within(dialog).findByLabelText('Danger radius (meters)')).toHaveAccessibleDescription(
      /must be between 10 and 2000/,
    )
  })

  it('offers no controls on a removed attraction', async () => {
    mockFetch(routes(makeAttraction({ status: 'removed' })))
    renderAttraction()
    await opened()

    expect(screen.getByText(/No danger warning is active/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Flag as dangerous' })).not.toBeInTheDocument()
  })
})

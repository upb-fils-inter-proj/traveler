import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useAuth } from 'react-oidc-context'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AppRoutes from '../AppRoutes.tsx'
import {
  CITY_ADMIN,
  makePartner,
  makeStaff,
  mockFetch,
  reply,
  requestsTo,
  TRAVELER_ADMIN,
} from '../test/api.ts'
import { makeUser, mockAuth } from '../test/auth.ts'

vi.mock('react-oidc-context', () => ({ useAuth: vi.fn() }))

const LIST = '/admin/staff?includeDeactivated=false'
const LIST_ALL = '/admin/staff?includeDeactivated=true'
const ME = makeStaff({
  id: 's0',
  email: TRAVELER_ADMIN.email,
  name: 'Admin Traveler',
  role: 'traveler_admin',
  lastLoginAt: '2026-11-28T08:30:00Z',
})
const BOB = makeStaff()
const CAROL = makeStaff({
  id: 's2',
  email: 'carol@example.test',
  name: null,
  role: 'partner',
  status: 'deactivated',
  twoFactorRequired: false,
})
const STORES = '/admin/partners?includeDeactivated=false'
const SETUP_LINK = 'https://auth.example.test/recovery/abc123'

let user: ReturnType<typeof userEvent.setup>

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/traveler-administration']}>
      <AppRoutes />
    </MemoryRouter>,
  )
}

function bodyOf(init: RequestInit | undefined): unknown {
  return JSON.parse(String(init?.body))
}

async function loaded() {
  await screen.findByRole('heading', { level: 2, name: 'Staff accounts' })
  await screen.findByText(BOB.email)
}

function rowOf(email: string) {
  return within(screen.getByText(email).closest('tr') as HTMLElement)
}

function button(name: string) {
  return screen.getByRole('button', { name })
}

async function openCreateDialog() {
  await user.click(button('New staff account'))
  return within(screen.getByRole('dialog', { name: 'New staff account' }))
}

async function fillCreateForm(dialog: ReturnType<typeof within>, email: string, name: string) {
  await user.type(dialog.getByLabelText('Email'), email)
  await user.type(dialog.getByLabelText('Name'), name)
  await user.selectOptions(dialog.getByLabelText('Role'), 'City Administrator')
}

describe('StaffAccountsPage', () => {
  beforeEach(() => {
    user = userEvent.setup()
    vi.mocked(useAuth).mockReset()
    vi.mocked(useAuth).mockReturnValue(mockAuth({ isAuthenticated: true, user: makeUser() }))
  })

  it('lists the accounts with their details', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [ME, BOB] }),
    })
    renderPage()
    await loaded()

    const headers = screen.getAllByRole('columnheader').map((cell) => cell.textContent)
    expect(headers).toEqual([
      'Email',
      'Name',
      'Role',
      'Store',
      'Status',
      '2FA required',
      'Created',
      'Last sign-in',
      'Actions',
    ])
    const bob = rowOf(BOB.email)
    expect(bob.getByText('Bob Ionescu')).toBeInTheDocument()
    expect(bob.getByText('City Administrator')).toBeInTheDocument()
    expect(bob.getByText('Active')).toBeInTheDocument()
    expect(bob.getByText('Yes')).toBeInTheDocument()
    expect(bob.getByText('Never')).toBeInTheDocument()
    expect(rowOf(ME.email).getByText('Traveler Administration')).toBeInTheDocument()
  })

  it('shows the role and the store of the accounts of a store', async () => {
    const admin = makeStaff({
      id: 's3',
      email: 'owner@example.test',
      role: 'partner_admin',
      partnerId: 'p1',
      storeName: 'Cafe Central',
    })
    const clerk = makeStaff({
      id: 's4',
      email: 'clerk@example.test',
      role: 'partner',
      partnerId: 'p1',
      storeName: 'Cafe Central',
      twoFactorRequired: false,
    })
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [ME, BOB, admin, clerk] }),
    })
    renderPage()
    await loaded()

    const adminRow = rowOf(admin.email)
    expect(adminRow.getByText('Partner admin')).toBeInTheDocument()
    expect(adminRow.getByText('Cafe Central')).toBeInTheDocument()
    expect(adminRow.getByText('Yes')).toBeInTheDocument()
    const clerkRow = rowOf(clerk.email)
    expect(clerkRow.getByText('Partner')).toBeInTheDocument()
    expect(clerkRow.getByText('Cafe Central')).toBeInTheDocument()
    expect(clerkRow.getByText('No')).toBeInTheDocument()
    expect(rowOf(BOB.email).getByText('—')).toBeInTheDocument()
  })

  it('shows deactivated accounts when the filter is on', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [BOB] }),
      [`GET ${LIST_ALL}`]: reply.json({ items: [BOB, CAROL] }),
    })
    renderPage()
    await loaded()
    expect(screen.queryByText(CAROL.email)).not.toBeInTheDocument()

    await user.click(screen.getByLabelText('Show deactivated accounts'))

    const carol = rowOf(await screen.findByText(CAROL.email).then(() => CAROL.email))
    expect(carol.getByText('Deactivated')).toBeInTheDocument()
    expect(carol.getByText('Not available')).toBeInTheDocument()
    expect(requestsTo(fetchMock, 'GET', LIST_ALL)).toHaveLength(1)
  })

  it('shows a message when there are no accounts', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.json({ items: [] }),
    })
    renderPage()

    expect(await screen.findByText('There are no staff accounts to show.')).toBeInTheDocument()
  })

  it('shows the error message when the identity provider does not answer', async () => {
    mockFetch({
      'GET /admin/me': reply.json(TRAVELER_ADMIN),
      [`GET ${LIST}`]: reply.problem(502, 'The identity provider did not answer'),
    })
    renderPage()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('The identity provider did not answer. Nothing was changed.')
    expect(alert).toHaveTextContent('Server message: The identity provider did not answer')
    expect(within(alert).getByRole('button', { name: 'Try again' })).toBeInTheDocument()
  })

  describe('creating an account', () => {
    const created = makeStaff({ id: 's9', email: 'dan@example.test', name: 'Dan Pop' })

    beforeEach(() => {
      Object.defineProperty(navigator, 'clipboard', {
        value: { writeText: vi.fn().mockResolvedValue(undefined) },
        configurable: true,
      })
    })

    it('shows the setup link once, with a copy button', async () => {
      const fetchMock = mockFetch({
        'GET /admin/me': reply.json(TRAVELER_ADMIN),
        [`GET ${LIST}`]: reply.json({ items: [BOB] }),
        'POST /admin/staff': reply.json({ account: created, setupLink: SETUP_LINK }, 201),
      })
      renderPage()
      await loaded()

      const dialog = await openCreateDialog()
      expect(dialog.getByLabelText('Email')).toHaveFocus()
      await fillCreateForm(dialog, 'dan@example.test', 'Dan Pop')
      await user.click(dialog.getByRole('button', { name: 'Create account' }))

      expect(await screen.findByDisplayValue(SETUP_LINK)).toBeInTheDocument()
      expect(screen.getByText('This link is shown only once')).toBeInTheDocument()
      expect(
        screen.getByText(
          'This link is shown only once. Send it to the person; it lets them set their password (and two-factor authentication for administrators).',
        ),
      ).toBeInTheDocument()
      expect(bodyOf(requestsTo(fetchMock, 'POST', '/admin/staff')[0])).toEqual({
        email: 'dan@example.test',
        name: 'Dan Pop',
        role: 'city_admin',
      })
      // The new account is in the list behind the dialog.
      expect(screen.getByText('dan@example.test', { selector: 'td' })).toBeInTheDocument()

      await user.click(screen.getByRole('button', { name: 'Copy link' }))
      expect(navigator.clipboard.writeText).toHaveBeenCalledWith(SETUP_LINK)
      expect(await screen.findByText('The link was copied.')).toBeInTheDocument()

      await user.click(screen.getByRole('button', { name: 'Close' }))
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      expect(screen.queryByDisplayValue(SETUP_LINK)).not.toBeInTheDocument()
      expect(button('New staff account')).toHaveFocus()

      const reopened = await openCreateDialog()
      expect(reopened.getByLabelText('Email')).toHaveValue('')
      expect(screen.queryByDisplayValue(SETUP_LINK)).not.toBeInTheDocument()
      expect(screen.queryByText('This link is shown only once')).not.toBeInTheDocument()
    })

    it('offers both partner roles, asks for a store and explains the second factor', async () => {
      mockFetch({
        'GET /admin/me': reply.json(TRAVELER_ADMIN),
        [`GET ${LIST}`]: reply.json({ items: [BOB] }),
        [`GET ${STORES}`]: reply.json({ items: [makePartner()] }),
      })
      renderPage()
      await loaded()
      const dialog = await openCreateDialog()
      const roles = within(dialog.getByLabelText('Role')).getAllByRole('option').map((o) => o.textContent)
      expect(roles).toEqual([
        'Choose a role',
        'City Administrator',
        'Partner admin',
        'Partner',
        'Traveler Administration',
      ])
      expect(dialog.queryByLabelText('Store')).not.toBeInTheDocument()

      await user.selectOptions(dialog.getByLabelText('Role'), 'Partner')

      expect(await dialog.findByRole('option', { name: 'Cafe Central' })).toBeInTheDocument()
      expect(dialog.getByLabelText('Store')).toBeInTheDocument()
      expect(dialog.getByText(/No two-factor authentication/)).toBeInTheDocument()

      await user.selectOptions(dialog.getByLabelText('Role'), 'Partner admin')

      expect(dialog.getByLabelText('Store')).toBeInTheDocument()
      expect(dialog.getByText(/must use two-factor authentication/)).toBeInTheDocument()

      await user.selectOptions(dialog.getByLabelText('Role'), 'City Administrator')

      expect(dialog.queryByLabelText('Store')).not.toBeInTheDocument()
    })

    it('creates a partner admin for a store and sends the store with it', async () => {
      const admin = makeStaff({
        id: 's9',
        email: 'dan@example.test',
        name: 'Dan Pop',
        role: 'partner_admin',
        partnerId: 'p1',
        storeName: 'Cafe Central',
      })
      const fetchMock = mockFetch({
        'GET /admin/me': reply.json(TRAVELER_ADMIN),
        [`GET ${LIST}`]: reply.json({ items: [BOB] }),
        [`GET ${STORES}`]: reply.json({ items: [makePartner()] }),
        'POST /admin/staff': reply.json({ account: admin, setupLink: SETUP_LINK }, 201),
      })
      renderPage()
      await loaded()
      const dialog = await openCreateDialog()

      await user.type(dialog.getByLabelText('Email'), 'dan@example.test')
      await user.type(dialog.getByLabelText('Name'), 'Dan Pop')
      await user.selectOptions(dialog.getByLabelText('Role'), 'Partner admin')
      await dialog.findByRole('option', { name: 'Cafe Central' })
      await user.click(dialog.getByRole('button', { name: 'Create account' }))
      // A partner role needs a store: nothing is sent without one.
      expect(await dialog.findByText('Choose a store.')).toBeInTheDocument()
      expect(requestsTo(fetchMock, 'POST', '/admin/staff')).toHaveLength(0)
      await user.selectOptions(dialog.getByLabelText('Store'), 'Cafe Central')
      await user.click(dialog.getByRole('button', { name: 'Create account' }))

      expect(await screen.findByDisplayValue(SETUP_LINK)).toBeInTheDocument()
      expect(bodyOf(requestsTo(fetchMock, 'POST', '/admin/staff')[0])).toEqual({
        email: 'dan@example.test',
        name: 'Dan Pop',
        role: 'partner_admin',
        partnerId: 'p1',
      })
      expect(screen.getByText('dan@example.test', { selector: 'td' })).toBeInTheDocument()
    })

    it('shows EMAIL_TAKEN on the email field', async () => {
      mockFetch({
        'GET /admin/me': reply.json(TRAVELER_ADMIN),
        [`GET ${LIST}`]: reply.json({ items: [BOB] }),
        'POST /admin/staff': reply.problem(409, 'Email already used', undefined, 'EMAIL_TAKEN'),
      })
      renderPage()
      await loaded()
      const dialog = await openCreateDialog()

      await fillCreateForm(dialog, BOB.email, 'Bob Again')
      await user.click(dialog.getByRole('button', { name: 'Create account' }))

      const message = await dialog.findByText(
        'This email address is already used by another account.',
      )
      expect(message).toHaveAttribute('id')
      expect(dialog.getByLabelText('Email')).toHaveAccessibleDescription(
        'This email address is already used by another account.',
      )
      expect(dialog.getByLabelText('Email')).toBeInvalid()
      expect(dialog.queryByRole('alert')).not.toBeInTheDocument()
    })

    it('maps server field errors to their fields', async () => {
      mockFetch({
        'GET /admin/me': reply.json(TRAVELER_ADMIN),
        [`GET ${LIST}`]: reply.json({ items: [BOB] }),
        'POST /admin/staff': reply.problem(400, 'Validation failed', [
          { field: 'name', message: 'size must be between 1 and 120' },
        ]),
      })
      renderPage()
      await loaded()
      const dialog = await openCreateDialog()

      await fillCreateForm(dialog, 'dan@example.test', 'Dan')
      await user.click(dialog.getByRole('button', { name: 'Create account' }))

      expect(await dialog.findByText('size must be between 1 and 120')).toBeInTheDocument()
      expect(dialog.getByLabelText('Name')).toBeInvalid()
    })

    it('checks the fields before sending anything', async () => {
      const fetchMock = mockFetch({
        'GET /admin/me': reply.json(TRAVELER_ADMIN),
        [`GET ${LIST}`]: reply.json({ items: [BOB] }),
      })
      renderPage()
      await loaded()
      const dialog = await openCreateDialog()

      await user.click(dialog.getByRole('button', { name: 'Create account' }))

      expect(dialog.getByText('Enter an email address.')).toBeInTheDocument()
      expect(dialog.getByText('Enter a name.')).toBeInTheDocument()
      expect(dialog.getByText('Choose a role.')).toBeInTheDocument()

      await user.type(dialog.getByLabelText('Email'), 'not-an-email')
      expect(
        dialog.getByText('Enter a valid email address, for example name@example.com.'),
      ).toBeInTheDocument()

      await user.type(dialog.getByLabelText('Name'), 'x'.repeat(121))
      expect(dialog.getByText('Use at most 120 characters.')).toBeInTheDocument()

      await user.click(dialog.getByRole('button', { name: 'Create account' }))
      expect(requestsTo(fetchMock, 'POST', '/admin/staff')).toHaveLength(0)
    })

    it('shows the error message when the identity provider does not answer', async () => {
      mockFetch({
        'GET /admin/me': reply.json(TRAVELER_ADMIN),
        [`GET ${LIST}`]: reply.json({ items: [BOB] }),
        'POST /admin/staff': reply.problem(502, 'The identity provider did not answer'),
      })
      renderPage()
      await loaded()
      const dialog = await openCreateDialog()

      await fillCreateForm(dialog, 'dan@example.test', 'Dan Pop')
      await user.click(dialog.getByRole('button', { name: 'Create account' }))

      expect(await dialog.findByRole('alert')).toHaveTextContent(
        'The identity provider did not answer. Nothing was changed.',
      )
      expect(screen.queryByText('dan@example.test', { selector: 'td' })).not.toBeInTheDocument()
    })

    it('closes with Escape and keeps the focus inside the dialog', async () => {
      mockFetch({
        'GET /admin/me': reply.json(TRAVELER_ADMIN),
        [`GET ${LIST}`]: reply.json({ items: [BOB] }),
      })
      renderPage()
      await loaded()
      const dialog = await openCreateDialog()

      await user.tab({ shift: true })
      expect(dialog.getByRole('button', { name: 'Cancel' })).toHaveFocus()
      await user.tab()
      expect(dialog.getByLabelText('Email')).toHaveFocus()

      await user.keyboard('{Escape}')
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    })
  })

  describe('row actions', () => {
    function mockList(extra: Record<string, ReturnType<typeof reply.json>> = {}) {
      return mockFetch({
        'GET /admin/me': reply.json(TRAVELER_ADMIN),
        [`GET ${LIST}`]: reply.json({ items: [ME, BOB] }),
        [`GET ${LIST_ALL}`]: reply.json({ items: [ME, BOB, CAROL] }),
        ...extra,
      })
    }

    it('changes the role after confirming', async () => {
      const fetchMock = mockList({
        'PUT /admin/staff/s1/role': reply.json({ ...BOB, role: 'traveler_admin' }),
      })
      renderPage()
      await loaded()

      await user.click(button(`Change role of ${BOB.email}`))
      const dialog = within(screen.getByRole('dialog', { name: 'Change role' }))
      expect(dialog.getByLabelText('New role')).toHaveFocus()
      expect(dialog.getByRole('button', { name: 'Change role' })).toBeDisabled()
      await user.selectOptions(dialog.getByLabelText('New role'), 'Traveler Administration')
      await user.click(dialog.getByRole('button', { name: 'Change role' }))

      expect(
        await screen.findByText('The role of bob@example.test is now Traveler Administration.'),
      ).toBeInTheDocument()
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      // A role without a store sends no store.
      expect(bodyOf(requestsTo(fetchMock, 'PUT', '/admin/staff/s1/role')[0])).toEqual({
        role: 'traveler_admin',
      })
      expect(button(`Change role of ${BOB.email}`)).toHaveFocus()
    })

    it('needs a store to move an account to a partner role', async () => {
      const fetchMock = mockList({
        [`GET ${STORES}`]: reply.json({ items: [makePartner()] }),
        'PUT /admin/staff/s1/role': reply.json({
          ...BOB,
          role: 'partner',
          partnerId: 'p1',
          storeName: 'Cafe Central',
          twoFactorRequired: false,
        }),
      })
      renderPage()
      await loaded()

      await user.click(button(`Change role of ${BOB.email}`))
      const dialog = within(screen.getByRole('dialog', { name: 'Change role' }))
      await user.selectOptions(dialog.getByLabelText('New role'), 'Partner')
      await dialog.findByRole('option', { name: 'Cafe Central' })
      expect(dialog.getByRole('button', { name: 'Change role' })).toBeDisabled()
      await user.selectOptions(dialog.getByLabelText('Store'), 'Cafe Central')
      await user.click(dialog.getByRole('button', { name: 'Change role' }))

      expect(await screen.findByText('The role of bob@example.test is now Partner.')).toBeInTheDocument()
      expect(bodyOf(requestsTo(fetchMock, 'PUT', '/admin/staff/s1/role')[0])).toEqual({
        role: 'partner',
        partnerId: 'p1',
      })
      const bob = rowOf(BOB.email)
      expect(bob.getByText('Partner')).toBeInTheDocument()
      expect(bob.getByText('Cafe Central')).toBeInTheDocument()
      expect(bob.getByText('No')).toBeInTheDocument()
    })

    it('keeps the store when a partner becomes a partner admin and warns when the store would go', async () => {
      const clerk = makeStaff({
        id: 's4',
        email: 'clerk@example.test',
        role: 'partner',
        partnerId: 'p1',
        storeName: 'Cafe Central',
        twoFactorRequired: false,
      })
      const fetchMock = mockFetch({
        'GET /admin/me': reply.json(TRAVELER_ADMIN),
        [`GET ${LIST}`]: reply.json({ items: [ME, clerk] }),
        [`GET ${STORES}`]: reply.json({ items: [makePartner()] }),
        'PUT /admin/staff/s4/role': reply.json({ ...clerk, role: 'partner_admin', twoFactorRequired: true }),
      })
      renderPage()
      await screen.findByText(clerk.email)

      await user.click(button(`Change role of ${clerk.email}`))
      const dialog = within(screen.getByRole('dialog', { name: 'Change role' }))
      await dialog.findByRole('option', { name: 'Cafe Central' })
      await user.selectOptions(dialog.getByLabelText('New role'), 'Partner admin')
      expect(dialog.getByLabelText('Store')).toHaveValue('p1')
      await user.click(dialog.getByRole('button', { name: 'Change role' }))

      expect(await screen.findByText('The role of clerk@example.test is now Partner admin.')).toBeInTheDocument()
      expect(bodyOf(requestsTo(fetchMock, 'PUT', '/admin/staff/s4/role')[0])).toEqual({
        role: 'partner_admin',
        partnerId: 'p1',
      })

      await user.click(button(`Change role of ${clerk.email}`))
      const again = within(screen.getByRole('dialog', { name: 'Change role' }))
      await user.selectOptions(again.getByLabelText('New role'), 'City Administrator')
      expect(again.getByText('This role has no store. The account leaves its store.')).toBeInTheDocument()
    })

    it('shows the SELF_CHANGE message from the server', async () => {
      mockList({
        'PUT /admin/staff/s1/role': reply.problem(
          409,
          'You cannot change your own role',
          undefined,
          'SELF_CHANGE',
        ),
      })
      renderPage()
      await loaded()

      await user.click(button(`Change role of ${BOB.email}`))
      const dialog = within(screen.getByRole('dialog'))
      await user.selectOptions(dialog.getByLabelText('New role'), 'Traveler Administration')
      await user.click(dialog.getByRole('button', { name: 'Change role' }))

      const alert = await dialog.findByRole('alert')
      expect(alert).toHaveTextContent('You cannot change your own role or deactivate your own account.')
      expect(alert).toHaveTextContent('Server message: You cannot change your own role')
      expect(rowOf(BOB.email).getByText('City Administrator')).toBeInTheDocument()
    })

    it.each(['NOT_A_STAFF_ACCOUNT', 'PROTECTED_ACCOUNT'])('shows the message for %s', async (code) => {
      mockList({
        'PUT /admin/staff/s1/role': reply.problem(409, 'Not a staff account', undefined, code),
      })
      renderPage()
      await loaded()

      await user.click(button(`Change role of ${BOB.email}`))
      const dialog = within(screen.getByRole('dialog'))
      await user.selectOptions(dialog.getByLabelText('New role'), 'Traveler Administration')
      await user.click(dialog.getByRole('button', { name: 'Change role' }))

      expect(await dialog.findByRole('alert')).toHaveTextContent(
        'This account is not a Traveler staff account and cannot be changed here.',
      )
    })

    it('deactivates an account only after confirming', async () => {
      const fetchMock = mockList({
        'PUT /admin/staff/s1/status': reply.json({ ...BOB, status: 'deactivated' }),
      })
      renderPage()
      await loaded()

      await user.click(button(`Deactivate ${BOB.email}`))
      const dialog = within(screen.getByRole('alertdialog', { name: 'Deactivate this account?' }))
      expect(dialog.getByRole('button', { name: 'Cancel' })).toHaveFocus()
      expect(
        dialog.getByText(/loses access within a minute/, { exact: false }),
      ).toBeInTheDocument()

      await user.click(dialog.getByRole('button', { name: 'Cancel' }))
      expect(requestsTo(fetchMock, 'PUT', '/admin/staff/s1/status')).toHaveLength(0)
      expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()

      await user.click(button(`Deactivate ${BOB.email}`))
      await user.click(
        within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Deactivate account' }),
      )

      expect(await screen.findByText('The account bob@example.test was deactivated.')).toBeInTheDocument()
      expect(bodyOf(requestsTo(fetchMock, 'PUT', '/admin/staff/s1/status')[0])).toEqual({
        status: 'deactivated',
      })
      const bob = rowOf(BOB.email)
      expect(bob.getByText('Deactivated')).toBeInTheDocument()
      expect(button(`Reactivate ${BOB.email}`)).toBeEnabled()
      expect(button(`New setup link for ${BOB.email}`)).toBeDisabled()
      expect(button(`Change role of ${BOB.email}`)).toBeDisabled()
    })

    it('reactivates a deactivated account', async () => {
      const fetchMock = mockList({
        'PUT /admin/staff/s2/status': reply.json({ ...CAROL, status: 'active' }),
      })
      renderPage()
      await loaded()
      await user.click(screen.getByLabelText('Show deactivated accounts'))
      await screen.findByText(CAROL.email)

      await user.click(button(`Reactivate ${CAROL.email}`))
      await user.click(
        within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Reactivate account' }),
      )

      expect(await screen.findByText('The account carol@example.test was reactivated.')).toBeInTheDocument()
      expect(bodyOf(requestsTo(fetchMock, 'PUT', '/admin/staff/s2/status')[0])).toEqual({
        status: 'active',
      })
      expect(rowOf(CAROL.email).getByText('Active')).toBeInTheDocument()
    })

    it('disables the role change and the deactivation on the own row', async () => {
      mockList()
      renderPage()
      await loaded()

      expect(button(`Change role of ${ME.email}`)).toBeDisabled()
      expect(button(`Deactivate ${ME.email}`)).toBeDisabled()
      expect(rowOf(ME.email).getByText('(you)')).toBeInTheDocument()
      expect(
        screen.getByText('You cannot change your own role or deactivate your own account.'),
      ).toBeInTheDocument()
      expect(button(`Change role of ${BOB.email}`)).toBeEnabled()
      expect(button(`Deactivate ${BOB.email}`)).toBeEnabled()
    })

    it('creates a new setup link after confirming and shows it once', async () => {
      const fetchMock = mockList({
        'POST /admin/staff/s1/setup-link': reply.json({ setupLink: SETUP_LINK }),
      })
      renderPage()
      await loaded()

      await user.click(button(`New setup link for ${BOB.email}`))
      const confirm = within(screen.getByRole('alertdialog'))
      expect(requestsTo(fetchMock, 'POST', '/admin/staff/s1/setup-link')).toHaveLength(0)
      await user.click(confirm.getByRole('button', { name: 'Create link' }))

      expect(await screen.findByDisplayValue(SETUP_LINK)).toBeInTheDocument()
      expect(screen.getByText('This link is shown only once')).toBeInTheDocument()

      await user.click(screen.getByRole('button', { name: 'Close' }))
      expect(screen.queryByDisplayValue(SETUP_LINK)).not.toBeInTheDocument()

      await user.click(button(`New setup link for ${BOB.email}`))
      expect(screen.queryByDisplayValue(SETUP_LINK)).not.toBeInTheDocument()
    })

    it('shows the error when the new setup link fails', async () => {
      mockList({
        'POST /admin/staff/s1/setup-link': reply.problem(
          409,
          'Account is deactivated',
          undefined,
          'ACCOUNT_DEACTIVATED',
        ),
      })
      renderPage()
      await loaded()

      await user.click(button(`New setup link for ${BOB.email}`))
      await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Create link' }))

      expect(await screen.findByRole('alert')).toHaveTextContent(
        'This account is deactivated. Reactivate it first.',
      )
    })
  })

  it('keeps other roles away from the page', async () => {
    const fetchMock = mockFetch({
      'GET /admin/me': reply.json(CITY_ADMIN),
      'GET /admin/attractions?includeRemoved=false': reply.json({ items: [] }),
    })
    renderPage()

    expect(
      await screen.findByRole('heading', { level: 1, name: 'City Administrator' }),
    ).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Staff accounts' })).not.toBeInTheDocument()
    expect(requestsTo(fetchMock, 'GET', LIST)).toHaveLength(0)
  })
})

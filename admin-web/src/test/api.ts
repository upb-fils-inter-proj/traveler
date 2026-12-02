import { vi } from 'vitest'
import type { Attraction } from '../api/attractions.ts'
import type { Partner } from '../api/partners.ts'
import type { PartnerReward, Reward } from '../api/rewards.ts'
import type { StaffAccount } from '../api/staff.ts'

type Reply = () => Response | Promise<Response>

export const reply = {
  json:
    (body: unknown, status = 200): Reply =>
    () =>
      new Response(JSON.stringify(body), {
        status,
        headers: { 'Content-Type': 'application/json' },
      }),
  problem:
    (
      status: number,
      detail?: string,
      errors?: { field: string; message: string }[],
      code?: string,
    ): Reply =>
    () =>
      new Response(JSON.stringify({ type: 'about:blank', title: 'Error', status, detail, errors, code }), {
        status,
        headers: { 'Content-Type': 'application/problem+json' },
      }),
}

/**
 * Replaces fetch with a table of answers keyed by "METHOD url". A request
 * that is not in the table gets a 500 that names it, so the test fails.
 */
export function mockFetch(routes: Record<string, Reply>) {
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init: RequestInit = {}) => {
    const key = `${(init.method ?? 'GET').toUpperCase()} ${String(input)}`
    const answer = routes[key]
    return answer ? answer() : reply.problem(500, `Unexpected request ${key}`)()
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

/** The requests made with the given method and URL, with their options. */
export function requestsTo(
  fetchMock: ReturnType<typeof mockFetch>,
  method: string,
  url: string,
): RequestInit[] {
  return fetchMock.mock.calls
    .filter(([input, init]) => String(input) === url && (init?.method ?? 'GET') === method)
    .map(([, init]) => init ?? {})
}

export function makeAttraction(overrides: Partial<Attraction> = {}): Attraction {
  return {
    id: 'a1',
    status: 'open',
    location: { lat: 45.36009, lon: 25.54273 },
    pointValue: 10,
    visitMinutes: 15,
    dangerRadiusM: 100,
    dangerFlag: false,
    dangerMessage: null,
    qrVersion: 1,
    hasPhoto: false,
    version: 42,
    translations: {
      ro: { name: 'Castelul Peleș', description: 'Fostă reședință regală.', history: null, sources: null },
      en: { name: 'Peleș Castle', description: 'Former royal residence.', history: null, sources: null },
    },
    ...overrides,
  }
}

export const CITY_ADMIN = { email: 'ana@example.test', role: 'city_admin' }

export const TRAVELER_ADMIN = { email: 'admin@example.test', role: 'traveler_admin' }

export function makeStaff(overrides: Partial<StaffAccount> = {}): StaffAccount {
  return {
    id: 's1',
    email: 'bob@example.test',
    name: 'Bob Ionescu',
    role: 'city_admin',
    status: 'active',
    twoFactorRequired: true,
    partnerId: null,
    storeName: null,
    createdAt: '2026-11-01T10:00:00Z',
    lastLoginAt: null,
    ...overrides,
  }
}

export const PARTNER = { email: 'cafe@example.test', role: 'partner' }

export const PARTNER_ADMIN = { email: 'owner@example.test', role: 'partner_admin' }

export function makePartner(overrides: Partial<Partner> = {}): Partner {
  return {
    id: 'p1',
    storeName: 'Cafe Central',
    address: 'Strada Republicii 1, Sinaia',
    location: { lat: 45.35, lon: 25.55 },
    contactEmail: 'store@example.test',
    status: 'active',
    staff: [
      { id: 's10', email: 'owner@example.test', role: 'partner_admin', status: 'active' },
      { id: 's11', email: 'cafe@example.test', role: 'partner', status: 'active' },
    ],
    createdAt: '2026-12-14T10:00:00Z',
    ...overrides,
  }
}

export function makeReward(overrides: Partial<Reward> = {}): Reward {
  return {
    id: 'r1',
    title: 'Free coffee',
    description: 'One coffee of your choice',
    pointCost: 150,
    voucherValidDays: 30,
    availableFrom: null,
    availableUntil: null,
    status: 'active',
    version: 17,
    createdAt: '2026-12-14T10:00:00Z',
    updatedAt: '2026-12-14T10:00:00Z',
    partnerId: 'p1',
    storeName: 'Cafe Central',
    storeStatus: 'active',
    removalReason: null,
    removedAt: null,
    ...overrides,
  }
}

export function makePartnerReward(overrides: Partial<PartnerReward> = {}): PartnerReward {
  return {
    rewardId: 'r1',
    title: 'Free coffee',
    description: 'One coffee of your choice',
    pointCost: 150,
    voucherValidDays: 30,
    availableFrom: null,
    availableUntil: null,
    rewardStatus: 'active',
    assignmentStatus: 'active',
    removalReason: null,
    removedAt: null,
    ...overrides,
  }
}

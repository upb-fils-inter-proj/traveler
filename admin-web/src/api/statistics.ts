import type { ApiClient } from './client.ts'

/** Aggregated numbers only: the API gives no names, accounts or positions of tourists. */
export interface AttractionStats {
  attractionId: string
  name: string
  claims: number
  routeInclusions: number
}

export interface DayStats {
  /** Calendar day, YYYY-MM-DD, in the Europe/Bucharest calendar. */
  day: string
  claims: number
  routeInclusions: number
  redemptions: number
}

export interface StatsTotals {
  claims: number
  routeInclusions: number
  redemptions: number
  pointsSpent: number
}

export interface Statistics {
  from: string
  to: string
  attractions: AttractionStats[]
  days: DayStats[]
  totals: StatsTotals
}

export interface RewardStats {
  rewardId: string
  title: string
  partnerId: string
  storeName: string
  redemptions: number
  pointsSpent: number
}

export interface RewardStatistics {
  from: string
  to: string
  rewards: RewardStats[]
}

export interface StatsQuery {
  /** Empty means all attractions. */
  attractionId: string
  from: string
  to: string
}

/** The longest range the API accepts, in days. */
export const MAX_RANGE_DAYS = 366
/** The range that is shown first, in days. */
export const DEFAULT_RANGE_DAYS = 30

const DAY_MS = 24 * 60 * 60 * 1000

function pad(value: number): string {
  return String(value).padStart(2, '0')
}

/** A date as YYYY-MM-DD in the browser's own calendar. */
export function toDay(date: Date): string {
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

/** The last 30 days, today included. */
export function defaultRange(now: Date = new Date()): { from: string; to: string } {
  const start = new Date(now.getFullYear(), now.getMonth(), now.getDate() - (DEFAULT_RANGE_DAYS - 1))
  return { from: toDay(start), to: toDay(now) }
}

function utcMillis(day: string): number {
  return Date.parse(`${day}T00:00:00Z`)
}

export type RangeProblem = 'missing' | 'order' | 'tooLong'

/** Checks a date range before it is sent. Returns null when it is fine. */
export function checkRange(from: string, to: string): RangeProblem | null {
  if (from === '' || to === '' || Number.isNaN(utcMillis(from)) || Number.isNaN(utcMillis(to))) {
    return 'missing'
  }
  const days = Math.round((utcMillis(to) - utcMillis(from)) / DAY_MS) + 1
  if (days < 1) return 'order'
  if (days > MAX_RANGE_DAYS) return 'tooLong'
  return null
}

function rangeParams(query: { from: string; to: string }, attractionId = ''): string {
  const params = new URLSearchParams()
  if (attractionId !== '') params.set('attractionId', attractionId)
  params.set('from', query.from)
  params.set('to', query.to)
  return params.toString()
}

export function getStatistics(api: ApiClient, query: StatsQuery, signal?: AbortSignal) {
  return api.json<Statistics>(`/admin/statistics?${rangeParams(query, query.attractionId)}`, {
    signal,
  })
}

/** Redemptions per reward and store. Only for Traveler Administration. */
export async function getRewardStatistics(
  api: ApiClient,
  query: { from: string; to: string },
  signal?: AbortSignal,
): Promise<RewardStatistics> {
  const body = await api.json<
    Partial<RewardStatistics> & { items?: RewardStats[] } & { from: string; to: string }
  >(`/admin/statistics/rewards?${rangeParams(query)}`, { signal })
  return { from: body.from, to: body.to, rewards: body.rewards ?? body.items ?? [] }
}

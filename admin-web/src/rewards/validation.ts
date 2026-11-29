import type { Reward, RewardInput } from '../api/rewards.ts'

export const TITLE_MAX = 120
export const DESCRIPTION_MAX = 2000
export const POINTS_MAX = 1_000_000
export const DAYS_MAX = 3650
export const DEFAULT_VALID_DAYS = 30

export interface RewardFormValues {
  title: string
  description: string
  pointCost: string
  voucherValidDays: string
  /** Local date and time as a datetime-local input holds it, or empty. */
  availableFrom: string
  availableUntil: string
  partnerIds: string[]
}

export function emptyReward(): RewardFormValues {
  return {
    title: '',
    description: '',
    pointCost: '',
    voucherValidDays: String(DEFAULT_VALID_DAYS),
    availableFrom: '',
    availableUntil: '',
    partnerIds: [],
  }
}

/** An ISO instant as the value of a datetime-local input (local time). */
export function toLocalInput(iso: string | null): string {
  if (iso === null) return ''
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return ''
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`
}

export function rewardValues(reward: Reward): RewardFormValues {
  return {
    title: reward.title,
    description: reward.description,
    pointCost: String(reward.pointCost),
    voucherValidDays: String(reward.voucherValidDays),
    availableFrom: toLocalInput(reward.availableFrom),
    availableUntil: toLocalInput(reward.availableUntil),
    partnerIds: [],
  }
}

export type RewardField =
  | 'title'
  | 'description'
  | 'pointCost'
  | 'voucherValidDays'
  | 'availableFrom'
  | 'availableUntil'
  | 'partnerIds'

export const REWARD_FIELDS: readonly RewardField[] = [
  'title',
  'description',
  'pointCost',
  'voucherValidDays',
  'availableFrom',
  'availableUntil',
  'partnerIds',
]

export type RewardIssue =
  | { code: 'required' | 'wholeNumber' | 'untilBeforeFrom' | 'dateInvalid' }
  | { code: 'tooLong' | 'outOfRange'; max: number }

function whole(text: string): number | null {
  const trimmed = text.trim()
  if (!/^\d+$/.test(trimmed)) return null
  const number = Number(trimmed)
  return Number.isSafeInteger(number) ? number : null
}

function instant(local: string): number | null {
  const time = new Date(local).getTime()
  return Number.isNaN(time) ? null : time
}

/** The checks of the API contract, so most mistakes are caught before sending. */
export function validateReward(values: RewardFormValues): Partial<Record<RewardField, RewardIssue>> {
  const issues: Partial<Record<RewardField, RewardIssue>> = {}
  const text = (field: 'title' | 'description', max: number) => {
    const value = values[field].trim()
    if (value === '') issues[field] = { code: 'required' }
    else if (value.length > max) issues[field] = { code: 'tooLong', max }
  }
  text('title', TITLE_MAX)
  text('description', DESCRIPTION_MAX)

  const number = (field: 'pointCost' | 'voucherValidDays', max: number) => {
    if (values[field].trim() === '') {
      issues[field] = { code: 'required' }
      return
    }
    const parsed = whole(values[field])
    if (parsed === null) issues[field] = { code: 'wholeNumber' }
    else if (parsed < 1 || parsed > max) issues[field] = { code: 'outOfRange', max }
  }
  number('pointCost', POINTS_MAX)
  number('voucherValidDays', DAYS_MAX)

  const from = values.availableFrom === '' ? null : instant(values.availableFrom)
  const until = values.availableUntil === '' ? null : instant(values.availableUntil)
  if (values.availableFrom !== '' && from === null) issues.availableFrom = { code: 'dateInvalid' }
  if (values.availableUntil !== '' && until === null) issues.availableUntil = { code: 'dateInvalid' }
  if (from !== null && until !== null && until <= from) {
    issues.availableUntil = { code: 'untilBeforeFrom' }
  }
  return issues
}

/** The request body for values that passed validation. */
export function toRewardInput(values: RewardFormValues): RewardInput {
  const input: RewardInput = {
    title: values.title.trim(),
    description: values.description.trim(),
    pointCost: Number(values.pointCost.trim()),
    voucherValidDays: Number(values.voucherValidDays.trim()),
  }
  if (values.availableFrom !== '') input.availableFrom = new Date(values.availableFrom).toISOString()
  if (values.availableUntil !== '') {
    input.availableUntil = new Date(values.availableUntil).toISOString()
  }
  return input
}

/** Active stores of a reward: those whose assignment and store are both active. */
export function activeStoreCount(reward: Reward): number {
  return reward.assignments.filter(
    (assignment) => assignment.status === 'active' && assignment.partnerStatus === 'active',
  ).length
}

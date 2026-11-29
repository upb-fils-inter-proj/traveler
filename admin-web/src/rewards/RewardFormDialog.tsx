import { type FormEvent, useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import TextField from '../admin/TextField.tsx'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { type ApiError, toApiError } from '../api/client.ts'
import { useApiClient, useResource } from '../api/hooks.ts'
import { listPartners } from '../api/partners.ts'
import { createReward, type Reward, updateReward } from '../api/rewards.ts'
import Modal from '../staff/Modal.tsx'
import {
  DAYS_MAX,
  DESCRIPTION_MAX,
  emptyReward,
  POINTS_MAX,
  REWARD_FIELDS,
  type RewardField,
  type RewardFormValues,
  type RewardIssue,
  rewardValues,
  TITLE_MAX,
  toRewardInput,
  validateReward,
} from './validation.ts'

interface RewardFormDialogProps {
  /** The reward to edit, or nothing to create one. */
  reward?: Reward
  onSaved: (reward: Reward, created: boolean) => void
  onClose: () => void
}

/** Creates a reward with its stores, or edits the reward's own fields. */
export default function RewardFormDialog({ reward, onSaved, onClose }: RewardFormDialogProps) {
  const { t } = useTranslation()
  const api = useApiClient()
  const idPrefix = useId()
  const mode = reward ? 'edit' : 'create'
  const [values, setValues] = useState<RewardFormValues>(() =>
    reward ? rewardValues(reward) : emptyReward(),
  )
  const [submitted, setSubmitted] = useState(false)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const [serverErrors, setServerErrors] = useState<Partial<Record<RewardField, string>>>({})
  const [stores, , reloadStores] = useResource(mode === 'create' ? 'stores' : 'none', (signal) =>
    mode === 'create' ? listPartners(api, false, signal) : Promise.resolve([]),
  )

  const issues = submitted ? validateReward(values) : {}
  const issueText = (issue: RewardIssue) =>
    issue.code === 'tooLong'
      ? t('rewards.form.errors.tooLong', { max: issue.max })
      : issue.code === 'outOfRange'
        ? t('rewards.form.errors.outOfRange', { max: issue.max })
        : t(`rewards.form.errors.${issue.code}`)
  const errorFor = (field: RewardField): string | undefined => {
    const issue = issues[field]
    return issue ? issueText(issue) : serverErrors[field]
  }
  const fieldId = (field: string) => `${idPrefix}-${field}`

  const setField = <K extends keyof RewardFormValues>(key: K, value: RewardFormValues[K]) => {
    setValues((current) => ({ ...current, [key]: value }))
    setServerErrors((current) => {
      if (!(key in current)) return current
      const next = { ...current }
      delete next[key as RewardField]
      return next
    })
  }

  const toggleStore = (id: string, checked: boolean) =>
    setField(
      'partnerIds',
      checked ? [...values.partnerIds, id] : values.partnerIds.filter((item) => item !== id),
    )

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setSubmitted(true)
    if (Object.keys(validateReward(values)).length > 0) return

    setSaving(true)
    setError(null)
    setServerErrors({})
    try {
      const input = toRewardInput(values)
      const saved = reward
        ? await updateReward(api, reward.id, input)
        : await createReward(api, { ...input, partnerIds: values.partnerIds })
      onSaved(saved, reward === undefined)
      onClose()
    } catch (caught) {
      const failure = toApiError(caught)
      const mapped: Partial<Record<RewardField, string>> = {}
      for (const item of failure.fieldErrors) {
        if ((REWARD_FIELDS as readonly string[]).includes(item.field)) {
          mapped[item.field as RewardField] = item.message
        }
      }
      setServerErrors(mapped)
      setError(failure)
      setSaving(false)
    }
  }

  const storeList = stores.status === 'ok' ? stores.data : []

  return (
    <Modal title={t(mode === 'create' ? 'rewards.create.title' : 'rewards.edit.title')} onClose={onClose}>
      <form noValidate onSubmit={(event) => void submit(event)}>
        <TextField
          id={fieldId('title')}
          label={t('rewards.form.title')}
          value={values.title}
          onChange={(value) => setField('title', value)}
          error={errorFor('title')}
          hint={t('rewards.form.limit', { max: TITLE_MAX })}
          required
        />
        <TextField
          id={fieldId('description')}
          label={t('rewards.form.description')}
          value={values.description}
          onChange={(value) => setField('description', value)}
          error={errorFor('description')}
          hint={t('rewards.form.limit', { max: DESCRIPTION_MAX })}
          multiline
          required
        />
        <div className="field-row">
          <TextField
            id={fieldId('pointCost')}
            label={t('rewards.form.pointCost')}
            value={values.pointCost}
            onChange={(value) => setField('pointCost', value)}
            error={errorFor('pointCost')}
            hint={t('rewards.form.range', { max: POINTS_MAX.toLocaleString('en') })}
            inputMode="numeric"
            required
          />
          <TextField
            id={fieldId('voucherValidDays')}
            label={t('rewards.form.voucherValidDays')}
            value={values.voucherValidDays}
            onChange={(value) => setField('voucherValidDays', value)}
            error={errorFor('voucherValidDays')}
            hint={t('rewards.form.range', { max: DAYS_MAX })}
            inputMode="numeric"
            required
          />
        </div>
        <fieldset>
          <legend>{t('rewards.form.window')}</legend>
          <p className="hint">{t('rewards.form.windowHint')}</p>
          <div className="field-row">
            <TextField
              id={fieldId('availableFrom')}
              label={t('rewards.form.availableFrom')}
              value={values.availableFrom}
              onChange={(value) => setField('availableFrom', value)}
              error={errorFor('availableFrom')}
              type="datetime-local"
            />
            <TextField
              id={fieldId('availableUntil')}
              label={t('rewards.form.availableUntil')}
              value={values.availableUntil}
              onChange={(value) => setField('availableUntil', value)}
              error={errorFor('availableUntil')}
              type="datetime-local"
            />
          </div>
        </fieldset>

        {mode === 'create' ? (
          <fieldset>
            <legend>{t('rewards.form.stores')}</legend>
            <p className="hint">{t('rewards.form.storesHint')}</p>
            {stores.status === 'loading' && <p role="status">{t('partners.loading')}</p>}
            {stores.status === 'error' && (
              <ApiErrorMessage error={stores.error} onRetry={reloadStores} />
            )}
            {stores.status === 'ok' && storeList.length === 0 && (
              <p className="hint">{t('rewards.form.noStores')}</p>
            )}
            {storeList.map((store) => (
              <label key={store.id} className="checkbox store-choice">
                <input
                  type="checkbox"
                  checked={values.partnerIds.includes(store.id)}
                  onChange={(event) => toggleStore(store.id, event.target.checked)}
                />
                {store.storeName}
                <span className="hint"> {store.address}</span>
              </label>
            ))}
            {errorFor('partnerIds') && <p className="field-error">{errorFor('partnerIds')}</p>}
          </fieldset>
        ) : (
          <p className="hint">{t('rewards.form.storesElsewhere')}</p>
        )}

        {submitted && Object.keys(issues).length > 0 && (
          <p className="field-error" role="alert">
            {t('rewards.form.fixErrors')}
          </p>
        )}
        {error && (
          <ApiErrorMessage
            error={error}
            fieldErrors={error.fieldErrors.filter(
              (item) => !(REWARD_FIELDS as readonly string[]).includes(item.field),
            )}
          />
        )}
        <div className="button-row">
          <button type="submit" disabled={saving}>
            {saving
              ? t('rewards.form.saving')
              : t(mode === 'create' ? 'rewards.form.create' : 'rewards.form.save')}
          </button>
          <button type="button" className="secondary" onClick={onClose}>
            {t('staff.actions.cancel')}
          </button>
        </div>
        <p className="hint">{t('rewards.reachHint')}</p>
      </form>
    </Modal>
  )
}

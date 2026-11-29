import { type FormEvent, lazy, Suspense, useCallback, useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import TextField from '../admin/TextField.tsx'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import type { LatLon } from '../api/attractions.ts'
import { type ApiError, toApiError } from '../api/client.ts'
import { useApiClient, useResource } from '../api/hooks.ts'
import {
  createPartner,
  type Partner,
  type PartnerInput,
  updatePartner,
} from '../api/partners.ts'
import { listStaff } from '../api/staff.ts'
import { formatCoordinate, parseDecimal } from '../attractions/formValues.ts'
import Modal from '../staff/Modal.tsx'
import SetupLinkPanel from '../staff/SetupLinkPanel.tsx'
import {
  ACCOUNT_NAME_MAX,
  ADDRESS_MAX,
  EMPTY_PARTNER_FORM,
  type PartnerField,
  type PartnerFormValues,
  type PartnerIssue,
  PARTNER_FIELDS,
  pinOf,
  STORE_NAME_MAX,
  validatePartner,
} from './validation.ts'

// Leaflet is only downloaded when a form is opened.
const LocationMap = lazy(() => import('../attractions/LocationMap.tsx'))

interface PartnerFormDialogProps {
  /** The store to edit, or nothing to onboard a new one. */
  partner?: Partner
  /** Accounts that already have a store, left out of the existing-account choice. */
  takenStaffIds?: ReadonlySet<string>
  /** Receives the store as soon as the server saved it. */
  onSaved: (partner: Partner, created: boolean) => void
  onClose: () => void
}

function valuesFrom(partner: Partner | undefined): PartnerFormValues {
  if (!partner) return EMPTY_PARTNER_FORM
  return {
    ...EMPTY_PARTNER_FORM,
    storeName: partner.storeName,
    address: partner.address,
    lat: formatCoordinate(partner.location.lat),
    lon: formatCoordinate(partner.location.lon),
    contactEmail: partner.contactEmail,
  }
}

/** Onboards a partner store (with a new or an existing account), or edits one. */
export default function PartnerFormDialog({
  partner,
  takenStaffIds,
  onSaved,
  onClose,
}: PartnerFormDialogProps) {
  const { t } = useTranslation()
  const api = useApiClient()
  const idPrefix = useId()
  const mode = partner ? 'edit' : 'create'
  const [values, setValues] = useState<PartnerFormValues>(() => valuesFrom(partner))
  const [submitted, setSubmitted] = useState(false)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const [serverErrors, setServerErrors] = useState<Partial<Record<PartnerField, string>>>({})
  const [setupLink, setSetupLink] = useState<string | null>(null)
  const [accounts, , reloadAccounts] = useResource(
    mode === 'create' && values.account === 'existing' ? 'partner-accounts' : 'none',
    (signal) =>
      mode === 'create' && values.account === 'existing'
        ? listStaff(api, false, signal)
        : Promise.resolve([]),
  )

  const issues = submitted ? validatePartner(values, mode) : {}
  const issueText = (issue: PartnerIssue, field: PartnerField) => {
    if (issue.code === 'tooLong') return t('partners.form.errors.tooLong', { max: issue.max })
    if (issue.code === 'required' && field === 'staffUserId') {
      return t('partners.form.errors.accountRequired')
    }
    return t(`partners.form.errors.${issue.code}`)
  }
  const errorFor = (field: PartnerField): string | undefined => {
    const issue = issues[field]
    return issue ? issueText(issue, field) : serverErrors[field]
  }
  const fieldId = (field: string) => `${idPrefix}-${field.replaceAll('.', '-')}`

  const setField = <K extends keyof PartnerFormValues>(
    key: K,
    value: PartnerFormValues[K],
    ...cleared: PartnerField[]
  ) => {
    setValues((current) => ({ ...current, [key]: value }))
    setServerErrors((current) => {
      if (!cleared.some((field) => field in current)) return current
      const next = { ...current }
      for (const field of cleared) delete next[field]
      return next
    })
  }

  const placePin = useCallback((position: LatLon) => {
    setValues((current) => ({
      ...current,
      lat: formatCoordinate(position.lat),
      lon: formatCoordinate(position.lon),
    }))
    setServerErrors((current) => {
      const next = { ...current }
      delete next.location
      delete next['location.lat']
      delete next['location.lon']
      return next
    })
  }, [])

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setSubmitted(true)
    if (Object.keys(validatePartner(values, mode)).length > 0) return

    const base: PartnerInput = {
      storeName: values.storeName.trim(),
      address: values.address.trim(),
      location: {
        lat: parseDecimal(values.lat) ?? Number.NaN,
        lon: parseDecimal(values.lon) ?? Number.NaN,
      },
    }
    if (values.contactEmail.trim() !== '') base.contactEmail = values.contactEmail.trim()

    setSaving(true)
    setError(null)
    setServerErrors({})
    try {
      if (partner) {
        onSaved(await updatePartner(api, partner.id, base), false)
        onClose()
      } else {
        const created = await createPartner(
          api,
          values.account === 'new'
            ? {
                ...base,
                newAccount: { email: values.accountEmail.trim(), name: values.accountName.trim() },
              }
            : { ...base, staffUserId: values.staffUserId },
        )
        onSaved(created.partner, true)
        if (created.setupLink !== null) {
          setSetupLink(created.setupLink)
        } else {
          onClose()
        }
      }
    } catch (caught) {
      const failure = toApiError(caught)
      const mapped: Partial<Record<PartnerField, string>> = {}
      for (const item of failure.fieldErrors) {
        if ((PARTNER_FIELDS as readonly string[]).includes(item.field)) {
          mapped[item.field as PartnerField] = item.message
        }
      }
      if (failure.status === 409 && failure.code === 'EMAIL_TAKEN') {
        mapped['newAccount.email'] = t('partners.form.errors.emailTaken')
      }
      setServerErrors(mapped)
      setError(failure)
    } finally {
      setSaving(false)
    }
  }

  if (setupLink !== null) {
    return (
      <Modal title={t('partners.create.createdTitle')} onClose={onClose}>
        <p>
          {t('partners.create.created', {
            store: values.storeName.trim(),
            email: values.accountEmail.trim(),
          })}
        </p>
        <SetupLinkPanel link={setupLink} onDone={onClose} />
      </Modal>
    )
  }

  const shown = (failure: ApiError) =>
    failure.fieldErrors.filter((item) => !(PARTNER_FIELDS as readonly string[]).includes(item.field))
  const partnerAccounts = (accounts.status === 'ok' ? accounts.data : []).filter(
    (account) => account.role === 'partner' && !takenStaffIds?.has(account.id),
  )
  const locationError = errorFor('location')

  return (
    <Modal
      title={t(mode === 'create' ? 'partners.create.title' : 'partners.edit.title')}
      onClose={onClose}
    >
      <form noValidate onSubmit={(event) => void submit(event)}>
        <TextField
          id={fieldId('storeName')}
          label={t('partners.form.storeName')}
          value={values.storeName}
          onChange={(value) => setField('storeName', value, 'storeName')}
          error={errorFor('storeName')}
          hint={t('partners.form.limit', { max: STORE_NAME_MAX })}
          required
        />
        <TextField
          id={fieldId('address')}
          label={t('partners.form.address')}
          value={values.address}
          onChange={(value) => setField('address', value, 'address')}
          error={errorFor('address')}
          hint={t('partners.form.limit', { max: ADDRESS_MAX })}
          required
        />
        <fieldset>
          <legend>{t('partners.form.location')}</legend>
          <p className="hint">{t('partners.form.mapHint')}</p>
          <Suspense fallback={<p role="status">{t('attractions.form.mapLoading')}</p>}>
            <LocationMap position={pinOf(values)} onChange={placePin} />
          </Suspense>
          <div className="field-row">
            <TextField
              id={fieldId('location.lat')}
              label={t('attractions.form.latitude')}
              value={values.lat}
              onChange={(value) => setField('lat', value, 'location', 'location.lat')}
              error={errorFor('location.lat')}
              inputMode="decimal"
              required
            />
            <TextField
              id={fieldId('location.lon')}
              label={t('attractions.form.longitude')}
              value={values.lon}
              onChange={(value) => setField('lon', value, 'location', 'location.lon')}
              error={errorFor('location.lon')}
              inputMode="decimal"
              required
            />
          </div>
          {locationError && <p className="field-error">{locationError}</p>}
        </fieldset>
        <TextField
          id={fieldId('contactEmail')}
          label={t(mode === 'create' ? 'partners.form.contactEmailOptional' : 'partners.form.contactEmail')}
          hint={mode === 'create' ? t('partners.form.contactEmailHint') : undefined}
          value={values.contactEmail}
          onChange={(value) => setField('contactEmail', value, 'contactEmail')}
          error={errorFor('contactEmail')}
          type="email"
          required={mode === 'edit'}
        />

        {mode === 'create' && (
          <fieldset>
            <legend>{t('partners.form.account')}</legend>
            <div className="radio-row">
              <label className="checkbox">
                <input
                  type="radio"
                  name={`${idPrefix}-account`}
                  checked={values.account === 'new'}
                  onChange={() => setField('account', 'new')}
                />
                {t('partners.form.accountNew')}
              </label>
              <label className="checkbox">
                <input
                  type="radio"
                  name={`${idPrefix}-account`}
                  checked={values.account === 'existing'}
                  onChange={() => setField('account', 'existing')}
                />
                {t('partners.form.accountExisting')}
              </label>
            </div>
            {values.account === 'new' ? (
              <>
                <TextField
                  id={fieldId('newAccount.email')}
                  label={t('partners.form.accountEmail')}
                  value={values.accountEmail}
                  onChange={(value) => setField('accountEmail', value, 'newAccount.email')}
                  error={errorFor('newAccount.email')}
                  type="email"
                  required
                />
                <TextField
                  id={fieldId('newAccount.name')}
                  label={t('partners.form.accountName')}
                  value={values.accountName}
                  onChange={(value) => setField('accountName', value, 'newAccount.name')}
                  error={errorFor('newAccount.name')}
                  hint={t('partners.form.limit', { max: ACCOUNT_NAME_MAX })}
                  required
                />
                <p className="hint">{t('partners.form.newAccountNote')}</p>
              </>
            ) : (
              <div className="field">
                <label htmlFor={fieldId('staffUserId')}>{t('partners.form.accountPick')}</label>
                {accounts.status === 'error' ? (
                  <ApiErrorMessage error={accounts.error} onRetry={reloadAccounts} />
                ) : (
                  <select
                    id={fieldId('staffUserId')}
                    value={values.staffUserId}
                    aria-required
                    aria-invalid={errorFor('staffUserId') ? true : undefined}
                    aria-describedby={
                      errorFor('staffUserId') ? `${fieldId('staffUserId')}-error` : undefined
                    }
                    onChange={(event) => setField('staffUserId', event.target.value, 'staffUserId')}
                  >
                    <option value="">
                      {accounts.status === 'loading'
                        ? t('partners.form.accountsLoading')
                        : t('partners.form.accountPlaceholder')}
                    </option>
                    {partnerAccounts.map((account) => (
                      <option key={account.id} value={account.id}>
                        {account.name ? `${account.name} (${account.email})` : account.email}
                      </option>
                    ))}
                  </select>
                )}
                {accounts.status === 'ok' && partnerAccounts.length === 0 && (
                  <p className="hint">{t('partners.form.noFreeAccounts')}</p>
                )}
                {errorFor('staffUserId') && (
                  <p id={`${fieldId('staffUserId')}-error`} className="field-error">
                    {errorFor('staffUserId')}
                  </p>
                )}
              </div>
            )}
          </fieldset>
        )}

        {submitted && Object.keys(issues).length > 0 && (
          <p className="field-error" role="alert">
            {t('partners.form.fixErrors')}
          </p>
        )}
        {error && <ApiErrorMessage error={error} fieldErrors={shown(error)} />}
        <div className="button-row">
          <button type="submit" disabled={saving}>
            {saving
              ? t('partners.form.saving')
              : t(mode === 'create' ? 'partners.form.create' : 'partners.form.save')}
          </button>
          <button type="button" className="secondary" onClick={onClose}>
            {t('staff.actions.cancel')}
          </button>
        </div>
        {mode === 'create' && <p className="hint">{t('partners.form.reachHint')}</p>}
      </form>
    </Modal>
  )
}

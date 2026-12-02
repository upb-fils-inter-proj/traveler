import { type FormEvent, useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { ApiError, type FieldError, toApiError } from '../api/client.ts'
import { createStaff, STAFF_ROLES, type StaffAccount } from '../api/staff.ts'
import { useApiClient } from '../api/hooks.ts'
import { isPartnerRole, type StaffRole } from '../sections.ts'
import Modal from './Modal.tsx'
import { useRoleText } from './roleText.ts'
import SetupLinkPanel from './SetupLinkPanel.tsx'
import StoreSelect from './StoreSelect.tsx'
import {
  EMPTY_STAFF_FORM,
  NAME_MAX,
  type StaffFormValues,
  type StaffIssue,
  validateStaff,
} from './validation.ts'

type FormField = keyof StaffFormValues
const FORM_FIELDS: readonly string[] = ['email', 'name', 'role', 'partnerId']

interface CreateStaffDialogProps {
  /** Receives the new account as soon as the server created it. */
  onCreated: (account: StaffAccount) => void
  onClose: () => void
}

/** The form for a new staff account, then the one-time setup link. */
export default function CreateStaffDialog({ onCreated, onClose }: CreateStaffDialogProps) {
  const { t } = useTranslation()
  const api = useApiClient()
  const roleText = useRoleText()
  const idPrefix = useId()
  const [values, setValues] = useState<StaffFormValues>(EMPTY_STAFF_FORM)
  const [submitted, setSubmitted] = useState(false)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const [serverErrors, setServerErrors] = useState<Partial<Record<FormField, string>>>({})
  const [setupLink, setSetupLink] = useState<string | null>(null)

  const issues = submitted ? validateStaff(values) : {}
  const issueText = (issue: StaffIssue) =>
    issue === 'nameTooLong'
      ? t('staff.form.errors.nameTooLong', { max: NAME_MAX })
      : t(`staff.form.errors.${issue}`)
  const errorFor = (field: FormField): string | undefined => {
    const issue = issues[field]
    return issue ? issueText(issue) : serverErrors[field]
  }
  const fieldId = (field: FormField) => `${idPrefix}-${field}`

  const setField = <K extends FormField>(field: K, value: StaffFormValues[K]) => {
    setValues((current) => ({ ...current, [field]: value }))
    setServerErrors((current) => {
      if (!(field in current)) return current
      const next = { ...current }
      delete next[field]
      return next
    })
  }

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setSubmitted(true)
    if (Object.keys(validateStaff(values)).length > 0 || values.role === '') return

    setSaving(true)
    setError(null)
    setServerErrors({})
    try {
      const created = await createStaff(api, {
        email: values.email.trim(),
        name: values.name.trim(),
        role: values.role,
        ...(isPartnerRole(values.role) ? { partnerId: values.partnerId } : {}),
      })
      onCreated(created.account)
      setSetupLink(created.setupLink)
    } catch (caught) {
      const failure = toApiError(caught)
      if (failure.status === 409 && failure.code === 'EMAIL_TAKEN') {
        setServerErrors({ email: t('staff.form.errors.emailTaken') })
      } else {
        const mapped: Partial<Record<FormField, string>> = {}
        for (const item of failure.fieldErrors) {
          if (FORM_FIELDS.includes(item.field)) mapped[item.field as FormField] = item.message
        }
        setServerErrors(mapped)
        setError(failure)
      }
    } finally {
      setSaving(false)
    }
  }

  if (setupLink !== null) {
    return (
      <Modal title={t('staff.create.createdTitle')} onClose={onClose}>
        <p>{t('staff.create.created', { email: values.email.trim() })}</p>
        <SetupLinkPanel link={setupLink} onDone={onClose} />
      </Modal>
    )
  }

  const unmapped: readonly FieldError[] = error
    ? error.fieldErrors.filter((item) => !FORM_FIELDS.includes(item.field))
    : []
  const field = (name: FormField, label: string, input: (props: object) => React.ReactNode, hintId?: string) => {
    const message = errorFor(name)
    const errorId = `${fieldId(name)}-error`
    const describedBy = [hintId, message && errorId].filter(Boolean).join(' ') || undefined
    return (
      <div className="field">
        <label htmlFor={fieldId(name)}>{label}</label>
        {input({
          id: fieldId(name),
          'aria-invalid': message ? true : undefined,
          'aria-describedby': describedBy,
          'aria-required': true,
        })}
        {message && (
          <p id={errorId} className="field-error">
            {message}
          </p>
        )}
      </div>
    )
  }

  return (
    <Modal title={t('staff.create.title')} onClose={onClose}>
      <form noValidate onSubmit={(event) => void submit(event)}>
        {field('email', t('staff.form.email'), (props) => (
          <input
            {...props}
            type="email"
            autoComplete="off"
            value={values.email}
            onChange={(event) => setField('email', event.target.value)}
          />
        ))}
        {field('name', t('staff.form.name'), (props) => (
          <input
            {...props}
            type="text"
            autoComplete="off"
            value={values.name}
            onChange={(event) => setField('name', event.target.value)}
          />
        ))}
        {field('role', t('staff.form.role'), (props) => (
            <select
              {...props}
              value={values.role}
              onChange={(event) => setField('role', event.target.value as StaffRole | '')}
            >
              <option value="">{t('staff.form.rolePlaceholder')}</option>
              {STAFF_ROLES.map((role) => (
                <option key={role} value={role}>
                  {roleText(role)}
                </option>
              ))}
            </select>
        ))}
        {values.role !== '' && isPartnerRole(values.role) && (
          <StoreSelect
            id={fieldId('partnerId')}
            value={values.partnerId}
            onChange={(value) => setField('partnerId', value)}
            error={errorFor('partnerId')}
          />
        )}
        {values.role === 'partner' && <p className="hint">{t('staff.form.partnerNote')}</p>}
        {values.role !== '' && values.role !== 'partner' && (
          <p className="hint">{t('staff.form.twoFactorNote')}</p>
        )}
        {submitted && Object.keys(issues).length > 0 && (
          <p className="field-error" role="alert">
            {t('staff.form.fixErrors')}
          </p>
        )}
        {error && !(error.status === 409 && error.code === 'EMAIL_TAKEN') && (
          <ApiErrorMessage error={error} fieldErrors={unmapped} />
        )}
        <div className="button-row">
          <button type="submit" disabled={saving}>
            {saving ? t('staff.form.creating') : t('staff.form.create')}
          </button>
          <button type="button" className="secondary" onClick={onClose}>
            {t('staff.actions.cancel')}
          </button>
        </div>
      </form>
    </Modal>
  )
}

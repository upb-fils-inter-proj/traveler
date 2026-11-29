import { type FormEvent, useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import { type ApiError, toApiError } from '../api/client.ts'
import { REASON_MAX, REASON_MIN } from '../api/rewards.ts'
import Modal from '../staff/Modal.tsx'
import TextField from './TextField.tsx'

interface ReasonDialogProps {
  title: string
  text: string
  confirmLabel: string
  /** Sends the trimmed reason; rejects with an ApiError the dialog shows. */
  onSubmit: (reason: string) => Promise<void>
  onClose: () => void
}

/** Asks for a reason of at least 10 characters (after trimming) before a removal. */
export default function ReasonDialog({
  title,
  text,
  confirmLabel,
  onSubmit,
  onClose,
}: ReasonDialogProps) {
  const { t } = useTranslation()
  const idPrefix = useId()
  const textId = `${idPrefix}-text`
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)

  const length = reason.trim().length
  const tooShort = length < REASON_MIN
  const tooLong = length > REASON_MAX
  const message = reason !== '' && tooShort
    ? t('removal.errors.tooShort', { min: REASON_MIN })
    : tooLong
      ? t('removal.errors.tooLong', { max: REASON_MAX })
      : undefined
  const reasonErrors = error?.fieldErrors.filter((item) => item.field === 'reason') ?? []

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    if (tooShort || tooLong) return
    setBusy(true)
    setError(null)
    try {
      await onSubmit(reason.trim())
      onClose()
    } catch (caught) {
      setError(toApiError(caught))
      setBusy(false)
    }
  }

  return (
    <Modal title={title} role="alertdialog" describedBy={textId} onClose={onClose}>
      <p id={textId}>{text}</p>
      <form noValidate onSubmit={(event) => void submit(event)}>
        <TextField
          id={`${idPrefix}-reason`}
          label={t('removal.reason')}
          hint={t('removal.reasonHint', { min: REASON_MIN })}
          value={reason}
          onChange={setReason}
          error={message ?? reasonErrors[0]?.message}
          required
          multiline
          disabled={busy}
        />
        {error && (
          <ApiErrorMessage
            error={error}
            fieldErrors={error.fieldErrors.filter((item) => item.field !== 'reason')}
          />
        )}
        <div className="button-row">
          <button type="submit" className="danger" disabled={busy || tooShort || tooLong}>
            {confirmLabel}
          </button>
          <button type="button" className="secondary" onClick={onClose}>
            {t('staff.actions.cancel')}
          </button>
        </div>
      </form>
    </Modal>
  )
}

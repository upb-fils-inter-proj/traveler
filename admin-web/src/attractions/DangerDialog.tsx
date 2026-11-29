import { type FormEvent, lazy, Suspense, useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import type { Attraction } from '../api/attractions.ts'
import { type ApiError, toApiError } from '../api/client.ts'
import {
  DANGER_MESSAGE_MAX,
  DANGER_RADIUS_DEFAULT,
  DANGER_RADIUS_MAX,
  DANGER_RADIUS_MIN,
  type DangerInput,
} from '../api/danger.ts'
import TextField from '../admin/TextField.tsx'
import Modal from '../staff/Modal.tsx'

// Leaflet is only downloaded when a map is shown.
const LocationMap = lazy(() => import('./LocationMap.tsx'))

interface DangerDialogProps {
  attraction: Attraction
  /** Sends the flag; rejects with an ApiError the dialog shows. */
  onSubmit: (input: DangerInput) => Promise<void>
  onClose: () => void
}

/** Whole meters within the allowed range, or null. */
function parseRadius(text: string): number | null {
  if (!/^\d+$/.test(text.trim())) return null
  const radius = Number(text)
  return radius >= DANGER_RADIUS_MIN && radius <= DANGER_RADIUS_MAX ? radius : null
}

/** Warning text and radius of a danger flag, with the red circle previewed on the map. */
export default function DangerDialog({ attraction, onSubmit, onClose }: DangerDialogProps) {
  const { t, i18n } = useTranslation()
  const nameLanguage = i18n.resolvedLanguage === 'ro' ? 'ro' : 'en'
  const idPrefix = useId()
  const [message, setMessage] = useState(attraction.dangerMessage ?? '')
  const [radiusText, setRadiusText] = useState(String(attraction.dangerRadiusM || DANGER_RADIUS_DEFAULT))
  const [submitted, setSubmitted] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)

  const radius = parseRadius(radiusText)
  const trimmed = message.trim()
  const messageIssue =
    trimmed === ''
      ? t('danger.errors.messageRequired')
      : trimmed.length > DANGER_MESSAGE_MAX
        ? t('danger.errors.messageTooLong', { max: DANGER_MESSAGE_MAX })
        : undefined
  const radiusIssue =
    radius === null
      ? t('danger.errors.radiusInvalid', { min: DANGER_RADIUS_MIN, max: DANGER_RADIUS_MAX })
      : undefined
  const serverMessage = error?.fieldErrors.find((item) => item.field === 'dangerMessage')?.message
  const serverRadius = error?.fieldErrors.find((item) => item.field === 'dangerRadiusM')?.message
  const messageError = submitted && messageIssue ? messageIssue : serverMessage
  const radiusError =
    radiusIssue && (submitted || radiusText.trim() !== '') ? radiusIssue : serverRadius
  const radiusId = `${idPrefix}-radius`
  const radiusHintId = `${radiusId}-hint`
  const radiusErrorId = `${radiusId}-error`
  const radiusDescribedBy = [radiusHintId, radiusError && radiusErrorId].filter(Boolean).join(' ')
  const removed = error?.status === 409

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setSubmitted(true)
    if (messageIssue || radius === null) return
    setBusy(true)
    setError(null)
    try {
      await onSubmit({ dangerFlag: true, dangerMessage: trimmed, dangerRadiusM: radius })
      onClose()
    } catch (caught) {
      setError(toApiError(caught))
      setBusy(false)
    }
  }

  return (
    <Modal
      title={t('danger.dialogTitle', { name: attraction.translations[nameLanguage].name })}
      describedBy={`${idPrefix}-intro`}
      onClose={onClose}
    >
      <p id={`${idPrefix}-intro`}>{t('danger.dialogIntro')}</p>
      <form noValidate onSubmit={(event) => void submit(event)}>
        <TextField
          id={`${idPrefix}-message`}
          label={t('danger.message')}
          hint={t('danger.messageHint', { max: DANGER_MESSAGE_MAX })}
          value={message}
          onChange={setMessage}
          error={messageError}
          required
          multiline
          disabled={busy}
        />
        <div className="field">
          <label htmlFor={radiusId}>{t('danger.radius')}</label>
          <p id={radiusHintId} className="hint">
            {t('danger.radiusHint', { min: DANGER_RADIUS_MIN, max: DANGER_RADIUS_MAX })}
          </p>
          <div className="radius-inputs">
            <input
              id={radiusId}
              type="number"
              min={DANGER_RADIUS_MIN}
              max={DANGER_RADIUS_MAX}
              step={1}
              inputMode="numeric"
              value={radiusText}
              disabled={busy}
              aria-required="true"
              aria-invalid={radiusError ? true : undefined}
              aria-describedby={radiusDescribedBy}
              onChange={(event) => setRadiusText(event.target.value)}
            />
            <input
              type="range"
              min={DANGER_RADIUS_MIN}
              max={DANGER_RADIUS_MAX}
              step={10}
              value={radius ?? DANGER_RADIUS_DEFAULT}
              disabled={busy}
              aria-label={t('danger.radiusSlider')}
              onChange={(event) => setRadiusText(event.target.value)}
            />
          </div>
          {radiusError && (
            <p id={radiusErrorId} className="field-error">
              {radiusError}
            </p>
          )}
        </div>
        <p className="hint">{t('danger.preview')}</p>
        <Suspense fallback={<p role="status">{t('danger.mapLoading')}</p>}>
          <LocationMap
            className="location-map location-map-preview"
            position={attraction.location}
            onChange={() => undefined}
            disabled
            dangerRadiusM={radius}
          />
        </Suspense>
        {error &&
          (removed ? (
            <div className="error-box" role="alert">
              <p>{t('danger.errors.removed')}</p>
            </div>
          ) : (
            <ApiErrorMessage
              error={error}
              fieldErrors={error.fieldErrors.filter(
                (item) => item.field !== 'dangerMessage' && item.field !== 'dangerRadiusM',
              )}
            />
          ))}
        <div className="button-row">
          <button type="submit" className="danger" disabled={busy}>
            {busy ? t('danger.saving') : t('danger.submit')}
          </button>
          <button type="button" className="secondary" onClick={onClose}>
            {t('danger.cancel')}
          </button>
        </div>
      </form>
    </Modal>
  )
}

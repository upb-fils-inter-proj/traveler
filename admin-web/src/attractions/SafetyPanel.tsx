import { useState } from 'react'
import FeatureNotice from '../features/FeatureNotice.tsx'
import { useFeature } from '../features/useFeature.ts'
import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import type { Attraction } from '../api/attractions.ts'
import { type ApiError, toApiError } from '../api/client.ts'
import { type DangerInput, type DangerPropagation, setAttractionDanger } from '../api/danger.ts'
import { useApiClient } from '../api/hooks.ts'
import ConfirmPanel from './ConfirmPanel.tsx'
import DangerDialog from './DangerDialog.tsx'

interface SafetyPanelProps {
  attraction: Attraction
  /** Receives the attraction as the server returns it after a change. */
  onChange: (attraction: Attraction) => void
}

interface Outcome {
  flagged: boolean
  propagation: DangerPropagation
}

/** Danger flag of an attraction: current state, flagging with a warning, removing the flag. */
export default function SafetyPanel({ attraction, onChange }: SafetyPanelProps) {
  const { t } = useTranslation()
  const api = useApiClient()
  const [dialogOpen, setDialogOpen] = useState(false)
  const [confirmRemove, setConfirmRemove] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<ApiError | null>(null)
  const [outcome, setOutcome] = useState<Outcome | null>(null)

  const removed = attraction.status === 'removed'
  const danger = useFeature('danger')

  const send = async (input: DangerInput) => {
    const result = await setAttractionDanger(api, attraction.id, input)
    onChange(result.attraction)
    setOutcome({ flagged: input.dangerFlag, propagation: result.propagation })
  }

  const removeFlag = async () => {
    setBusy(true)
    setError(null)
    try {
      await send({ dangerFlag: false })
      setConfirmRemove(false)
    } catch (caught) {
      setError(toApiError(caught))
    } finally {
      setBusy(false)
    }
  }

  let resultText: string | null = null
  if (outcome) {
    const { flagged, propagation } = outcome
    if (propagation.status === 'pending') {
      resultText = t(flagged ? 'danger.result.pending' : 'danger.result.removedPending')
    } else if (!flagged) {
      resultText = t('danger.result.removed')
    } else if (propagation.affectedTourists === null) {
      resultText = t('danger.result.immediateNoCount')
    } else {
      resultText = t('danger.result.immediate', { count: propagation.affectedTourists })
    }
  }

  return (
    <section className="action-group safety-panel">
      <h3>{t('danger.title')}</h3>
      {attraction.dangerFlag ? (
        <>
          <p>{t('danger.stateDangerous')}</p>
          <p>{t('danger.stateMessage', { message: attraction.dangerMessage ?? '' })}</p>
          <p>{t('danger.stateRadius', { radius: attraction.dangerRadiusM })}</p>
        </>
      ) : (
        <p>{t('danger.stateSafe')}</p>
      )}
      <div role="status" aria-live="polite">
        {resultText && <p className="success">{resultText}</p>}
      </div>
      {error && <ApiErrorMessage error={error} />}
      <FeatureNotice message={danger.message} />
      {!removed && !confirmRemove && (
        <div className="button-row">
          <button
            type="button"
            className="danger"
            disabled={busy || !danger.enabled}
            onClick={() => setDialogOpen(true)}
          >
            {attraction.dangerFlag ? t('danger.edit') : t('danger.flag')}
          </button>
          {attraction.dangerFlag && (
            <button
              type="button"
              className="secondary"
              disabled={busy || !danger.enabled}
              onClick={() => {
                setError(null)
                setConfirmRemove(true)
              }}
            >
              {t('danger.remove')}
            </button>
          )}
        </div>
      )}
      {confirmRemove && (
        <ConfirmPanel
          title={t('danger.removeConfirmTitle')}
          text={t('danger.removeConfirmText')}
          confirmLabel={t('danger.removeConfirm')}
          busy={busy}
          onConfirm={() => void removeFlag()}
          onCancel={() => setConfirmRemove(false)}
        />
      )}
      {dialogOpen && (
        <DangerDialog
          attraction={attraction}
          onSubmit={async (input) => {
            setOutcome(null)
            await send(input)
          }}
          onClose={() => setDialogOpen(false)}
        />
      )}
    </section>
  )
}

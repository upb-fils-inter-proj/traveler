import { type FormEvent, lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react'
import { useFeature } from '../features/useFeature.ts'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { ApiError, toApiError } from '../api/client.ts'
import { useApiClient } from '../api/hooks.ts'
import { redeemVoucher, type RedeemedVoucher, VOUCHER_PREFIX } from '../api/myStore.ts'
import { PARTNER_PATH } from '../sections.ts'
import type { CameraProblem } from './QrScanner.tsx'
import './scan.css'

// The camera code (and jsQR behind it) is only downloaded when this page opens.
const QrScanner = lazy(() => import('./QrScanner.tsx'))

/** The answer is due within 2 s: after that the screen says it is still working. */
const SLOW_AFTER_MS = 2_000
/** After this long the check is given up and the partner can try again. */
const TIMEOUT_MS = 10_000
/** The same code seen again within this time is ignored (the voucher is still in front of the camera). */
const SAME_CODE_PAUSE_MS = 3_000

type Outcome =
  | { kind: 'accepted'; voucher: RedeemedVoucher }
  | { kind: 'used'; usedAt: string | null }
  | { kind: 'expired'; expiresAt: string | null }
  | { kind: 'wrongStore' }
  | { kind: 'invalid' }
  | { kind: 'noStore' }
  | { kind: 'unavailable'; timedOut: boolean }
  | { kind: 'failed'; status: number }

type Phase =
  | { name: 'scanning' }
  | { name: 'checking'; code: string; key: string }
  | { name: 'done'; code: string; key: string; outcome: Outcome }

function dateOf(value: unknown): string | null {
  return typeof value === 'string' && !Number.isNaN(new Date(value).getTime()) ? value : null
}

function outcomeOf(error: ApiError): Outcome {
  if (error.status === 409) {
    switch (error.code) {
      case 'VOUCHER_USED':
        return { kind: 'used', usedAt: dateOf(error.properties.usedAt) }
      case 'VOUCHER_EXPIRED':
        return { kind: 'expired', expiresAt: dateOf(error.properties.expiresAt) }
      case 'WRONG_STORE':
        return { kind: 'wrongStore' }
      case 'INVALID_VOUCHER':
        return { kind: 'invalid' }
    }
  }
  if (error.status === 403 && error.code === 'NO_STORE') return { kind: 'noStore' }
  if (error.status === 0 || error.status >= 500) return { kind: 'unavailable', timedOut: false }
  return { kind: 'failed', status: error.status }
}

const TONES: Record<Outcome['kind'], 'good' | 'bad' | 'neutral'> = {
  accepted: 'good',
  used: 'bad',
  expired: 'bad',
  wrongStore: 'bad',
  invalid: 'neutral',
  noStore: 'neutral',
  unavailable: 'neutral',
  failed: 'neutral',
}

/** The full-screen answer for one voucher, announced to screen readers as it appears. */
function ResultScreen({
  outcome,
  onNext,
  onRetry,
}: {
  outcome: Outcome
  onNext: () => void
  onRetry: () => void
}) {
  const { t, i18n } = useTranslation()
  const nextRef = useRef<HTMLButtonElement>(null)
  const formatter = (options: Intl.DateTimeFormatOptions) => (value: string) =>
    new Intl.DateTimeFormat(i18n.resolvedLanguage, options).format(new Date(value))
  const dateTime = formatter({ dateStyle: 'medium', timeStyle: 'short' })
  const date = formatter({ dateStyle: 'long' })

  useEffect(() => nextRef.current?.focus(), [])

  let headline: string
  let details: string[] = []
  switch (outcome.kind) {
    case 'accepted':
      headline = t('scan.result.accepted')
      details = [
        outcome.voucher.rewardTitle,
        t('scan.result.points', { points: outcome.voucher.pointsSpent }),
      ]
      break
    case 'used':
      headline = t('scan.result.used')
      details = [outcome.usedAt ? t('scan.result.usedAt', { time: dateTime(outcome.usedAt) }) : t('scan.result.usedNoTime')]
      break
    case 'expired':
      headline = t('scan.result.expired')
      details = [
        outcome.expiresAt ? t('scan.result.expiredOn', { date: date(outcome.expiresAt) }) : t('scan.result.expiredNoDate'),
      ]
      break
    case 'wrongStore':
      headline = t('scan.result.wrongStore')
      details = [t('scan.result.wrongStoreText')]
      break
    case 'invalid':
      headline = t('scan.result.invalid')
      details = [t('scan.result.invalidText')]
      break
    case 'noStore':
      headline = t('scan.result.noStore')
      details = [t('scan.result.noStoreText')]
      break
    case 'unavailable':
      headline = t('scan.result.unavailable')
      details = [t(outcome.timedOut ? 'scan.result.timedOutText' : 'scan.result.unavailableText')]
      break
    case 'failed':
      headline = t('scan.result.failed')
      details = [t('scan.result.failedText', { status: outcome.status })]
      break
  }
  const retryable = outcome.kind === 'unavailable' || outcome.kind === 'failed'
  const symbol = TONES[outcome.kind] === 'good' ? '✓' : TONES[outcome.kind] === 'bad' ? '✕' : '!'

  return (
    <div className={`scan-result scan-result-${TONES[outcome.kind]}`} role="alert" aria-live="assertive" aria-atomic="true">
      <p className="scan-result-symbol" aria-hidden="true">
        {symbol}
      </p>
      <h2 className="scan-result-title">{headline}</h2>
      {details.map((line) => (
        <p key={line} className="scan-result-detail">
          {line}
        </p>
      ))}
      <div className="scan-result-actions">
        {retryable && (
          <button type="button" className="scan-big-button" onClick={onRetry}>
            {t('scan.retry')}
          </button>
        )}
        <button
          ref={nextRef}
          type="button"
          className={retryable ? 'scan-big-button scan-big-secondary' : 'scan-big-button'}
          onClick={onNext}
        >
          {t('scan.next')}
        </button>
      </div>
    </div>
  )
}

/** Full-screen voucher scanner for partners: camera, manual entry and the answer for each code. */
export default function ScanVoucherPage() {
  const { t } = useTranslation()
  const api = useApiClient()
  const scanner = useFeature('scanner')
  const [phase, setPhase] = useState<Phase>({ name: 'scanning' })
  const [camera, setCamera] = useState<'starting' | 'running' | CameraProblem>('starting')
  const [slow, setSlow] = useState(false)
  const [manual, setManual] = useState('')
  const lastSeen = useRef<{ code: string; at: number } | null>(null)
  const running = useRef<AbortController | null>(null)

  const check = useCallback(
    async (code: string, key: string) => {
      running.current?.abort()
      const controller = new AbortController()
      running.current = controller
      let timedOut = false
      const timer = setTimeout(() => {
        timedOut = true
        controller.abort()
      }, TIMEOUT_MS)
      setSlow(false)
      setPhase({ name: 'checking', code, key })
      let outcome: Outcome
      try {
        outcome = { kind: 'accepted', voucher: await redeemVoucher(api, code, key, controller.signal) }
      } catch (error) {
        if (controller.signal.aborted && !timedOut) return
        outcome = timedOut ? { kind: 'unavailable', timedOut: true } : outcomeOf(toApiError(error))
      } finally {
        clearTimeout(timer)
      }
      if (running.current !== controller) return
      lastSeen.current = { code, at: Date.now() }
      setPhase({ name: 'done', code, key, outcome })
    },
    [api],
  )

  /** Only Traveler vouchers are sent to the server. */
  const submit = useCallback(
    (raw: string) => {
      const code = raw.trim()
      if (!code.startsWith(VOUCHER_PREFIX)) {
        lastSeen.current = { code, at: Date.now() }
        setPhase({ name: 'done', code, key: '', outcome: { kind: 'invalid' } })
        return
      }
      void check(code, crypto.randomUUID())
    },
    [check],
  )

  const onDecode = useCallback(
    (text: string) => {
      const code = text.trim()
      const seen = lastSeen.current
      if (seen && seen.code === code && Date.now() - seen.at < SAME_CODE_PAUSE_MS) return
      lastSeen.current = { code, at: Date.now() }
      submit(code)
    },
    [submit],
  )

  const onProblem = useCallback((problem: CameraProblem) => setCamera(problem), [])
  const onReady = useCallback(() => setCamera('running'), [])

  useEffect(() => {
    if (phase.name !== 'checking') return
    const timer = setTimeout(() => setSlow(true), SLOW_AFTER_MS)
    return () => clearTimeout(timer)
  }, [phase])

  useEffect(() => () => running.current?.abort(), [])

  function scanNext() {
    running.current?.abort()
    running.current = null
    lastSeen.current = phase.name === 'done' ? { code: phase.code, at: Date.now() } : null
    setManual('')
    setPhase({ name: 'scanning' })
  }

  function onManualSubmit(event: FormEvent) {
    event.preventDefault()
    if (manual.trim() !== '' && scanner.enabled) submit(manual)
  }

  const cameraProblem = camera !== 'starting' && camera !== 'running' ? camera : null

  return (
    <div className="scan-page" role="region" aria-label={t('scan.title')}>
      <div className="scan-top">
        <h2>{t('scan.title')}</h2>
        <Link to={PARTNER_PATH} className="scan-close">
          {t('scan.close')}
        </Link>
      </div>

      {!scanner.enabled && (
        <div className="scan-problem" role="alert">
          <p>{scanner.message}</p>
        </div>
      )}

      {!cameraProblem && (
        <div className="scan-camera">
          <Suspense fallback={null}>
            <QrScanner
              onDecode={onDecode}
              onProblem={onProblem}
              onReady={onReady}
              paused={phase.name !== 'scanning' || !scanner.enabled}
              label={t('scan.cameraLabel')}
            />
          </Suspense>
          <p className="scan-frame-hint" role="status">
            {camera === 'starting' ? t('scan.starting') : t('scan.hint')}
          </p>
        </div>
      )}
      {cameraProblem && (
        <div className="scan-problem" role="alert">
          <p>{t(`scan.camera.${cameraProblem}`)}</p>
          {cameraProblem === 'denied' && <p>{t('scan.camera.allowHow')}</p>}
        </div>
      )}

      <form className="scan-manual" onSubmit={onManualSubmit}>
        <label htmlFor="scan-code">{t('scan.manualLabel')}</label>
        <p className="hint" id="scan-code-hint">
          {t('scan.manualHint', { prefix: VOUCHER_PREFIX })}
        </p>
        <div className="scan-manual-row">
          <input
            id="scan-code"
            type="text"
            value={manual}
            autoComplete="off"
            autoCapitalize="off"
            spellCheck={false}
            aria-describedby="scan-code-hint"
            onChange={(event) => setManual(event.target.value)}
          />
          <button type="submit" className="scan-big-button" disabled={manual.trim() === '' || phase.name !== 'scanning' || !scanner.enabled}>
            {t('scan.manualSubmit')}
          </button>
        </div>
      </form>

      {phase.name === 'checking' && (
        <div className="scan-checking" role="status">
          <p className="scan-checking-title">{t('scan.checking')}</p>
          {slow && <p>{t('scan.slow')}</p>}
        </div>
      )}
      {phase.name === 'done' && (
        <ResultScreen outcome={phase.outcome} onNext={scanNext} onRetry={() => void check(phase.code, phase.key)} />
      )}
    </div>
  )
}

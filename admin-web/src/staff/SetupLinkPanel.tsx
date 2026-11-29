import { useEffect, useId, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'

interface SetupLinkPanelProps {
  link: string
  onDone: () => void
}

/**
 * Shows a setup link. The link only lives in this component's props: closing
 * the dialog drops it and nothing stores it, so it cannot be shown again.
 */
export default function SetupLinkPanel({ link, onDone }: SetupLinkPanelProps) {
  const { t } = useTranslation()
  const linkId = useId()
  const warningRef = useRef<HTMLDivElement>(null)
  const [copy, setCopy] = useState<'idle' | 'copied' | 'failed'>('idle')

  useEffect(() => {
    warningRef.current?.focus()
  }, [])

  const copyLink = async () => {
    try {
      await navigator.clipboard.writeText(link)
      setCopy('copied')
    } catch {
      setCopy('failed')
    }
  }

  return (
    <div>
      <div className="notice" ref={warningRef} tabIndex={-1}>
        <p className="notice-title">{t('staff.setupLink.warningTitle')}</p>
        <p>{t('staff.setupLink.warning')}</p>
      </div>
      <div className="field">
        <label htmlFor={linkId}>{t('staff.setupLink.label')}</label>
        <input
          id={linkId}
          type="text"
          className="link-box"
          readOnly
          value={link}
          onFocus={(event) => event.currentTarget.select()}
        />
      </div>
      <div className="button-row">
        <button type="button" onClick={() => void copyLink()}>
          {t('staff.setupLink.copy')}
        </button>
        <button type="button" className="secondary" onClick={onDone}>
          {t('staff.setupLink.close')}
        </button>
      </div>
      {copy === 'copied' && <p role="status">{t('staff.setupLink.copied')}</p>}
      {copy === 'failed' && (
        <p role="alert" className="error">
          {t('staff.setupLink.copyFailed')}
        </p>
      )}
    </div>
  )
}

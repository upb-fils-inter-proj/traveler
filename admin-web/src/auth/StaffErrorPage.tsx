import { useTranslation } from 'react-i18next'
import ApiErrorMessage from '../api/ApiErrorMessage.tsx'
import type { ApiError } from '../api/client.ts'
import LanguageSwitcher from '../i18n/LanguageSwitcher.tsx'
import { useSignOut } from './useSignOut.ts'

/** Full-page error when the access check itself failed (network, server). */
export default function StaffErrorPage({ error, onRetry }: { error: ApiError; onRetry: () => void }) {
  const { t } = useTranslation()
  const signOut = useSignOut()

  return (
    <main className="screen">
      <LanguageSwitcher />
      <h1>{t('staffAccess.errorTitle')}</h1>
      <ApiErrorMessage error={error} onRetry={onRetry} />
      <button type="button" className="secondary" onClick={signOut}>
        {t('user.signOut')}
      </button>
    </main>
  )
}

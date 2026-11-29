import { useTranslation } from 'react-i18next'
import { useAuth } from 'react-oidc-context'
import LanguageSwitcher from '../i18n/LanguageSwitcher.tsx'
import { displayName } from './displayName.ts'
import { useSignOut } from './useSignOut.ts'

/** Full-page answer for a signed-in user who is not active Traveler staff. */
export default function NoStaffAccessPage() {
  const { t } = useTranslation()
  const auth = useAuth()
  const signOut = useSignOut()
  const email = auth.user?.profile.email
  const who = typeof email === 'string' && email.trim() !== '' ? email : displayName(auth.user)

  return (
    <main className="screen">
      <LanguageSwitcher />
      <h1>{t('staffAccess.deniedTitle')}</h1>
      <div className="notice" role="alert">
        <p>{t('staffAccess.denied')}</p>
        <p>{t('staffAccess.grantHint')}</p>
      </div>
      {who !== '' && <p>{t('user.signedInAs', { name: who })}</p>}
      <button type="button" onClick={signOut}>
        {t('user.signOut')}
      </button>
    </main>
  )
}

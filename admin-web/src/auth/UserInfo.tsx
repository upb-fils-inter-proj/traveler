import { useTranslation } from 'react-i18next'
import { useAuth } from 'react-oidc-context'
import { displayName } from './displayName.ts'
import { useSignOut } from './useSignOut.ts'

export default function UserInfo() {
  const { t } = useTranslation()
  const auth = useAuth()
  const signOut = useSignOut()

  return (
    <div className="user-info">
      <span>{t('user.signedInAs', { name: displayName(auth.user) })}</span>
      <button type="button" onClick={signOut}>
        {t('user.signOut')}
      </button>
    </div>
  )
}

import { useAuth } from 'react-oidc-context'

/** Signs the user out of the app and of authentik. */
export function useSignOut(): () => void {
  const auth = useAuth()
  return () => {
    // The library removes the user before it redirects, so even if the
    // redirect fails the user is signed out here and lands on the login screen.
    void auth.signoutRedirect()
  }
}

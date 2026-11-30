package ro.upb.traveler.auth

import ro.upb.traveler.api.SessionDto
import ro.upb.traveler.api.SessionResult
import ro.upb.traveler.api.SessionStatus

/** The reason shown on the login screen. Each one has a Romanian and an English text. */
enum class AuthError {
    /** The user closed the browser or said no. */
    Cancelled,
    NoInternet,
    ProviderUnavailable,
    AccountDeactivated,

    /** The stored session was refused and the user has to sign in again. */
    SessionExpired,
    Unknown,
}

/** What the app shows. */
sealed interface AuthState {
    /** The app has just started and looks for a stored session. */
    data object Restoring : AuthState

    /** The login screen, with the reason of the last failure if there is one. */
    data class SignedOut(val error: AuthError? = null) : AuthState

    /** The login screen with a progress indicator. */
    data object SigningIn : AuthState

    /** `DELETE /me` succeeded and the local data is wiped: the final screen shows [scheduledFor] (an ISO 8601 instant). */
    data class AccountDeleted(val scheduledFor: String) : AuthState

    /** The session is started on the backend. [signingOut] is true while the logout runs. */
    data class SignedIn(val session: SessionDto, val signingOut: Boolean = false) : AuthState
}

/** Where a started session leads. */
sealed interface SessionRoute {
    /** The map, the start screen of the app. */
    data object Map : SessionRoute

    /** The profile form of US-02.4. */
    data object CompleteProfile : SessionRoute

    data class Login(val error: AuthError) : SessionRoute
}

/** Session routing: a deactivated account goes to the login, a missing profile to the profile form, the rest to the map. */
fun routeFor(result: SessionResult): SessionRoute =
    when (result) {
        SessionResult.Deactivated -> SessionRoute.Login(AuthError.AccountDeactivated)
        is SessionResult.Started -> routeFor(result.session)
    }

fun routeFor(session: SessionDto): SessionRoute =
    when {
        session.status == SessionStatus.Deactivated -> SessionRoute.Login(AuthError.AccountDeactivated)
        !session.profileComplete -> SessionRoute.CompleteProfile
        else -> SessionRoute.Map
    }

/** The option "cancel the deletion of my account" on the login screen. */
enum class CancelDeletionOffer {
    /** Hidden: the account was not deactivated, or the backend has no cancellation. */
    None,
    Available,
    Working,

    /** The call failed because of the network: the option stays and can be tried again. */
    NoInternet,

    /** The deletion was cancelled: the user signs in again. */
    Done,
}

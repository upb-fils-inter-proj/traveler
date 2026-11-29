package ro.upb.traveler.auth

import ro.upb.traveler.api.SessionDto
import ro.upb.traveler.api.SessionResult
import ro.upb.traveler.api.SessionStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class AuthStateTest {
    private fun route(status: SessionStatus, profileComplete: Boolean) =
        routeFor(SessionResult.Started(SessionDto("u1", status, profileComplete)))

    @Test
    fun pendingProfileGoesToTheProfileForm() =
        assertEquals(SessionRoute.CompleteProfile, route(SessionStatus.ProfilePending, profileComplete = false))

    @Test
    fun activeWithCompleteProfileGoesToTheMap() =
        assertEquals(SessionRoute.Map, route(SessionStatus.Active, profileComplete = true))

    @Test
    fun activeWithoutProfileStillGoesToTheProfileForm() =
        assertEquals(SessionRoute.CompleteProfile, route(SessionStatus.Active, profileComplete = false))

    @Test
    fun deactivatedStatusGoesToTheLogin() {
        assertEquals(SessionRoute.Login(AuthError.AccountDeactivated), route(SessionStatus.Deactivated, profileComplete = true))
    }

    @Test
    fun forbiddenAnswerGoesToTheLoginWithTheDeactivatedMessage() {
        assertEquals(SessionRoute.Login(AuthError.AccountDeactivated), routeFor(SessionResult.Deactivated))
    }
}

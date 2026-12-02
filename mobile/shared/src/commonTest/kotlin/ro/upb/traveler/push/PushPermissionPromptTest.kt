package ro.upb.traveler.push

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class RecordingPermission(initial: NotificationPermission) : PushPermission {
    override val state: StateFlow<NotificationPermission> = MutableStateFlow(initial)
    var requests = 0

    override fun request() {
        requests++
    }
}

class PushPermissionPromptTest {
    @Test
    fun theExplanationIsNotShownBeforeARouteIsStarted() {
        val prompt = PushPermissionPrompt(RecordingPermission(NotificationPermission.NotAsked))
        assertFalse(prompt.visible.value)
    }

    @Test
    fun startingARouteShowsTheExplanationAndAllowAsksTheSystem() {
        val permission = RecordingPermission(NotificationPermission.NotAsked)
        val prompt = PushPermissionPrompt(permission)
        prompt.onRouteStarted()
        assertTrue(prompt.visible.value)
        assertEquals(0, permission.requests)
        prompt.allow()
        assertFalse(prompt.visible.value)
        assertEquals(1, permission.requests)
    }

    @Test
    fun notNowKeepsTheExplanationAwayAndNeverAsksTheSystem() {
        val permission = RecordingPermission(NotificationPermission.NotAsked)
        val prompt = PushPermissionPrompt(permission)
        prompt.onRouteStarted()
        prompt.notNow()
        prompt.onRouteStarted()
        assertFalse(prompt.visible.value)
        assertEquals(0, permission.requests)
    }

    @Test
    fun aGrantedOrRefusedPermissionIsNotAskedAgain() {
        for (state in listOf(NotificationPermission.Granted, NotificationPermission.Denied)) {
            val prompt = PushPermissionPrompt(RecordingPermission(state))
            prompt.onRouteStarted()
            assertFalse(prompt.visible.value)
        }
    }

    @Test
    fun aPlatformWithoutThePermissionNeverAsks() {
        val prompt = PushPermissionPrompt(GrantedPushPermission)
        prompt.onRouteStarted()
        assertFalse(prompt.visible.value)
    }
}

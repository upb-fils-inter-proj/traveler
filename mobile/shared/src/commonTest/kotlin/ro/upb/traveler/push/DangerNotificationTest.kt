package ro.upb.traveler.push

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DangerNotificationTest {
    private val danger = mapOf("type" to "danger", "attractionId" to "a")

    @Test
    fun aDataOnlyDangerMessageInTheBackgroundGetsANotification() {
        assertTrue(needsOwnNotification(danger, hasSystemNotification = false, appInForeground = false))
    }

    @Test
    fun aMessageWithASystemNotificationIsNotShownTwice() {
        assertFalse(needsOwnNotification(danger, hasSystemNotification = true, appInForeground = false))
    }

    @Test
    fun inTheForegroundTheRedWarningOfTheAppIsTheAlert() {
        assertFalse(needsOwnNotification(danger, hasSystemNotification = false, appInForeground = true))
    }

    @Test
    fun otherMessagesAreNotShown() {
        assertFalse(needsOwnNotification(mapOf("type" to "news"), hasSystemNotification = false, appInForeground = false))
        assertFalse(needsOwnNotification(emptyMap(), hasSystemNotification = false, appInForeground = false))
    }
}

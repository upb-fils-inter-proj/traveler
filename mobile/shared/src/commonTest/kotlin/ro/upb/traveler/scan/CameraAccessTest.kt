package ro.upb.traveler.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CameraAccessTest {
    @Test
    fun grantedWins() {
        assertEquals(CameraPermission.Granted, cameraPermissionOf(granted = true, asked = false))
        assertEquals(CameraPermission.Granted, cameraPermissionOf(granted = true, asked = true))
    }

    @Test
    fun notGrantedIsNotAskedUntilTheDialogWasShown() {
        assertEquals(CameraPermission.NotAsked, cameraPermissionOf(granted = false, asked = false))
        assertEquals(CameraPermission.Denied, cameraPermissionOf(granted = false, asked = true))
    }

    @Test
    fun theScreenAsksOnlyOncePerVisitAndOnlyWhenNotAsked() {
        assertTrue(shouldAskNow(CameraPermission.NotAsked, alreadyAsked = false))
        assertFalse(shouldAskNow(CameraPermission.NotAsked, alreadyAsked = true))
        assertFalse(shouldAskNow(CameraPermission.Denied, alreadyAsked = false))
        assertFalse(shouldAskNow(CameraPermission.Granted, alreadyAsked = false))
    }
}

@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.alerts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.AlertsDto
import ro.upb.traveler.api.AlertsResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PushMessageHandlerTest {
    private val backend = FakeAlertBackend()
    private val cursor = MemoryCursor()
    private var syncs = 0
    private var refreshes = 0
    private val center = AlertCenter(sync = { syncs++ }, refreshRoute = { refreshes++ })
    private val poller = AlertPoller(backend, cursor, "u1", center, MutableStateFlow("r1"))
    private val handler = PushMessageHandler(poller, center)

    private val danger = mapOf("type" to "danger", "attractionId" to "a")

    @Test
    fun aDangerMessageIsHandledLikeAPolledAlert() = runTest {
        backend.answer = { AlertsResponse.Alerts(AlertsDto(listOf(alert("a", points = 10)), "T1")) }
        assertTrue(handler.handle(danger))
        assertEquals(1, backend.sinceSeen.size)
        assertEquals(10, center.pending.value.single().pointsAwarded)
        // One sync and one route refresh, not two each.
        assertEquals(1, syncs)
        assertEquals(1, refreshes)
        assertEquals("T1", cursor.value)
    }

    @Test
    fun theTimerThatFollowsAPushDoesNotShowTheAlertAgain() = runTest {
        backend.answer = { AlertsResponse.Alerts(AlertsDto(listOf(alert("a")), "T1")) }
        handler.handle(danger)
        poller.pollOnce()
        assertEquals(1, center.pending.value.size)
        assertEquals(1, syncs)
    }

    @Test
    fun withoutARouteTheCatalogueIsStillSynced() = runTest {
        backend.answer = { AlertsResponse.NoRoute }
        assertTrue(handler.handle(danger))
        assertTrue(center.pending.value.isEmpty())
        assertEquals(1, syncs)
        assertEquals(1, refreshes)
    }

    @Test
    fun whenThePollFailsTheCatalogueIsStillSynced() = runTest {
        backend.answer = { error("offline") }
        assertTrue(handler.handle(danger))
        assertEquals(1, syncs)
    }

    @Test
    fun otherTypesAndBrokenMessagesAreIgnored() = runTest {
        assertFalse(handler.handle(mapOf("type" to "promo", "attractionId" to "a")))
        assertFalse(handler.handle(mapOf("type" to "danger")))
        assertFalse(handler.handle(mapOf("type" to "danger", "attractionId" to " ")))
        assertFalse(handler.handle(emptyMap()))
        assertEquals(0, backend.sinceSeen.size)
        assertEquals(0, syncs)
    }

    @Test
    fun theDispatcherPassesMessagesToTheAttachedHandlerOnly() = runTest {
        backend.answer = { AlertsResponse.Alerts(AlertsDto(listOf(alert("a")), "T1")) }
        assertFalse(PushDispatcher.dispatch(danger))
        PushDispatcher.attach(handler, backgroundScope)
        assertTrue(PushDispatcher.dispatch(danger))
        runCurrent()
        assertEquals(1, center.pending.value.size)
        PushDispatcher.detach(handler)
        assertFalse(PushDispatcher.dispatch(danger))
    }
}

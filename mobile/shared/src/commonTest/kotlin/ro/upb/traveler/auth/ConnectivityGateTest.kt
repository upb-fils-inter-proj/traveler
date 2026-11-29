@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.auth

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectivityGateTest {
    @Test
    fun offlineAnswersAtOnceAndNeverAsksTheProvider() = runTest {
        var asked = false
        val gate = ConnectivityGate({ false }, { asked = true; true })
        assertEquals(GateResult.NoInternet, gate.check())
        assertFalse(asked)
        assertEquals(0, currentTime)
    }

    @Test
    fun silentProviderIsUnavailableWithin2Seconds() = runTest {
        val gate = ConnectivityGate({ true }, { delay(60_000); true })
        assertEquals(GateResult.ProviderUnavailable, gate.check())
        assertTrue(currentTime < 2_000, "took $currentTime ms")
    }

    @Test
    fun failingProbeIsUnavailable() = runTest {
        assertEquals(GateResult.ProviderUnavailable, ConnectivityGate({ true }, { false }).check())
        assertEquals(GateResult.ProviderUnavailable, ConnectivityGate({ true }, { error("boom") }).check())
    }

    @Test
    fun answeringProviderOpensTheGate() = runTest {
        val gate = ConnectivityGate({ true }, { delay(300); true })
        assertEquals(GateResult.Open, gate.check())
        assertEquals(300, currentTime)
    }
}

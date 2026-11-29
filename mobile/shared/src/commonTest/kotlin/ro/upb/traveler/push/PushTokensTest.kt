@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.push

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.NetworkException
import kotlin.test.Test
import kotlin.test.assertEquals

private class FakeRegistrar(override val platform: String = "android", var token: String? = null) : PushRegistrar {
    var listener: ((String) -> Unit)? = null
    var stops = 0

    override fun start(onToken: (String) -> Unit) {
        listener = onToken
        token?.let(onToken)
    }

    override fun stop() {
        stops++
    }

    override suspend fun currentToken() = token
}

private class FakeTokenBackend : DeviceTokenBackend {
    val puts = mutableListOf<Pair<String, String>>()
    val deletes = mutableListOf<String>()
    var failing = false

    override suspend fun register(platform: String, token: String) {
        if (failing) throw NetworkException(Exception("offline"))
        puts += platform to token
    }

    override suspend fun unregister(token: String) {
        if (failing) throw NetworkException(Exception("offline"))
        deletes += token
    }
}

class PushTokensTest {
    private val backend = FakeTokenBackend()
    private val registrar = FakeRegistrar()

    @Test
    fun withoutAProviderNothingIsCalled() = runTest {
        val tokens = PushTokens(backend, NoPushRegistrar("android"), backgroundScope)
        tokens.start()
        runCurrent()
        tokens.sync()
        tokens.unregister()
        assertEquals(emptyList(), backend.puts)
        assertEquals(emptyList(), backend.deletes)
    }

    @Test
    fun theTokenIsPutWithThePlatformWhenOneIsAvailable() = runTest {
        registrar.token = "tok1"
        val tokens = PushTokens(backend, registrar, backgroundScope)
        tokens.start()
        runCurrent()
        // The listener and the check at the start both saw it: one call.
        assertEquals(listOf("android" to "tok1"), backend.puts)
    }

    @Test
    fun aTokenThatArrivesLaterAndARefreshedTokenArePut() = runTest {
        val ios = FakeRegistrar("ios")
        val t = PushTokens(backend, ios, backgroundScope)
        t.start()
        runCurrent()
        assertEquals(emptyList(), backend.puts)
        ios.listener!!("apns1")
        runCurrent()
        ios.listener!!("apns2")
        runCurrent()
        assertEquals(listOf("ios" to "apns1", "ios" to "apns2"), backend.puts)
    }

    @Test
    fun aFailedPutIsRepeatedAtTheNextSync() = runTest {
        registrar.token = "tok1"
        backend.failing = true
        val tokens = PushTokens(backend, registrar, backgroundScope)
        tokens.sync()
        assertEquals(emptyList(), backend.puts)
        backend.failing = false
        tokens.sync()
        tokens.sync()
        assertEquals(listOf("android" to "tok1"), backend.puts)
    }

    @Test
    fun signOutDeletesTheToken() = runTest {
        registrar.token = "tok1"
        val tokens = PushTokens(backend, registrar, backgroundScope)
        tokens.sync()
        tokens.unregister()
        assertEquals(listOf("tok1"), backend.deletes)
    }

    @Test
    fun signOutDeletesTheTokenOfTheProviderAfterARestart() = runTest {
        registrar.token = "tok9"
        PushTokens(backend, registrar, backgroundScope).unregister()
        assertEquals(listOf("tok9"), backend.deletes)
    }

    @Test
    fun aFailedDeleteDoesNotStopTheSignOut() = runTest {
        registrar.token = "tok1"
        backend.failing = true
        PushTokens(backend, registrar, backgroundScope).unregister()
        assertEquals(emptyList(), backend.deletes)
    }

    @Test
    fun stopStopsTheRegistrar() = runTest {
        PushTokens(backend, registrar, backgroundScope).stop()
        assertEquals(1, registrar.stops)
    }
}

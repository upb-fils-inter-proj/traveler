@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.profile

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ro.upb.traveler.api.ApiException
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.ProfileResult
import kotlin.test.Test
import kotlin.test.assertEquals

class ProfileTabModelTest {
    private val backend = FakeProfileBackend()

    private fun TestScope.model() = ProfileTabModel(backend, CoroutineScope(backgroundScope.coroutineContext))

    @Test
    fun startsLoadingThenShowsTheProfile() = runTest {
        val m = model()
        assertEquals(ProfileTabState.Loading, m.state.value)
        m.load()
        assertEquals(ProfileTabState.Loading, m.state.value)
        runCurrent()
        val loaded = m.state.value as ProfileTabState.Loaded
        assertEquals("Ana", loaded.profile.firstName)
        assertEquals("+40721234567", loaded.profile.phone)
        assertEquals(120, loaded.profile.pointsBalance)
    }

    @Test
    fun a404ShowsTheNotCompletedState() = runTest {
        val m = model()
        backend.loadAnswer = { ProfileResult.NotFound }
        m.load()
        runCurrent()
        assertEquals(ProfileTabState.NotFound, m.state.value)
    }

    @Test
    fun networkAndServerErrorsHaveTheirOwnStatesAndRetryWorks() = runTest {
        val m = model()
        backend.loadAnswer = { throw NetworkException(RuntimeException("offline")) }
        m.load()
        runCurrent()
        assertEquals(ProfileTabState.NoInternet, m.state.value)
        backend.loadAnswer = { throw ApiException(500) }
        m.load()
        runCurrent()
        assertEquals(ProfileTabState.Error, m.state.value)
        backend.loadAnswer = { ProfileResult.Found(FakeProfileBackend.PROFILE) }
        m.load()
        runCurrent()
        assertEquals(ProfileTabState.Loaded(FakeProfileBackend.PROFILE), m.state.value)
    }

    @Test
    fun aFailedRefreshKeepsTheDataShown() = runTest {
        val m = model()
        m.load()
        runCurrent()
        backend.loadAnswer = { throw NetworkException(RuntimeException("offline")) }
        m.load()
        runCurrent()
        assertEquals(ProfileTabState.Loaded(FakeProfileBackend.PROFILE), m.state.value)
    }

    @Test
    fun resetGoesBackToLoading() = runTest {
        val m = model()
        m.load()
        runCurrent()
        m.reset()
        assertEquals(ProfileTabState.Loading, m.state.value)
    }
}

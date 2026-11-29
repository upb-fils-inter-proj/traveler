@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import ro.upb.traveler.map.TileDownloadException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FirstRunCoordinatorTest {
    private fun TestScope.coordinator(
        sync: suspend () -> SyncResult,
        tiles: TilePrefetcher?,
    ) = FirstRunCoordinator(this, sync, tiles, budgetMs = 15_000, timeSource = testTimeSource)

    @Test
    fun startsIdleAndRunsFromZero() = runTest {
        val gate = CompletableDeferred<SyncResult>()
        val tiles = Channel<Float>()
        val first = coordinator({ gate.await() }, TilePrefetcher { tiles.receiveAsFlow() })
        assertEquals(FirstRunState.Idle, first.state.value)

        first.start()
        runCurrent()

        assertEquals(FirstRunState.Running(catalogue = 0f, tiles = 0f), first.state.value)
        gate.complete(SyncResult.NotModified)
        tiles.close()
        runCurrent()
    }

    @Test
    fun progressFollowsTheCatalogueAndTheTilesAndEndsDone() = runTest {
        val tiles = Channel<Float>(Channel.UNLIMITED)
        val sync = CompletableDeferred<SyncResult>()
        val c = coordinator({ sync.await() }, TilePrefetcher { tiles.receiveAsFlow() })

        c.start()
        runCurrent()
        tiles.send(0.5f)
        runCurrent()
        assertEquals(FirstRunState.Running(catalogue = 0f, tiles = 0.5f), c.state.value)
        assertEquals(0.35f, (c.state.value as FirstRunState.Running).progress, 0.001f)

        sync.complete(SyncResult.Updated(10))
        runCurrent()
        assertEquals(FirstRunState.Running(catalogue = 1f, tiles = 0.5f), c.state.value)
        assertEquals(0.65f, (c.state.value as FirstRunState.Running).progress, 0.001f)

        tiles.send(1f)
        tiles.close()
        runCurrent()
        assertEquals(FirstRunState.Done, c.state.value)
    }

    @Test
    fun progressNeverGoesBackwards() = runTest {
        val tiles = Channel<Float>(Channel.UNLIMITED)
        val c = coordinator({ SyncResult.Updated(1) }, TilePrefetcher { tiles.receiveAsFlow() })
        val seen = mutableListOf<Float>()

        c.start()
        for (p in listOf(0.2f, 0.6f, 0.4f, 0.9f)) {
            tiles.send(p)
            runCurrent()
            seen += (c.state.value as FirstRunState.Running).progress
        }

        assertEquals(seen.sorted(), seen)
        assertTrue(seen.first() > 0.3f)
        tiles.close()
        runCurrent()
    }

    @Test
    fun theCatalogueIsRequiredAndAFailureCanBeRetried() = runTest {
        var attempt = 0
        val c = coordinator(
            { if (attempt++ == 0) SyncResult.Failed(RuntimeException("offline")) else SyncResult.Updated(3) },
            TilePrefetcher { flow { emit(1f) } },
        )

        c.start()
        runCurrent()
        assertIs<FirstRunState.Failed>(c.state.value)

        c.start()
        runCurrent()
        assertEquals(FirstRunState.Done, c.state.value)
        assertEquals(2, attempt)
    }

    @Test
    fun failedTilesDoNotStopTheApp() = runTest {
        val c = coordinator({ SyncResult.Updated(3) }, TilePrefetcher { flow { throw TileDownloadException("no tiles") } })

        c.start()
        runCurrent()

        assertEquals(FirstRunState.Done, c.state.value)
    }

    @Test
    fun slowTilesAreWaitedForOnlyUntilTheBudgetIsUsedUp() = runTest {
        val c = coordinator({ SyncResult.Updated(3) }, TilePrefetcher { flow { delay(60_000); emit(1f) } })

        c.start()
        advanceTimeBy(14_000)
        assertIs<FirstRunState.Running>(c.state.value)
        advanceTimeBy(1_100)
        runCurrent()

        assertEquals(FirstRunState.Done, c.state.value)
        c.state.value.let { assertEquals(FirstRunState.Done, it) }
    }

    @Test
    fun withoutAMapEngineTheCatalogueAloneIsTheProgress() = runTest {
        val gate = CompletableDeferred<SyncResult>()
        val c = coordinator({ gate.await() }, tiles = null)

        c.start()
        runCurrent()
        assertEquals(0f, (c.state.value as FirstRunState.Running).progress)
        gate.complete(SyncResult.Updated(1))
        runCurrent()

        assertEquals(FirstRunState.Done, c.state.value)
    }

    @Test
    fun startingAgainWhileRunningDoesNotStartASecondSync() = runTest {
        var syncs = 0
        val gate = CompletableDeferred<SyncResult>()
        val c = coordinator({ syncs++; gate.await() }, tiles = null)

        c.start()
        runCurrent()
        c.start()
        runCurrent()

        assertEquals(1, syncs)
        gate.complete(SyncResult.NotModified)
        runCurrent()
    }
}

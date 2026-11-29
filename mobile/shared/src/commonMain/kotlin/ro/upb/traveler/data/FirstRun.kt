package ro.upb.traveler.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Downloads the map tiles of central Sinaia to the local cache of the map. Emits the progress from 0 to 1. */
fun interface TilePrefetcher {
    /** The flow ends when the tiles are stored. It throws when the download fails. */
    fun prefetch(): Flow<Float>
}

/** On the first start, the map and the attraction data must be there within 15 seconds on 4G (NFR-01.4). */
const val FIRST_RUN_BUDGET_MS = 15_000L

sealed interface FirstRunState {
    /** Nothing started: the first-run screen is not shown (the cache already has a catalogue, or it was not checked yet). */
    data object Idle : FirstRunState

    /**
     * The catalogue and the tiles are loading. [catalogue] and [tiles] go from 0 to 1. The catalogue is one
     * request, so it jumps from 0 to 1; the tiles report their progress.
     */
    data class Running(val catalogue: Float = 0f, val tiles: Float = 0f, val withTiles: Boolean = true) : FirstRunState {
        /** The value of the progress bar, from 0 to 1. The tiles are most of the download. */
        val progress: Float
            get() = if (withTiles) catalogue * CATALOGUE_WEIGHT + tiles * (1f - CATALOGUE_WEIGHT) else catalogue

        private companion object {
            const val CATALOGUE_WEIGHT = 0.3f
        }
    }

    /** The catalogue could not be loaded (no network, or the backend failed). The user can try again. */
    data class Failed(val cause: Exception) : FirstRunState

    /** The attraction data is stored and the map is ready (or the tiles take longer and go on in the background). */
    data object Done : FirstRunState
}

/**
 * The first-run flow: a progress screen while the catalogue syncs and the tiles of central Sinaia are
 * prefetched, both at the same time. The catalogue is required. The tiles are best effort: if they fail, or if
 * they are not done when the [budgetMs] of 15 s are used up, the app goes on, and the map loads the missing
 * tiles when it draws them (the download of the tiles goes on in the background).
 */
class FirstRunCoordinator(
    private val scope: CoroutineScope,
    private val sync: suspend () -> SyncResult,
    private val tiles: TilePrefetcher?,
    private val budgetMs: Long = FIRST_RUN_BUDGET_MS,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val mutableState = MutableStateFlow<FirstRunState>(FirstRunState.Idle)
    val state: StateFlow<FirstRunState> = mutableState.asStateFlow()
    private var job: Job? = null

    /** Starts the download. It does nothing while one is running or when it is done. Call it again to retry after a failure. */
    fun start() {
        if (job?.isActive == true || mutableState.value == FirstRunState.Done) return
        mutableState.value = FirstRunState.Running(withTiles = tiles != null)
        val started = timeSource.markNow()
        val tilesJob = tiles?.let { prefetcher -> scope.launch { runTiles(prefetcher) } }
        job = scope.launch {
            when (val result = sync()) {
                is SyncResult.Failed -> {
                    tilesJob?.cancel()
                    mutableState.value = FirstRunState.Failed(result.cause)
                    return@launch
                }
                else -> mutableState.update { (it as? FirstRunState.Running)?.copy(catalogue = 1f) ?: it }
            }
            if (tilesJob != null) {
                val left = (budgetMs.milliseconds - started.elapsedNow()).coerceAtLeast(0.milliseconds)
                withTimeoutOrNull(left) { tilesJob.join() }
            }
            mutableState.value = FirstRunState.Done
        }
    }

    private suspend fun runTiles(prefetcher: TilePrefetcher) {
        try {
            prefetcher.prefetch().collect { progress ->
                // The engine can find more resources while it downloads, so its own fraction may fall: the bar must not.
                mutableState.update { (it as? FirstRunState.Running)?.copy(tiles = maxOf(it.tiles, progress.coerceIn(0f, 1f))) ?: it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The tiles are optional: the map loads what it needs on its own. Count them as done.
        }
        mutableState.update { (it as? FirstRunState.Running)?.copy(tiles = 1f) ?: it }
    }

    companion object {
        /** True when the first-run screen is needed: the cache holds no catalogue of [userId] yet. */
        fun isNeeded(cache: AttractionCache, userId: String): Boolean = cache.catalogueState()?.userId != userId
    }
}

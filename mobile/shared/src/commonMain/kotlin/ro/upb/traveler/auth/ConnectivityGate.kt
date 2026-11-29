package ro.upb.traveler.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Answers whether the sign-in service responds, for example by reading its discovery document. */
fun interface ProviderProbe {
    suspend fun isReachable(): Boolean
}

/** Why the sign-in must not start, or [Open]. */
enum class GateResult { Open, NoInternet, ProviderUnavailable }

/**
 * The check before the browser opens. The user sees a message within 2 seconds and the provider page is not
 * opened when the phone is offline (answer at once) or the provider does not answer within [probeTimeoutMs].
 */
class ConnectivityGate(
    private val connectivity: ConnectivityMonitor,
    private val probe: ProviderProbe,
    private val probeTimeoutMs: Long = PROBE_TIMEOUT_MS,
) {
    suspend fun check(): GateResult {
        if (!connectivity.isOnline()) return GateResult.NoInternet
        val reachable = try {
            withTimeoutOrNull(probeTimeoutMs) { probe.isReachable() } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        return if (reachable) GateResult.Open else GateResult.ProviderUnavailable
    }

    companion object {
        /** The discovery document must answer within this time. Together with the checks it stays below 2 s. */
        const val PROBE_TIMEOUT_MS = 1_500L
    }
}

package ro.upb.traveler.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [LocationSource] on the LocationManager of Android. [DefaultLocationTracker] adds the GPS state on top of it.
 * The play-services-location library (FusedLocationProviderClient) is not used: it needs Google Play services, adds a
 * dependency to check and to lock, and the platform API is enough.
 *
 * What it asks for depends on the [AccuracyMode]:
 * - Android 12 and later with the system fused provider: one request with the quality `HIGH_ACCURACY` or
 *   `BALANCED_POWER_ACCURACY`. The system chooses GPS, Wi-Fi and cell by itself.
 * - Otherwise [AccuracyMode.High] listens to the GPS provider, and [AccuracyMode.Balanced] to the network provider
 *   (cell and Wi-Fi, a fraction of the power of the GPS). A provider that is off or missing is replaced by the other one.
 *
 * The permission dialog needs an activity: [attach] it in `onCreate`, before the activity is started, and
 * [detach] it in `onDestroy`. Call [refreshPermission] in `onResume`, because the user may have changed the
 * permission in the settings.
 */
class AndroidLocationTracker(private val context: Context) : LocationSource {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val mutablePermission = MutableStateFlow(if (hasPermission()) LocationPermission.Granted else LocationPermission.NotAsked)
    private var launcher: ActivityResultLauncher<Array<String>>? = null
    private var request: SamplingRequest? = null
    private var fixes: FixListener? = null
    private var registered = false

    override val permission: StateFlow<LocationPermission> = mutablePermission.asStateFlow()

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            fixes?.onFix(location.toUserLocation())
        }

        // A provider that the user switches on or off changes what can be listened to.
        override fun onProviderEnabled(provider: String) = reapply()

        override fun onProviderDisabled(provider: String) = reapply()

        @Deprecated("Not called since Android 10")
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    fun attach(activity: ComponentActivity) {
        launcher = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshPermission(askedNow = true)
        }
    }

    fun detach() {
        launcher?.unregister()
        launcher = null
    }

    fun refreshPermission(askedNow: Boolean = false) {
        mutablePermission.value = when {
            hasPermission() -> LocationPermission.Granted
            askedNow || mutablePermission.value == LocationPermission.Denied -> LocationPermission.Denied
            else -> LocationPermission.NotAsked
        }
    }

    override fun requestPermission() {
        val launcher = launcher
        if (launcher == null) {
            mutablePermission.value = LocationPermission.Denied
            return
        }
        launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    override fun openSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    override fun start(request: SamplingRequest, listener: FixListener) {
        this.request = request
        fixes = listener
        reapply()
    }

    override fun stop() {
        request = null
        fixes = null
        unregister()
    }

    private fun unregister() {
        if (registered) manager.removeUpdates(listener)
        registered = false
    }

    /** Registers for the current request, replacing an older registration. */
    @SuppressLint("MissingPermission") // The tracker starts the source only with the permission; SecurityException is caught as well.
    private fun reapply() {
        val request = request ?: return
        unregister()
        try {
            val provider = chooseProvider(request.mode) ?: return
            if (provider == LocationManager.FUSED_PROVIDER && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val quality = if (request.mode == AccuracyMode.High) LocationRequest.QUALITY_HIGH_ACCURACY else LocationRequest.QUALITY_BALANCED_POWER_ACCURACY
                val fused = LocationRequest.Builder(request.intervalMs)
                    .setQuality(quality)
                    .setMinUpdateDistanceMeters(request.distanceM)
                    .build()
                manager.requestLocationUpdates(provider, fused, ContextCompat.getMainExecutor(context), listener)
            } else {
                manager.requestLocationUpdates(provider, request.intervalMs, request.distanceM, listener, Looper.getMainLooper())
            }
            registered = true
            // A recent fix of the system shows the position at once, before the first update arrives.
            manager.getLastKnownLocation(provider)
                ?.takeIf { System.currentTimeMillis() - it.time <= RECENT_FIX_MS }
                ?.let { fixes?.onCachedFix(it.toUserLocation()) }
        } catch (_: SecurityException) {
            // The permission was taken away while the app runs: refreshPermission() sees it on the next resume.
        } catch (_: IllegalArgumentException) {
            // The device has no such provider.
        }
    }

    private fun chooseProvider(mode: AccuracyMode): String? {
        fun enabled(provider: String) = try {
            manager.isProviderEnabled(provider)
        } catch (_: IllegalArgumentException) {
            false
        }
        val fused = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && enabled(LocationManager.FUSED_PROVIDER)
        if (fused) return LocationManager.FUSED_PROVIDER
        val order = if (mode == AccuracyMode.High) {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        } else {
            listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        }
        return order.firstOrNull { enabled(it) }
    }

    private fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun Location.toUserLocation() = UserLocation(
        latitude = latitude,
        longitude = longitude,
        accuracyM = if (hasAccuracy()) accuracy else null,
        timeMillis = time,
    )

    private companion object {
        const val RECENT_FIX_MS = 60_000L
    }
}

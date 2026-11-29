package ro.upb.traveler.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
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
 * [LocationTracker] on the LocationManager of Android: the GPS and the network provider, a fix at most every
 * 5 s and only after 10 m of movement. The play-services-location library (FusedLocationProviderClient) is not
 * used: it needs Google Play services, adds a dependency to check and to lock, and the platform API is enough
 * for one position every few seconds. US-03 can switch to it if it needs better accuracy.
 *
 * The permission dialog needs an activity: [attach] it in `onCreate`, before the activity is started, and
 * [detach] it in `onDestroy`. Call [refreshPermission] in `onResume`, because the user may have changed the
 * permission in the settings.
 */
class AndroidLocationTracker(private val context: Context) : LocationTracker {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val mutablePermission = MutableStateFlow(if (hasPermission()) LocationPermission.Granted else LocationPermission.NotAsked)
    private val mutableLocation = MutableStateFlow<UserLocation?>(null)
    private var launcher: ActivityResultLauncher<Array<String>>? = null
    private var wanted = false
    private var listening = false

    override val permission: StateFlow<LocationPermission> = mutablePermission.asStateFlow()
    override val location: StateFlow<UserLocation?> = mutableLocation.asStateFlow()

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            mutableLocation.value = location.toUserLocation()
        }

        // The other callbacks are implemented because they are abstract before Android 11.
        override fun onProviderEnabled(provider: String) = Unit

        override fun onProviderDisabled(provider: String) = Unit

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
        if (wanted) updateListening()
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

    override fun start() {
        wanted = true
        updateListening()
    }

    override fun stop() {
        wanted = false
        updateListening()
    }

    private fun updateListening() {
        val shouldListen = wanted && hasPermission()
        if (shouldListen == listening) return
        if (shouldListen) startUpdates() else {
            manager.removeUpdates(listener)
            listening = false
        }
    }

    @SuppressLint("MissingPermission") // hasPermission() was checked by the caller; SecurityException is caught as well.
    private fun startUpdates() {
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (!manager.isProviderEnabled(provider)) continue
                manager.requestLocationUpdates(provider, LOCATION_INTERVAL_MS, LOCATION_MIN_DISTANCE_M, listener, Looper.getMainLooper())
                listening = true
                // A recent fix of the system shows the position at once, before the first update arrives.
                if (mutableLocation.value == null) {
                    manager.getLastKnownLocation(provider)
                        ?.takeIf { System.currentTimeMillis() - it.time <= RECENT_FIX_MS }
                        ?.let { mutableLocation.value = it.toUserLocation() }
                }
            } catch (_: SecurityException) {
                // The permission was taken away while the app runs: refreshPermission() sees it on the next resume.
            } catch (_: IllegalArgumentException) {
                // The device has no such provider.
            }
        }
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

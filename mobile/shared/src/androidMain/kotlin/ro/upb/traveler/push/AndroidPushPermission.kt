package ro.upb.traveler.push

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [PushPermission] on `POST_NOTIFICATIONS`, which exists from Android 13; before that notifications need no permission
 * and the state is always [NotificationPermission.Granted].
 *
 * The permission dialog needs an activity: [attach] it in `onCreate`, before the activity is started, and [detach] it in
 * `onDestroy`. Call [refresh] in `onResume`, because the user may have changed the permission in the settings. Whether the
 * dialog was shown is remembered, to tell "not asked yet" from "refused".
 */
class AndroidPushPermission(private val context: Context) : PushPermission {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(read())
    private var launcher: ActivityResultLauncher<String>? = null

    override val state: StateFlow<NotificationPermission> = mutableState.asStateFlow()

    fun attach(activity: ComponentActivity) {
        launcher = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            preferences.edit().putBoolean(ASKED, true).apply()
            refresh()
        }
    }

    fun detach() {
        launcher?.unregister()
        launcher = null
    }

    fun refresh() {
        mutableState.value = read()
    }

    override fun request() {
        if (mutableState.value == NotificationPermission.Granted) return
        launcher?.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun read(): NotificationPermission = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> NotificationPermission.Granted
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED ->
            NotificationPermission.Granted
        preferences.getBoolean(ASKED, false) -> NotificationPermission.Denied
        else -> NotificationPermission.NotAsked
    }

    private companion object {
        const val PREFERENCES = "push_permission"
        const val ASKED = "asked"
    }
}

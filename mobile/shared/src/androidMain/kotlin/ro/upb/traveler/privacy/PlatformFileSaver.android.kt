package ro.upb.traveler.privacy

import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * Saves a file through the Storage Access Framework (`ACTION_CREATE_DOCUMENT`): the user picks the place and the
 * name in the system dialog and the app writes the bytes to the Uri it gets back.
 *
 * Why this and not a share intent with a FileProvider: it needs no permission, no manifest entry and no copy of the
 * personal data in the cache of the app (a share intent needs a temporary file that stays on the phone until it is
 * cleaned), and "Save" is what the user asks for. The user can still choose a cloud drive or an e-mail provider
 * from the same dialog if it offers one.
 *
 * One instance lives as long as the process. The activity registers the launcher in `onCreate` ([attach]), with the
 * same key every time, so a rotation during the dialog still delivers the result.
 */
actual class PlatformFileSaver : FileSaver {
    private var activity: WeakReference<ComponentActivity>? = null
    private var appContext: Context? = null
    private var launcher: ActivityResultLauncher<String>? = null
    private var pending: CompletableDeferred<Uri?>? = null

    /** Called from `onCreate` of the activity, before it is started. */
    fun attach(host: ComponentActivity) {
        activity = WeakReference(host)
        appContext = host.applicationContext
        launcher = host.activityResultRegistry.register(REGISTRY_KEY, ActivityResultContracts.CreateDocument(MIME_JSON)) { uri ->
            pending?.complete(uri)
        }
    }

    /** Called from `onDestroy` of the activity. */
    fun detach(host: ComponentActivity) {
        if (activity?.get() === host) {
            launcher?.unregister()
            launcher = null
            activity = null
        }
    }

    override suspend fun save(fileName: String, mimeType: String, content: ByteArray): FileSaveResult {
        val deferred = CompletableDeferred<Uri?>()
        withContext(Dispatchers.Main) {
            check(activity?.get() != null) { "No activity to show the dialog" }
            pending?.complete(null)
            pending = deferred
            launcher?.launch(fileName)
        }
        val uri = try {
            deferred.await()
        } finally {
            if (pending === deferred) pending = null
        } ?: return FileSaveResult.Cancelled
        val resolver = (appContext ?: error("No context")).contentResolver
        withContext(Dispatchers.IO) {
            // "wt": a file that already exists under the chosen name is replaced, not appended to.
            val stream = resolver.openOutputStream(uri, "wt") ?: error("The chosen place cannot be written")
            stream.use { it.write(content) }
        }
        return FileSaveResult.Saved
    }

    private companion object {
        const val REGISTRY_KEY = "ro.upb.traveler.privacy.save"
        const val MIME_JSON = "application/json"
    }
}

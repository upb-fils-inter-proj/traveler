package ro.upb.traveler.privacy

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.NSFileManager
import platform.Foundation.writeToURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.UIKit.UIWindowScene
import platform.UIKit.UIWindow
import platform.UIKit.popoverPresentationController
import kotlin.coroutines.resume

/**
 * Gives the file to the user with the system share sheet (`UIActivityViewController`): "Save to Files", AirDrop,
 * Mail and the rest. The bytes go to a temporary file with the real name (the sheet shows it) that is deleted when
 * the sheet closes.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual class PlatformFileSaver : FileSaver {
    override suspend fun save(fileName: String, mimeType: String, content: ByteArray): FileSaveResult {
        val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + fileName)
        val data = content.usePinned { NSData.create(bytes = it.addressOf(0), length = content.size.toULong()) }
        check(data.writeToURL(url, atomically = true)) { "The file could not be written" }
        return try {
            present(url)
        } finally {
            NSFileManager.defaultManager.removeItemAtURL(url, error = null)
        }
    }

    private suspend fun present(url: NSURL): FileSaveResult = suspendCancellableCoroutine { continuation ->
        val top = topViewController()
        if (top == null) {
            continuation.resumeWith(Result.failure(IllegalStateException("No screen to show the share sheet")))
            return@suspendCancellableCoroutine
        }
        val sheet = UIActivityViewController(activityItems = listOf(url), applicationActivities = null)
        // iPad: the sheet is a popover and needs an anchor.
        sheet.popoverPresentationController?.sourceView = top.view
        sheet.popoverPresentationController?.sourceRect = top.view.bounds
        sheet.completionWithItemsHandler = { _, completed, _, error ->
            if (continuation.isActive) {
                when {
                    error != null -> continuation.resumeWith(Result.failure(IllegalStateException(error.localizedDescription)))
                    completed -> continuation.resume(FileSaveResult.Saved)
                    else -> continuation.resume(FileSaveResult.Cancelled)
                }
            }
        }
        continuation.invokeOnCancellation { sheet.dismissViewControllerAnimated(false, completion = null) }
        top.presentViewController(sheet, animated = true, completion = null)
    }

    private fun topViewController(): UIViewController? {
        val scenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
        val windows = scenes.flatMap { it.windows.filterIsInstance<UIWindow>() }
        var top = (windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull())?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        return top
    }
}

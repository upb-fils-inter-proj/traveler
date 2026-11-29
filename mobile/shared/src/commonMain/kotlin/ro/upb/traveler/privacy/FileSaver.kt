package ro.upb.traveler.privacy

/** What happened to a file that the user was asked to save. */
enum class FileSaveResult {
    Saved,

    /** The user closed the system dialog without choosing a place. */
    Cancelled,
}

/**
 * Gives a file to the user. Android: the system "save as" dialog (Storage Access Framework, `ACTION_CREATE_DOCUMENT`).
 * iOS: the share sheet (`UIActivityViewController`), which also offers "Save to Files". Errors are thrown.
 */
interface FileSaver {
    suspend fun save(fileName: String, mimeType: String, content: ByteArray): FileSaveResult
}

/** The platform implementation: [PlatformFileSaver] on Android and iOS. */
expect class PlatformFileSaver : FileSaver

/** Used where no platform saver is given (tests of the sign-in): it refuses. */
object NoFileSaver : FileSaver {
    override suspend fun save(fileName: String, mimeType: String, content: ByteArray): FileSaveResult =
        throw UnsupportedOperationException("No file saver")
}

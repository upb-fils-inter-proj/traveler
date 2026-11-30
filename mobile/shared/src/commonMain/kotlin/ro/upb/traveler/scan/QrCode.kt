package ro.upb.traveler.scan

import kotlin.io.encoding.Base64

/**
 * The text of an attraction's QR code is `TRV1.<payload>.<signature>`. The payload is base64url (no padding) of the
 * 16 bytes of the attraction id and 4 bytes of the QR version. The phone cannot check the signature (only the
 * backend has the key), so it only uses the id to find the attraction in the cache for the messages and the pin.
 */
object QrCode {
    private const val PREFIX = "TRV1."
    private const val MAX_LENGTH = 512
    private const val ID_BYTES = 16
    private const val PAYLOAD_BYTES = 20
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)

    /**
     * False for the text of any other QR code (a web address, a Wi-Fi code...). Those are rejected on the phone, so
     * the position of the user is not sent to the backend for a code that is surely not ours.
     */
    fun looksLikeOurs(text: String): Boolean = text.length <= MAX_LENGTH && text.startsWith(PREFIX) && text.count { it == '.' } == 2

    /** The attraction id (a lower case UUID) inside the token, or null when the token is not readable. */
    fun attractionId(text: String): String? {
        if (!looksLikeOurs(text)) return null
        val payload = try {
            base64.decode(text.split('.')[1])
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (payload.size != PAYLOAD_BYTES) return null
        val hex = payload.take(ID_BYTES).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
    }
}

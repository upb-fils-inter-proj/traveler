package ro.upb.traveler.auth

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Random bytes from the operating system's secure generator (SecureRandom, SecRandomCopyBytes). */
internal expect fun secureRandomBytes(size: Int): ByteArray

/** Proof Key for Code Exchange, RFC 7636, method S256. */
internal object Pkce {
    /** 64 random bytes give 86 characters of the unreserved set, within the 43 to 128 that the RFC allows. */
    const val VERIFIER_BYTES = 64

    fun newVerifier(random: (Int) -> ByteArray = ::secureRandomBytes): String = base64Url(random(VERIFIER_BYTES))

    /** BASE64URL(SHA256(ASCII(verifier))) without padding. */
    fun challenge(verifier: String): String = base64Url(Sha256.digest(verifier.encodeToByteArray()))

    /** A random value for the `state` parameter. */
    fun newState(random: (Int) -> ByteArray = ::secureRandomBytes): String = base64Url(random(32))

    @OptIn(ExperimentalEncodingApi::class)
    private fun base64Url(bytes: ByteArray): String = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)
}

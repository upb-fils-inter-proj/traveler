package ro.upb.traveler.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PkceTest {
    private val unreserved = Regex("^[A-Za-z0-9\\-._~]+$")

    @Test
    fun verifierHasAllowedLengthAndCharset() {
        repeat(20) {
            val verifier = Pkce.newVerifier()
            assertTrue(verifier.length in 43..128, "length ${verifier.length}")
            assertTrue(unreserved.matches(verifier), verifier)
        }
    }

    @Test
    fun verifiersDiffer() = assertNotEquals(Pkce.newVerifier(), Pkce.newVerifier())

    @Test
    fun challengeMatchesTheVectorOfRfc7636() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun sha256KnownAnswers() {
        fun hex(s: String) = Sha256.digest(s.encodeToByteArray()).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", hex(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hex("abc"))
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
        )
    }

    @Test
    fun stateIsUrlSafe() = assertTrue(unreserved.matches(Pkce.newState()))
}

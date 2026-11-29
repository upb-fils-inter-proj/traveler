package ro.upb.traveler.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QrCodeTest {
    // The id 0f8fad5b-d9cb-469f-a165-70867728950e and QR version 3, as the admin backend prints them.
    private val token = "TRV1.D4-tW9nLRp-hZXCGdyiVDgAAAAM.c2lnbmF0dXJl"

    @Test
    fun readsTheAttractionIdOfAToken() {
        assertEquals("0f8fad5b-d9cb-469f-a165-70867728950e", QrCode.attractionId(token))
    }

    @Test
    fun acceptsOnlyTheShapeOfOurTokens() {
        assertTrue(QrCode.looksLikeOurs(token))
        assertFalse(QrCode.looksLikeOurs("https://example.com"))
        assertFalse(QrCode.looksLikeOurs("TRV1.only-one-dot"))
        assertFalse(QrCode.looksLikeOurs(""))
        assertFalse(QrCode.looksLikeOurs("TRV1.a.b" + "x".repeat(600)))
    }

    @Test
    fun anUnreadableTokenHasNoId() {
        assertNull(QrCode.attractionId("TRV1.!!!.sig"))
        assertNull(QrCode.attractionId("TRV1.AAAA.sig"))
        assertNull(QrCode.attractionId("hello"))
    }
}

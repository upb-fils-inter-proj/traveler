package ro.upb.traveler.qr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A token shaped like the ones of the backend: `TRVV1.<payload>.<signature>`, 147 characters, deterministic. */
fun sampleToken(seed: Int = 1, payload: Int = 54, signature: Int = 86): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    var state = seed * 2654435761L + 12345
    fun chars(n: Int) = buildString {
        repeat(n) {
            state = (state * 6364136223846793005L + 1442695040888963407L)
            append(alphabet[((state ushr 33) % alphabet.length).toInt()])
        }
    }
    return "TRVV1.${chars(payload)}.${chars(signature)}"
}

class QrCodeTest {
    @Test
    fun aVoucherTokenIsVersionEightWithTheExpectedSize() {
        val token = sampleToken()
        assertEquals(147, token.length)
        val matrix = QrCode.encode(token)
        // Level M holds 152 bytes in version 8 (and 122 in version 7): 49 modules.
        assertEquals(8, matrix.version)
        assertEquals(49, matrix.size)
    }

    @Test
    fun theSizeGrowsWithTheText() {
        assertEquals(1, QrCode.encode("A").version)
        assertEquals(21, QrCode.encode("A").size)
        // Byte mode, level M: 14 bytes in version 1, 26 in version 2.
        assertEquals(1, QrCode.encode("a".repeat(14)).version)
        assertEquals(2, QrCode.encode("a".repeat(15)).version)
        assertTrue(QrCode.encode(sampleToken(payload = 120, signature = 140)).version > 8)
    }

    @Test
    fun theThreeFinderPatternsAndTheTimingLinesArePresent() {
        val m = QrCode.encode(sampleToken())
        val n = m.size
        fun finder(x0: Int, y0: Int) {
            for (dy in 0 until 7) for (dx in 0 until 7) {
                val ring = maxOf(kotlin.math.abs(dx - 3), kotlin.math.abs(dy - 3))
                // Dark outer ring (3), light ring (2), dark 3x3 centre (0 and 1).
                val expected = ring != 2
                assertEquals(expected, m[x0 + dx, y0 + dy], "finder at $x0,$y0 module $dx,$dy")
            }
        }
        finder(0, 0)
        finder(n - 7, 0)
        finder(0, n - 7)
        // The separators around the finders are light.
        for (i in 0 until 8) {
            assertEquals(false, m[7, i])
            assertEquals(false, m[i, 7])
        }
        // The timing patterns alternate between the finders, starting dark.
        for (i in 8 until n - 8) {
            assertEquals(i % 2 == 0, m[i, 6], "horizontal timing at $i")
            assertEquals(i % 2 == 0, m[6, i], "vertical timing at $i")
        }
        // The dark module of the standard.
        assertEquals(true, m[8, n - 8])
    }

    @Test
    fun theSameTextGivesTheSameCode() {
        val a = QrCode.encode(sampleToken())
        val b = QrCode.encode(sampleToken())
        for (y in 0 until a.size) for (x in 0 until a.size) assertEquals(a[x, y], b[x, y])
    }

    @Test
    fun aDifferentTokenGivesADifferentCode() {
        val a = QrCode.encode(sampleToken(1))
        val b = QrCode.encode(sampleToken(2))
        var differences = 0
        for (y in 0 until a.size) for (x in 0 until a.size) if (a[x, y] != b[x, y]) differences++
        assertTrue(differences > 100)
    }

    @Test
    fun theQuietZoneIsAtLeastFourModules() {
        assertTrue(QrCode.QUIET_ZONE >= 4)
    }

    @Test
    fun nothingToEncodeIsRefused() {
        assertFailsWith<IllegalArgumentException> { QrCode.encode("") }
    }
}

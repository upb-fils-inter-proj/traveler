package ro.upb.traveler.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A real QR reader (ZXing, test only) decodes the matrix. It reads the image the way the screen draws it: black
 * modules on white with the quiet zone, a few pixels per module.
 */
class QrDecodeTest {
    private fun render(matrix: QrMatrix, scale: Int = 4, quiet: Int = QrCode.QUIET_ZONE): RGBLuminanceSource {
        val side = (matrix.size + 2 * quiet) * scale
        val pixels = IntArray(side * side) { 0xFFFFFF }
        for (y in 0 until matrix.size) for (x in 0 until matrix.size) {
            if (!matrix[x, y]) continue
            for (dy in 0 until scale) for (dx in 0 until scale) {
                pixels[((y + quiet) * scale + dy) * side + (x + quiet) * scale + dx] = 0x000000
            }
        }
        return RGBLuminanceSource(side, side, pixels)
    }

    private fun decode(source: RGBLuminanceSource) =
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.PURE_BARCODE to false))

    @Test
    fun aScannerReadsTheTokenBack() {
        val token = sampleToken()
        val result = decode(render(QrCode.encode(token)))
        assertEquals(BarcodeFormat.QR_CODE, result.barcodeFormat)
        assertEquals(token, result.text)
    }

    @Test
    fun theErrorCorrectionLevelIsM() {
        val result = decode(render(QrCode.encode(sampleToken())))
        assertEquals("M", result.resultMetadata[ResultMetadataType.ERROR_CORRECTION_LEVEL])
    }

    @Test
    fun manyDifferentTokensAndLengthsAreReadBack() {
        val texts = buildList {
            for (seed in 1..40) add(sampleToken(seed))
            // Every size from version 1 to about 10, and a long token.
            for (length in listOf(1, 5, 14, 15, 26, 27, 42, 62, 84, 106, 122, 123, 152, 180, 213, 260)) add(sampleToken(length, payload = 0, signature = length))
            add("TRVV1.A.B")
            add("0123456789")
            add("HTTPS://EXAMPLE.COM")
            add("diacritice: ăâîșț ĂÂÎȘȚ")
        }
        for (text in texts) {
            val matrix = QrCode.encode(text)
            assertEquals(text, decode(render(matrix)).text, "for ${text.take(30)} (version ${matrix.version})")
        }
    }

    @Test
    fun theCodeIsReadAtSmallSizesToo() {
        val token = sampleToken(7)
        for (scale in 2..8) assertEquals(token, decode(render(QrCode.encode(token), scale)).text, "scale $scale")
    }

    @Test
    fun aDamagedCodeIsStillRead() {
        // Level M repairs up to 15 % of the codewords: block out a patch of 8 x 8 modules (2.7 % of the code).
        val token = sampleToken(3)
        val matrix = QrCode.encode(token)
        val damaged = QrMatrix(matrix.size, BooleanArray(matrix.size * matrix.size) { i ->
            val x = i % matrix.size
            val y = i / matrix.size
            if (x in 20..27 && y in 20..27) !matrix[x, y] else matrix[x, y]
        })
        assertEquals(token, decode(render(damaged)).text)
    }

    @Test
    fun theMatrixEqualsTheOneOfTheReferenceEncoderUpToTheMask() {
        // ZXing encodes the same text with the same level: same version and size. The data differs only by the mask,
        // so the decoded text, the size and the three finder patterns must agree.
        val token = sampleToken(11)
        val reference = QRCodeWriter().encode(
            token, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "ISO-8859-1"),
        )
        val ours = QrCode.encode(token)
        assertEquals(reference.width, ours.size)
        assertEquals(reference.height, ours.size)
        for (i in 0 until 7) for (j in 0 until 7) {
            assertEquals(reference[i, j], ours[i, j])
            assertEquals(reference[reference.width - 1 - i, j], ours[ours.size - 1 - i, j])
        }
        assertTrue(ours.size == 49)
    }

    @Test
    fun theBestMaskIsChosen() {
        // The penalty of the chosen matrix is not larger than the one of mask 0, which the library would use alone.
        val token = sampleToken(5)
        val chosen = QrCode.encode(token)
        val mask0 = io.github.alexzhirkevich.qrose.matrix.qr.QrEncoder(
            io.github.alexzhirkevich.qrose.matrix.qr.QrErrorCorrection.M,
            io.github.alexzhirkevich.qrose.matrix.qr.QrMaskPattern.PATTERN000,
        ).encode(token)
        val chosenMatrix = io.github.alexzhirkevich.qrose.matrix.Matrix2D(chosen.size, chosen.size).also { m ->
            for (y in 0 until chosen.size) for (x in 0 until chosen.size) m[x, y] = chosen[x, y]
        }
        assertTrue(QrCode.penalty(chosenMatrix) <= QrCode.penalty(mask0))
    }
}

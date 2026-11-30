package ro.upb.traveler.qr

import io.github.alexzhirkevich.qrose.matrix.Matrix2D
import io.github.alexzhirkevich.qrose.matrix.qr.QrEncoder
import io.github.alexzhirkevich.qrose.matrix.qr.QrErrorCorrection
import io.github.alexzhirkevich.qrose.matrix.qr.QrMaskPattern
import kotlin.math.abs

/** The modules of a QR code, without the quiet zone. `true` is a dark module. */
class QrMatrix(val size: Int, private val dark: BooleanArray) {
    init {
        require(dark.size == size * size) { "The matrix must be square" }
    }

    operator fun get(x: Int, y: Int): Boolean = dark[y * size + x]

    /** The version (1 to 40) of the code: 21 modules for version 1, plus 4 for every next one. */
    val version: Int get() = (size - 17) / 4
}

/**
 * Builds the QR code of a voucher token.
 *
 * - Error correction level M: a scanner reads the code with about 15 % of it hidden or damaged (a scratched
 *   screen, glare), at a size that stays readable on a phone. Q and H would give a denser code for a token of
 *   about 150 characters.
 * - The mask is chosen by the penalty rules of ISO/IEC 18004 (the encoder of the library always uses mask 0),
 *   which keeps large blocks and finder-like patterns out of the data area.
 * - The picture needs a quiet zone of [QUIET_ZONE] modules on every side; the screen draws it.
 */
object QrCode {
    /** Width of the empty border, in modules (the minimum of the standard). */
    const val QUIET_ZONE = 4

    fun encode(text: String): QrMatrix {
        require(text.isNotEmpty()) { "Nothing to encode" }
        val candidates = QrMaskPattern.entries.map { mask -> QrEncoder(QrErrorCorrection.M, mask).encode(text) }
        val best = candidates.minBy { penalty(it) }
        return QrMatrix(best.width, BooleanArray(best.width * best.width) { best[it % best.width, it / best.width] })
    }

    /** The four penalty rules of the standard (N1 to N4), used only to compare the eight masks. */
    internal fun penalty(m: Matrix2D): Int {
        val n = m.width
        var score = 0
        // N1: five or more modules of the same colour in a row or a column.
        for (horizontal in listOf(true, false)) {
            for (a in 0 until n) {
                var run = 1
                for (b in 1 until n) {
                    val same = if (horizontal) m[b, a] == m[b - 1, a] else m[a, b] == m[a, b - 1]
                    if (same) {
                        run++
                    } else {
                        if (run >= 5) score += run - 2
                        run = 1
                    }
                }
                if (run >= 5) score += run - 2
            }
        }
        // N2: 2x2 blocks of one colour.
        for (y in 0 until n - 1) {
            for (x in 0 until n - 1) {
                val c = m[x, y]
                if (c == m[x + 1, y] && c == m[x, y + 1] && c == m[x + 1, y + 1]) score += 3
            }
        }
        // N3: the 1:1:3:1:1 finder pattern with four light modules next to it.
        val pattern = booleanArrayOf(true, false, true, true, true, false, true)
        for (horizontal in listOf(true, false)) {
            for (a in 0 until n) {
                for (start in 0..n - 7) {
                    fun at(i: Int) = if (horizontal) m[start + i, a] else m[a, start + i]
                    if ((0 until 7).all { at(it) == pattern[it] }) {
                        fun light(from: Int, count: Int) =
                            (0 until count).all { k ->
                                val i = from + k
                                i !in 0 until n || !(if (horizontal) m[i, a] else m[a, i])
                            }
                        if (light(start - 4, 4) || light(start + 7, 4)) score += 40
                    }
                }
            }
        }
        // N4: the share of dark modules should stay near 50 %.
        var dark = 0
        for (y in 0 until n) for (x in 0 until n) if (m[x, y]) dark++
        val percent = dark * 100 / (n * n)
        score += abs(percent - 50) / 5 * 10
        return score
    }
}

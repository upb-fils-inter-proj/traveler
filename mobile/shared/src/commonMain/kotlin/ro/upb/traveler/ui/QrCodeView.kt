package ro.upb.traveler.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import ro.upb.traveler.qr.QrCode
import kotlin.math.floor

/**
 * A QR code of [text]: black modules on a white square with a quiet zone, whatever the theme is, because scanners need
 * the contrast (dark mode would give a code that many scanners cannot read). The size is a whole number of pixels per
 * module, so the edges stay sharp.
 */
@Composable
fun QrCodeView(text: String, description: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { QrCode.encode(text) }
    Canvas(modifier = modifier.aspectRatio(1f).semantics { contentDescription = description }) {
        drawRect(Color.White)
        val modules = matrix.size + 2 * QrCode.QUIET_ZONE
        val cell = floor(size.minDimension / modules).coerceAtLeast(1f)
        val offset = (size.minDimension - cell * modules) / 2f + cell * QrCode.QUIET_ZONE
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (matrix[x, y]) {
                    drawRect(Color.Black, topLeft = Offset(offset + x * cell, offset + y * cell), size = Size(cell, cell))
                }
            }
        }
    }
}

package ro.upb.traveler.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TravelerThemeTest {
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private val scheme = TravelerColorScheme

    @Test
    fun usesTheAlacrityPalette() {
        assertEquals(Color(0xFF3F3170), scheme.primary)
        assertEquals(Color(0xFF6550A3), scheme.tertiary)
        assertEquals(Color(0xFFFBFBFD), scheme.background)
        assertEquals(Color(0xFF16141F), scheme.onBackground)
        assertEquals(Color(0xFFB3261E), scheme.error)
    }

    @Test
    fun textPairsMeetWcagAa() {
        val pairs = mapOf(
            "onPrimary" to (scheme.onPrimary to scheme.primary),
            "onSecondary" to (scheme.onSecondary to scheme.secondary),
            "onTertiary" to (scheme.onTertiary to scheme.tertiary),
            "onError" to (scheme.onError to scheme.error),
            "onBackground" to (scheme.onBackground to scheme.background),
            "onSurface" to (scheme.onSurface to scheme.surface),
            "onSurfaceVariant" to (scheme.onSurfaceVariant to scheme.surfaceVariant),
            "onPrimaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
            "onSecondaryContainer" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
            "onTertiaryContainer" to (scheme.onTertiaryContainer to scheme.tertiaryContainer),
            "onErrorContainer" to (scheme.onErrorContainer to scheme.errorContainer),
            "onSurface on surfaceContainer" to (scheme.onSurface to scheme.surfaceContainer),
            "primary on surface" to (scheme.primary to scheme.surface),
            "error on surface" to (scheme.error to scheme.surface),
            "white on success" to (Color.White to TravelerColors.Success),
            "white on warning" to (Color.White to TravelerColors.Warning),
        )
        pairs.forEach { (name, pair) ->
            assertTrue(contrast(pair.first, pair.second) >= 4.5f, "$name is below 4.5:1")
        }
    }

    @Test
    fun fieldOutlineIsVisible() {
        assertTrue(contrast(scheme.outline, scheme.surface) >= 3f)
    }
}

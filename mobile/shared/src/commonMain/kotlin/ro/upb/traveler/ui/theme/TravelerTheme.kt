package ro.upb.traveler.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.Font
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.lexend_deca_bold
import ro.upb.traveler.resources.lexend_deca_medium
import ro.upb.traveler.resources.lexend_deca_semibold
import ro.upb.traveler.resources.lexend_medium
import ro.upb.traveler.resources.lexend_regular
import ro.upb.traveler.resources.lexend_semibold

/**
 * The Traveler palette, from the Alacrity Education design (see /branding). The app is light only: it does
 * not follow the dark mode of the phone, and Alacrity has no dark palette.
 */
object TravelerColors {
    val Brand = Color(0xFF3F3170)
    val BrandDark = Color(0xFF241C42)
    val BrandTint = Color(0xFFEEEBF6)
    val Accent = Color(0xFF6550A3)
    val AccentTint = Color(0xFFD8D2EA)
    val Ink = Color(0xFF16141F)
    val InkMuted = Color(0xFF55525F)
    val Surface = Color(0xFFFBFBFD)
    val SurfaceLow = Color(0xFFF2F2F6)
    val Hairline = Color(0xFFE4E4EC)
    val Success = Color(0xFF1F7A4D)
    val Warning = Color(0xFFA85A00)
    val Error = Color(0xFFB3261E)
    val ErrorTint = Color(0xFFFCECEA)
    val ErrorDark = Color(0xFF6E1713)

    /** Borders of fields and other parts that must be seen (3:1 against the surfaces). */
    val Outline = Color(0xFF77737F)
}

/** Material 3 colour scheme of the palette. Text and button pairs meet WCAG AA (4.5:1). */
val TravelerColorScheme = lightColorScheme(
    primary = TravelerColors.Brand,
    onPrimary = Color.White,
    primaryContainer = TravelerColors.BrandTint,
    onPrimaryContainer = TravelerColors.BrandDark,
    inversePrimary = TravelerColors.AccentTint,
    secondary = TravelerColors.Hairline,
    onSecondary = TravelerColors.Ink,
    secondaryContainer = TravelerColors.BrandTint,
    onSecondaryContainer = TravelerColors.BrandDark,
    tertiary = TravelerColors.Accent,
    onTertiary = Color.White,
    tertiaryContainer = TravelerColors.AccentTint,
    onTertiaryContainer = TravelerColors.BrandDark,
    background = TravelerColors.Surface,
    onBackground = TravelerColors.Ink,
    surface = TravelerColors.Surface,
    onSurface = TravelerColors.Ink,
    surfaceVariant = TravelerColors.SurfaceLow,
    onSurfaceVariant = TravelerColors.InkMuted,
    surfaceTint = TravelerColors.Brand,
    inverseSurface = TravelerColors.Ink,
    inverseOnSurface = TravelerColors.Surface,
    error = TravelerColors.Error,
    onError = Color.White,
    errorContainer = TravelerColors.ErrorTint,
    onErrorContainer = TravelerColors.ErrorDark,
    outline = TravelerColors.Outline,
    outlineVariant = TravelerColors.Hairline,
    scrim = TravelerColors.Ink,
    surfaceBright = TravelerColors.Surface,
    surfaceDim = TravelerColors.Hairline,
    surfaceContainerLowest = TravelerColors.Surface,
    surfaceContainerLow = TravelerColors.Surface,
    surfaceContainer = TravelerColors.SurfaceLow,
    surfaceContainerHigh = TravelerColors.SurfaceLow,
    surfaceContainerHighest = TravelerColors.Hairline,
)

/** Near-square like the web app: 2 dp for fields and chips, 16 dp for cards and dialogs. */
val TravelerShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(2.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

/** Lexend for text, Lexend Deca for the display, headline and title styles. */
@Composable
fun travelerTypography(): Typography {
    val body = FontFamily(
        Font(Res.font.lexend_regular, FontWeight.Normal),
        Font(Res.font.lexend_medium, FontWeight.Medium),
        Font(Res.font.lexend_semibold, FontWeight.SemiBold),
        Font(Res.font.lexend_semibold, FontWeight.Bold),
    )
    val display = FontFamily(
        Font(Res.font.lexend_deca_medium, FontWeight.Normal),
        Font(Res.font.lexend_deca_medium, FontWeight.Medium),
        Font(Res.font.lexend_deca_semibold, FontWeight.SemiBold),
        Font(Res.font.lexend_deca_bold, FontWeight.Bold),
    )
    return remember(body, display) {
        val base = Typography()
        fun TextStyle.display(weight: FontWeight = FontWeight.Medium) = copy(fontFamily = display, fontWeight = weight)
        fun TextStyle.body() = copy(fontFamily = body)
        base.copy(
            displayLarge = base.displayLarge.display(),
            displayMedium = base.displayMedium.display(),
            displaySmall = base.displaySmall.display(),
            headlineLarge = base.headlineLarge.display(FontWeight.SemiBold),
            headlineMedium = base.headlineMedium.display(FontWeight.SemiBold),
            headlineSmall = base.headlineSmall.display(FontWeight.SemiBold),
            titleLarge = base.titleLarge.display(FontWeight.SemiBold),
            titleMedium = base.titleMedium.display(FontWeight.SemiBold),
            titleSmall = base.titleSmall.display(FontWeight.SemiBold),
            bodyLarge = base.bodyLarge.body(),
            bodyMedium = base.bodyMedium.body(),
            bodySmall = base.bodySmall.body(),
            labelLarge = base.labelLarge.body(),
            labelMedium = base.labelMedium.body(),
            labelSmall = base.labelSmall.body(),
        )
    }
}

/** Colours, shapes and fonts of the app. Wrap the whole UI in it. */
@Composable
fun TravelerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TravelerColorScheme,
        shapes = TravelerShapes,
        typography = travelerTypography(),
        content = content,
    )
}

package app.rhyvia.android.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val RhyviaDaylightScheme =
    lightColorScheme(
        primary = RhyviaPalette.Terracotta,
        onPrimary = Color.White,
        secondary = RhyviaPalette.Cobalt,
        onSecondary = Color.White,
        tertiary = RhyviaPalette.Sage,
        onTertiary = Color.White,
        background = RhyviaPalette.PaperCanvas,
        onBackground = RhyviaPalette.DaylightInk,
        surface = RhyviaPalette.PaperSurface,
        onSurface = RhyviaPalette.DaylightInk,
        surfaceVariant = RhyviaPalette.PaperSubtle,
        onSurfaceVariant = RhyviaPalette.DaylightInkSecondary,
        outline = RhyviaPalette.DaylightBorder,
        error = Color(0xFFB91C1C),
        onError = Color.White,
    )

private val RhyviaNightScheme =
    darkColorScheme(
        primary = RhyviaPalette.NightTerracotta,
        onPrimary = Color(0xFF101318),
        secondary = RhyviaPalette.NightCobalt,
        onSecondary = Color(0xFF101318),
        tertiary = RhyviaPalette.NightSage,
        onTertiary = Color(0xFF101318),
        background = RhyviaPalette.NightCanvas,
        onBackground = RhyviaPalette.NightInk,
        surface = RhyviaPalette.NightSurface,
        onSurface = RhyviaPalette.NightInk,
        surfaceVariant = RhyviaPalette.NightSubtle,
        onSurfaceVariant = RhyviaPalette.NightInkSecondary,
        outline = RhyviaPalette.NightBorder,
        error = Color(0xFFF87171),
        onError = Color(0xFF101318),
    )

private val RhyviaTypography =
    Typography(
        headlineMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                lineHeight = 30.sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
    )

@Composable
fun RhyviaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) RhyviaNightScheme else RhyviaDaylightScheme,
        typography = RhyviaTypography,
        content = content,
    )
}

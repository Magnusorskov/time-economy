package app.timeeconomy.ui.common

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Time Economy design tokens. The same three accent colours are used on the phone, the Mac and
// the watch: green = earning, amber = spending, indigo = locked / bedtime.
// No dynamic (wallpaper) colour, so the app looks the same everywhere.

object Brand {
    // Light-mode accents are a shade darker so text in them passes 4.5:1 on white.
    val EarnLight = Color(0xFF0B7A55)
    val EarnDark = Color(0xFF3DDC97)
    val SpendLight = Color(0xFF9A5200)
    val SpendDark = Color(0xFFFFB454)
    val NightLight = Color(0xFF5B57D9)
    val NightDark = Color(0xFFA5A2FF)
}

private val Light = lightColorScheme(
    primary = Brand.EarnLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3F5E6),
    onPrimaryContainer = Color(0xFF003A26),
    secondary = Brand.SpendLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE6C7),
    onSecondaryContainer = Color(0xFF3D2000),
    tertiary = Brand.NightLight,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE5E3FF),
    onTertiaryContainer = Color(0xFF17125E),
    background = Color(0xFFF4F6F8),
    onBackground = Color(0xFF15191E),
    surface = Color(0xFFF4F6F8),
    onSurface = Color(0xFF15191E),
    surfaceVariant = Color(0xFFE6EAEE),
    onSurfaceVariant = Color(0xFF5D6670),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEEF1F4),
    surfaceContainerHighest = Color(0xFFE6EAEE),
    outline = Color(0xFFBFC6CD),
    outlineVariant = Color(0xFFE3E7EB),
    error = Color(0xFFC62E2E),
)

private val Dark = darkColorScheme(
    primary = Brand.EarnDark,
    onPrimary = Color(0xFF00321F),
    primaryContainer = Color(0xFF0C4B35),
    onPrimaryContainer = Color(0xFFBDF3DA),
    secondary = Brand.SpendDark,
    onSecondary = Color(0xFF452300),
    secondaryContainer = Color(0xFF5A3300),
    onSecondaryContainer = Color(0xFFFFE0B8),
    tertiary = Brand.NightDark,
    onTertiary = Color(0xFF1C1870),
    tertiaryContainer = Color(0xFF2F2B85),
    onTertiaryContainer = Color(0xFFE3E1FF),
    background = Color(0xFF0E1114),
    onBackground = Color(0xFFE4E8EC),
    surface = Color(0xFF0E1114),
    onSurface = Color(0xFFE4E8EC),
    surfaceVariant = Color(0xFF2A3036),
    onSurfaceVariant = Color(0xFF9DA6B0),
    surfaceContainerLowest = Color(0xFF0A0C0E),
    surfaceContainerLow = Color(0xFF15191D),
    surfaceContainer = Color(0xFF181C21),
    surfaceContainerHigh = Color(0xFF20252B),
    surfaceContainerHighest = Color(0xFF2A3036),
    outline = Color(0xFF59626B),
    outlineVariant = Color(0xFF262C32),
    error = Color(0xFFFF7A70),
)

/** Earning accent (activities). */
val ColorScheme.earn: Color get() = primary
/** Spending accent (rewards). */
val ColorScheme.spend: Color get() = secondary
/** Locked / bedtime accent. */
val ColorScheme.night: Color get() = tertiary

private val Base = Typography()

private val AppTypography = Base.copy(
    // Big numbers (balance, timers) use tabular figures so they don't jitter while counting.
    displayLarge = Base.displayLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum", letterSpacing = (-1).sp),
    displayMedium = Base.displayMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum", letterSpacing = (-0.5).sp),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.Medium),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

/** Small caps-style label above sections and numbers. */
val Typography.overline: TextStyle
    get() = labelMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun TimeEconomyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}

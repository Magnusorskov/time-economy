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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Time Economy design tokens. Every theme has three accents, used the same way everywhere:
// earn (activities), spend (rewards) and night (locks, bedtime, schedules).
// No dynamic (wallpaper) colour, so the app looks the same on every phone.

/** A colour theme the user can pick. Each has an earn, spend and night accent for light and dark. */
enum class Palette(
    val label: String,
    val earnLight: Color, val earnDark: Color,
    val spendLight: Color, val spendDark: Color,
    val nightLight: Color, val nightDark: Color,
) {
    // Light-mode accents are dark enough for text on white (4.5:1).
    MINT("Mint", Color(0xFF0B7A55), Color(0xFF3DDC97), Color(0xFF9A5200), Color(0xFFFFB454), Color(0xFF4F4BC9), Color(0xFFA5A2FF)),
    OCEAN("Ocean", Color(0xFF0B63B6), Color(0xFF6CB6FF), Color(0xFFB3401A), Color(0xFFFF9F7A), Color(0xFF6B45C2), Color(0xFFC3ABFF)),
    // Earn orange vs spend violet: different hues, not just shades of red.
    SUNSET("Sunset", Color(0xFFB93C0B), Color(0xFFFF8A5B), Color(0xFF6B45C2), Color(0xFFC3ABFF), Color(0xFF0B63B6), Color(0xFF6CB6FF)),
    PLUM("Plum", Color(0xFF7339BD), Color(0xFFC9A2FF), Color(0xFF9A5200), Color(0xFFFFB454), Color(0xFF14708C), Color(0xFF7FD3F0)),
    FOREST("Forest", Color(0xFF2E6B30), Color(0xFF8BD08F), Color(0xFF7A5C00), Color(0xFFE6C35C), Color(0xFF3F5866), Color(0xFFB0C4CE)),
}

enum class DarkMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/** Light-mode ground: the page, the cards on it, lines and text. Dark mode is unaffected. */
enum class LightBackground(
    val label: String,
    val ground: Color, val card: Color, val raised: Color, val line: Color, val text: Color, val muted: Color,
) {
    COOL("Cool grey", Color(0xFFF4F6F8), Color.White, Color(0xFFEEF1F4), Color(0xFFE3E7EB), Color(0xFF15191E), Color(0xFF5D6670)),
    PAPER("Warm paper", Color(0xFFF3EFE8), Color(0xFFFCFAF6), Color(0xFFEFEAE1), Color(0xFFE6DFD3), Color(0xFF221E19), Color(0xFF6A6257)),
    STONE("Stone", Color(0xFFEEEEEC), Color(0xFFF8F8F6), Color(0xFFE9E9E6), Color(0xFFE0E0DC), Color(0xFF1C1C1A), Color(0xFF62625D)),
    SAGE("Sage", Color(0xFFECF1EC), Color(0xFFF7FAF6), Color(0xFFE6ECE5), Color(0xFFDCE4DA), Color(0xFF18201A), Color(0xFF59645A)),
    DIMMED("Dimmed", Color(0xFFE6EAEE), Color(0xFFF2F4F6), Color(0xFFE1E6EA), Color(0xFFD6DCE2), Color(0xFF161A1E), Color(0xFF58616A)),
}

data class Appearance(
    val palette: Palette = Palette.MINT,
    val mode: DarkMode = DarkMode.SYSTEM,
    val background: LightBackground = LightBackground.COOL,
)

private fun blend(base: Color, accent: Color, amount: Float) = lerp(base, accent, amount)

private fun lightScheme(p: Palette, b: LightBackground) = lightColorScheme(
    primary = p.earnLight,
    onPrimary = Color.White,
    primaryContainer = blend(Color.White, p.earnLight, 0.16f),
    onPrimaryContainer = blend(Color.Black, p.earnLight, 0.45f),
    secondary = p.spendLight,
    onSecondary = Color.White,
    secondaryContainer = blend(Color.White, p.spendLight, 0.16f),
    onSecondaryContainer = blend(Color.Black, p.spendLight, 0.45f),
    tertiary = p.nightLight,
    onTertiary = Color.White,
    tertiaryContainer = blend(Color.White, p.nightLight, 0.14f),
    onTertiaryContainer = blend(Color.Black, p.nightLight, 0.45f),
    background = b.ground,
    onBackground = b.text,
    surface = b.ground,
    onSurface = b.text,
    surfaceVariant = lerp(b.ground, b.line, 0.6f),
    onSurfaceVariant = b.muted,
    surfaceContainerLowest = b.card,
    surfaceContainerLow = b.card,
    surfaceContainer = b.card,
    surfaceContainerHigh = b.raised,
    surfaceContainerHighest = lerp(b.ground, b.line, 0.6f),
    outline = lerp(b.line, b.muted, 0.35f),
    outlineVariant = b.line,
    error = Color(0xFFC62E2E),
)

private val DarkBase = Color(0xFF0E1114)

private fun darkScheme(p: Palette) = darkColorScheme(
    primary = p.earnDark,
    onPrimary = DarkBase,
    primaryContainer = blend(DarkBase, p.earnDark, 0.28f),
    onPrimaryContainer = blend(Color.White, p.earnDark, 0.3f),
    secondary = p.spendDark,
    onSecondary = DarkBase,
    secondaryContainer = blend(DarkBase, p.spendDark, 0.28f),
    onSecondaryContainer = blend(Color.White, p.spendDark, 0.3f),
    tertiary = p.nightDark,
    onTertiary = DarkBase,
    tertiaryContainer = blend(DarkBase, p.nightDark, 0.28f),
    onTertiaryContainer = blend(Color.White, p.nightDark, 0.3f),
    background = DarkBase,
    onBackground = Color(0xFFE4E8EC),
    surface = DarkBase,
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
fun isDark(appearance: Appearance): Boolean = when (appearance.mode) {
    DarkMode.SYSTEM -> isSystemInDarkTheme()
    DarkMode.LIGHT -> false
    DarkMode.DARK -> true
}

@Composable
fun TimeEconomyTheme(appearance: Appearance = Appearance(), content: @Composable () -> Unit) {
    val dark = isDark(appearance)
    MaterialTheme(
        colorScheme = if (dark) darkScheme(appearance.palette) else lightScheme(appearance.palette, appearance.background),
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}

package app.timeeconomy.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.timeeconomy.core.Style

/** Icons to pick from for activities and rewards, by a stable key that syncs. */
val IconChoices: List<Pair<String, ImageVector>> = listOf(
    "code" to Icons.Default.Code, "laptop" to Icons.Default.Laptop, "school" to Icons.Default.School,
    "book" to Icons.AutoMirrored.Filled.MenuBook, "stories" to Icons.Default.AutoStories, "work" to Icons.Default.Work,
    "science" to Icons.Default.Science, "calculate" to Icons.Default.Calculate, "translate" to Icons.Default.Translate,
    "lightbulb" to Icons.Default.Lightbulb, "psychology" to Icons.Default.Psychology, "edit" to Icons.Default.Edit,
    "draw" to Icons.Default.Draw, "brush" to Icons.Default.Brush, "palette" to Icons.Default.Palette,
    "music" to Icons.Default.MusicNote, "piano" to Icons.Default.Piano, "headphones" to Icons.Default.Headphones,
    "mic" to Icons.Default.Mic, "podcast" to Icons.Default.Podcasts, "gym" to Icons.Default.FitnessCenter,
    "yoga" to Icons.Default.SelfImprovement, "hiking" to Icons.Default.Hiking, "bike" to Icons.Default.DirectionsBike,
    "pool" to Icons.Default.Pool, "soccer" to Icons.Default.SportsSoccer, "basketball" to Icons.Default.SportsBasketball,
    "park" to Icons.Default.Park, "spa" to Icons.Default.Spa, "bed" to Icons.Default.Bedtime,
    "food" to Icons.Default.Restaurant, "coffee" to Icons.Default.LocalCafe, "kitchen" to Icons.Default.Kitchen,
    "cleaning" to Icons.Default.CleaningServices, "laundry" to Icons.Default.LocalLaundryService, "garden" to Icons.Default.Yard,
    "shopping" to Icons.Default.ShoppingCart, "pets" to Icons.Default.Pets, "child" to Icons.Default.ChildCare,
    "heart" to Icons.Default.Favorite, "home" to Icons.Default.Home, "build" to Icons.Default.Build,
    "handyman" to Icons.Default.Handyman, "savings" to Icons.Default.Savings, "money" to Icons.Default.AttachMoney,
    "flight" to Icons.Default.Flight, "car" to Icons.Default.DirectionsCar, "camera" to Icons.Default.PhotoCamera,
    "video" to Icons.Default.Videocam, "youtube" to Icons.Default.SmartDisplay, "tv" to Icons.Default.Tv,
    "live" to Icons.Default.LiveTv, "movie" to Icons.Default.Movie, "theater" to Icons.Default.Theaters,
    "games" to Icons.Default.SportsEsports, "gamepad" to Icons.Default.Gamepad, "casino" to Icons.Default.Casino,
    "puzzle" to Icons.Default.Extension, "forum" to Icons.Default.Forum, "email" to Icons.Default.Email,
    "phone" to Icons.Default.Phone, "web" to Icons.Default.Language, "explore" to Icons.Default.TravelExplore,
    "news" to Icons.Default.Newspaper, "party" to Icons.Default.Celebration, "trophy" to Icons.Default.EmojiEvents,
    "bolt" to Icons.Default.Bolt, "fire" to Icons.Default.Whatshot, "star" to Icons.Default.Star,
    "timer" to Icons.Default.Timer,
)

private val iconsByKey = IconChoices.toMap()

/** Colours to pick from (ARGB); readable with white icons on both themes. */
val ColorChoices: List<Long> = listOf(
    0xFF0B7A55, 0xFF795548, 0xFF00838F, 0xFF0B63B6, 0xFF3949AB, 0xFF6B45C2,
    0xFFAD1F63, 0xFFC62E2E, 0xFFB93C0B, 0xFF9A5200, 0xFF6D6A00, 0xFF5D6670,
)

/** The chosen icon, or one guessed from the name. */
fun iconFor(style: Style, name: String, isReward: Boolean, work: Boolean = false): ImageVector =
    style.icon?.let(iconsByKey::get) ?: iconForName(name, isReward, work)

/** The chosen colour, or the theme's earn/spend colour. */
fun tintFor(style: Style, default: Color): Color = style.color?.let { Color(it) } ?: default

/** Icon grid and colour row for the add/edit dialogs. */
@Composable
fun StylePicker(
    icon: String?,
    color: Long?,
    defaultIcon: ImageVector,
    defaultTint: Color,
    onIcon: (String) -> Unit,
    onColor: (Long?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tint = color?.let { Color(it) } ?: defaultTint
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Icon", style = MaterialTheme.typography.labelLarge)
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconChoices.forEach { (key, vector) ->
                val selected = key == icon || (icon == null && vector == defaultIcon)
                Box(
                    Modifier
                        .size(44.dp)
                        .background(if (selected) tint.copy(alpha = 0.18f) else Color.Transparent, RoundedCornerShape(12.dp))
                        .clickable { onIcon(key) }
                        .semantics { contentDescription = key },
                    contentAlignment = Alignment.Center,
                ) { Icon(vector, null, tint = if (selected) tint else colors.onSurfaceVariant) }
            }
        }
        Text("Colour", style = MaterialTheme.typography.labelLarge)
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // First swatch: the theme's own colour.
            Swatch(defaultTint, color == null, "Theme colour") { onColor(null) }
            ColorChoices.forEach { c -> Swatch(Color(c), color == c, "Colour") { onColor(c) } }
        }
    }
}

@Composable
private fun Swatch(c: Color, selected: Boolean, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(36.dp)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
            .background(c, CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
    )
}

/** For saving a theme colour as a fixed one. */
fun Color.toArgbLong(): Long = toArgb().toLong() and 0xFFFFFFFFL

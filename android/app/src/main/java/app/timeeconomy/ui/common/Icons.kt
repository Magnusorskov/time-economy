package app.timeeconomy.ui.common

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Work
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Picks an icon for an activity or reward from its name, so the lists aren't a wall of text.
 * Names are free text, so this is a keyword guess with a neutral fallback.
 */
fun iconForName(name: String, isReward: Boolean, work: Boolean = false): ImageVector {
    if (work) return Icons.Default.Work
    val n = name.lowercase()
    fun has(vararg words: String) = words.any { it in n }
    return when {
        has("code", "coding", "program", "dev") -> Icons.Default.Code
        has("study", "studying", "school", "course", "learn", "exam") -> Icons.Default.School
        has("read", "book") -> Icons.AutoMirrored.Filled.MenuBook
        has("work") -> Icons.Default.Work
        has("gym", "train", "run", "workout", "exercise", "sport") -> Icons.Default.FitnessCenter
        has("medit", "yoga", "stretch") -> Icons.Default.SelfImprovement
        has("walk", "outside", "hike") -> Icons.Default.Park
        has("draw", "paint", "design", "art") -> Icons.Default.Brush
        has("music", "guitar", "piano", "spotify") -> Icons.Default.MusicNote
        has("youtube", "video", "twitch", "tiktok") -> Icons.Default.SmartDisplay
        has("netflix", "movie", "film", "tv", "series", "hbo", "disney") -> Icons.Default.Movie
        has("brows", "web", "site", "internet") -> Icons.Default.Language
        has("game", "gaming", "steam", "play") -> Icons.Default.SportsEsports
        has("instagram", "photo") -> Icons.Default.PhotoCamera
        has("reddit", "social", "twitter", "x.com", "facebook", "chat", "discord") -> Icons.Default.Forum
        isReward -> Icons.Default.Star
        else -> Icons.Default.Timer
    }
}

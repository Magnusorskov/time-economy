package app.timeeconomy.ui.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

sealed class ManageNavIntent {
    data object Activities : ManageNavIntent()
    data object Rewards : ManageNavIntent()
    data object Grants : ManageNavIntent()
    data object Schedules : ManageNavIntent()
}

/** Static hub with no data of its own, so it has no ViewModel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageScreen(onNavigate: (ManageNavIntent) -> Unit) {
    Column {
        TopAppBar(title = { Text("Manage") })
        Entry(Icons.Default.Code, "Activities", "What earns time, and at which rate") { onNavigate(ManageNavIntent.Activities) }
        Entry(Icons.Default.CardGiftcard, "Rewards", "What spends time, and which apps and sites") { onNavigate(ManageNavIntent.Rewards) }
        Entry(Icons.Default.Today, "Daily free grants", "Free minutes each day for chosen rewards") { onNavigate(ManageNavIntent.Grants) }
        Entry(Icons.Default.Schedule, "Schedules", "Sleep blackouts and focus window caps") { onNavigate(ManageNavIntent.Schedules) }
    }
}

@Composable
private fun Entry(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(icon, contentDescription = null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
    )
}

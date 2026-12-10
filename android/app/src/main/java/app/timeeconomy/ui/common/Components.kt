package app.timeeconomy.ui.common

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        },
    )
}

/** Small uppercase label that starts a group of rows. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.overline,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
    )
}

/** The app's card: a rounded tonal surface used for every group of content. */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = shape, color = color) { Column(content = content) }
    } else {
        Surface(modifier = modifier.fillMaxWidth(), shape = shape, color = color) { Column(content = content) }
    }
}

/** An icon on a soft tinted square, used as the leading element of rows. */
@Composable
fun IconBadge(icon: ImageVector, tint: Color, size: Dp = 40.dp) {
    Box(
        Modifier.size(size).clip(MaterialTheme.shapes.small).background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.55f))
    }
}

/** One row inside an [AppCard]: badge, title, subtitle and an optional trailing element. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun CardRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    /** Show this installed app's own icon instead of [icon]. */
    appPackage: String? = null,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    val appIcon = rememberAppIcon(appPackage)
    Row(
        modifier
            .fillMaxWidth()
            .then(
                if (onClick != null || onLongClick != null) {
                    Modifier.combinedClickable(enabled = enabled, onClick = { onClick?.invoke() }, onLongClick = onLongClick)
                } else Modifier,
            )
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (appIcon != null) AppIcon(appIcon) else if (icon != null) IconBadge(icon, tint)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing?.invoke()
    }
}

/** Thin divider between rows of a card, inset to line up with the text. */
@Composable
fun RowDivider(inset: Dp = 70.dp) {
    HorizontalDivider(Modifier.padding(start = inset), color = MaterialTheme.colorScheme.outlineVariant)
}

/** Round start button in the earn or spend colour. */
@Composable
fun StartButton(color: Color, enabled: Boolean, contentDescription: String, onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = MaterialTheme.colorScheme.surface),
    ) { Icon(Icons.Default.PlayArrow, contentDescription = contentDescription) }
}

/** A labelled progress bar, e.g. "Work 5h 10m / 7h 30m". */
@Composable
fun ProgressLine(label: String, value: String, fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(
            progress = { fraction.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
            color = color,
            trackColor = color.copy(alpha = 0.15f),
            drawStopIndicator = {},
        )
    }
}

/** A short coloured note with an icon, e.g. "Sleep until 06:30". */
@Composable
fun Notice(icon: ImageVector, text: String, color: Color, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .background(color.copy(alpha = 0.12f)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun DayPicker(selected: Set<DayOfWeek>, onToggle: (DayOfWeek) -> Unit) {
    // Seven equal round buttons, so the week always fits the width.
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DayOfWeek.entries.forEach { day ->
            val on = day in selected
            Box(
                Modifier
                    .weight(1f)
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .background(if (on) colors.primary else colors.surfaceVariant)
                    .selectable(selected = on, role = Role.Checkbox, onClick = { onToggle(day) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    day.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).take(2),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (on) colors.onPrimary else colors.onSurfaceVariant,
                )
            }
        }
    }
}

/** Header of a top-level tab: a small overline above a large title, with an optional action. */
@Composable
fun PageHeader(title: String, overline: String? = null, action: @Composable (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            if (overline != null) {
                Text(overline.uppercase(), style = MaterialTheme.typography.overline, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(title, style = MaterialTheme.typography.headlineMedium)
        }
        action?.invoke()
    }
}

/** A small rounded tag, e.g. "Expire Mon 00:00". */
@Composable
fun Pill(text: String, color: Color, icon: ImageVector? = null) {
    Row(
        Modifier.clip(CircleShape).background(color.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        CoinText(text, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

/** Standard padding for the content of a scrolling screen made of cards. */
val ScreenPadding = Modifier.padding(horizontal = 16.dp)

/** Extended "Add …" button used on list screens. */
@Composable
fun AddFab(label: String, onClick: () -> Unit) {
    androidx.compose.material3.ExtendedFloatingActionButton(
        onClick = onClick,
        icon = { Icon(Icons.Default.Add, contentDescription = null) },
        text = { Text(label) },
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    )
}

/** Muted explanatory text under a card. */
@Composable
fun ListHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
    )
}

/**
 * Points per minute as a small coin badge: "+1.5 /min" for earning, "3 /min" for spending.
 * [milliPerMinute] uses the ledger's milli-points.
 */
@Composable
fun RateChip(milliPerMinute: Int, earning: Boolean, modifier: Modifier = Modifier) {
    // Nothing to show for an activity that earns no points, like Work.
    if (milliPerMinute <= 0) return
    val color = if (earning) MaterialTheme.colorScheme.earn else MaterialTheme.colorScheme.spend
    val value = java.math.BigDecimal(milliPerMinute).movePointLeft(3).stripTrailingZeros().toPlainString()
    Row(
        modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.12f))
            .padding(start = 4.dp, end = 8.dp, top = 3.dp, bottom = 3.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = (if (earning) "Earns " else "Costs ") + "$value points per minute"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // A small coin: a filled disc with a thin inner ring.
        Coin(color, Modifier.size(14.dp))
        Text(
            (if (earning) "+" else "") + value,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = color,
        )
        Text("/min", style = MaterialTheme.typography.labelSmall, color = color.copy(alpha = 0.75f))
    }
}

/**
 * Shows [message] once as a snackbar (points drawn as the coin), then reports it shown.
 * With [actionLabel], the snackbar offers that action (e.g. Undo) and calls [onAction].
 */
@androidx.compose.runtime.Composable
fun CoinSnackbar(
    message: String?,
    onShown: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    /** Called when it closes without the action. */
    onDismissed: () -> Unit = {},
    /** Shows again when this changes, even with the same text. */
    key: Any? = message,
) {
    val host = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() }
    androidx.compose.runtime.LaunchedEffect(key) {
        if (message == null) return@LaunchedEffect
        val result = host.showSnackbar(message, actionLabel = actionLabel, duration = if (actionLabel != null) androidx.compose.material3.SnackbarDuration.Long else androidx.compose.material3.SnackbarDuration.Short)
        if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) onAction() else onDismissed()
        onShown()
    }
    androidx.compose.material3.SnackbarHost(host, modifier.padding(16.dp)) { data ->
        androidx.compose.material3.Snackbar(
            action = data.visuals.actionLabel?.let { label ->
                { androidx.compose.material3.TextButton(onClick = { data.performAction() }) { Text(label, color = MaterialTheme.colorScheme.inversePrimary) } }
            },
        ) { CoinText(data.visuals.message, color = MaterialTheme.colorScheme.inverseOnSurface, ring = MaterialTheme.colorScheme.inverseSurface) }
    }
}

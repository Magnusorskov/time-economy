package app.timeeconomy.ui.common

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import sh.calvin.reorderable.ReorderableColumn

/**
 * A card of rows that works like the home screen: long-press a row to pick it up, drag it to
 * its new place and let go. [onMove] gets the old and new index once the row is dropped.
 * [row] must put the given handle modifier on the row so the long press starts the drag.
 */
@Composable
fun <T> ReorderableCard(
    items: List<T>,
    key: (T) -> Any,
    onMove: (from: Int, to: Int) -> Unit,
    modifier: Modifier = ScreenPadding,
    row: @Composable (item: T, handle: Modifier) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    AppCard(modifier) {
        ReorderableColumn(
            list = items,
            onSettle = { from, to -> if (from != to) onMove(from, to) },
            onMove = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
        ) { i, item, dragging ->
            key(key(item)) {
                ReorderableItem {
                    val lift by animateDpAsState(if (dragging) 8.dp else 0.dp, label = "lift")
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shadowElevation = lift,
                        shape = if (dragging) MaterialTheme.shapes.medium else RectangleShape,
                    ) {
                        Column {
                            if (i > 0) RowDivider()
                            row(
                                item,
                                Modifier.longPressDraggableHandle(
                                    onDragStarted = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One quiet line under a reorderable list. */
@Composable
fun DragHint(text: String = "Press and hold to drag into a new order") {
    androidx.compose.material3.Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = androidx.compose.ui.Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

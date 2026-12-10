package app.timeeconomy.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.formatPoints
import app.timeeconomy.service.SessionController
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun economy(): EconomyRepository
    fun controller(): SessionController
    fun appearance(): app.timeeconomy.data.AppearanceRepository
}

internal fun Context.widgetDeps(): WidgetEntryPoint =
    EntryPointAccessors.fromApplication(applicationContext, WidgetEntryPoint::class.java)

/** What the widget and the quick-settings tile show. */
data class WidgetInfo(
    val points: String,
    /** e.g. "Coding · since 11:40"; null when nothing runs. */
    val running: String? = null,
    /** The running session is an activity (so Stop applies to it). */
    val runningName: String? = null,
    /** e.g. "Start Coding"; null while something runs or nothing was used yet. */
    val startLabel: String? = null,
)

private val TIME = DateTimeFormatter.ofPattern("HH:mm")

internal fun widgetInfo(live: EconomyRepository.Live?, controller: SessionController): WidgetInfo {
    if (live == null) return WidgetInfo(points = "–")
    val snap = live.snapshot
    val config = live.economy.config
    val active = snap.active?.session
    val name = active?.let {
        if (it.kind == SessionKind.ACTIVITY) config.activity(it.targetId)?.name else config.reward(it.targetId)?.name
    }
    return WidgetInfo(
        points = formatPoints(snap.points),
        running = name?.let { "$it · since ${active.start.atZone(live.economy.zone).toLocalTime().format(TIME)}" },
        runningName = name,
        startLabel = if (active == null) controller.lastActivity()?.let { "Start ${it.name}" } else null,
    )
}

/**
 * The home-screen widgets: four looks to pick from in the widget list (Soft, Night, Bar, Ring).
 * Each follows the app's palette and light/dark setting, and adapts to its size.
 */
abstract class ThemedWidget : GlanceAppWidget() {
    // Exact: layouts and the ring are sized to the widget's real size.
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val deps = context.widgetDeps()
        val controller = deps.controller()
        // Only redraw when something shown changes (the timer ticks by itself).
        val model = deps.economy().live.map { widgetModel(it, controller.lastActivity()) }.distinctUntilChanged()
        val first = widgetModel(deps.economy().live.value, controller.lastActivity())
        provideContent {
            val m by model.collectAsState(first)
            val appearance by deps.appearance().appearance.collectAsState()
            Content(context, m, WColors(appearance))
        }
    }

    @Composable
    abstract fun Content(context: Context, m: WModel, c: WColors)

}

/** A: Soft hero. Kept under the original receiver, so a widget already on the home screen stays. */
class TimeWidget : ThemedWidget() {
    @Composable
    override fun Content(context: Context, m: WModel, c: WColors) = SoftContent(context, m, c)

    companion object {
        /** Redraws every Time Economy widget. */
        suspend fun refresh(context: Context) {
            TimeWidget().updateAll(context)
            NightWidget().updateAll(context)
            BarWidget().updateAll(context)
            RingWidget().updateAll(context)
        }
    }
}

class NightWidget : ThemedWidget() {
    @Composable
    override fun Content(context: Context, m: WModel, c: WColors) = NightContent(context, m, c)
}

class BarWidget : ThemedWidget() {
    @Composable
    override fun Content(context: Context, m: WModel, c: WColors) = BarContent(context, m, c)
}

class RingWidget : ThemedWidget() {
    @Composable
    override fun Content(context: Context, m: WModel, c: WColors) = RingContent(context, m, c)
}

class StopAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        context.widgetDeps().controller().stop()
        TimeWidget.refresh(context)
    }
}

class StartLastAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val controller = context.widgetDeps().controller()
        controller.lastActivity()?.let { controller.startActivity(it.id) }
        TimeWidget.refresh(context)
    }
}

class TimeWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TimeWidget()
}

class NightWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NightWidget()
}

class BarWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BarWidget()
}

class RingWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RingWidget()
}

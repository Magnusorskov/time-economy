package app.timeeconomy.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.ButtonDefaults
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.action.actionStartActivity
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import app.timeeconomy.MainActivity
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.formatPoints
import app.timeeconomy.service.SessionController
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.time.format.DateTimeFormatter

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun economy(): EconomyRepository
    fun controller(): SessionController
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

/** Home-screen widget: points, what's running, and Start last activity / Stop. */
class TimeWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val deps = context.widgetDeps()
        provideContent {
            val live by deps.economy().live.collectAsState()
            Content(widgetInfo(live, deps.controller()))
        }
    }

    companion object {
        suspend fun refresh(context: Context) = TimeWidget().updateAll(context)
    }
}

// Mint's accents (the app's default theme), light and dark.
private val Earn = ColorProvider(day = Color(0xFF0B7A55), night = Color(0xFF3DDC97))
private val Ground = ColorProvider(day = Color(0xFFF4F6F8), night = Color(0xFF15191E))
private val TextMain = ColorProvider(day = Color(0xFF15191E), night = Color(0xFFF4F6F8))
private val TextMuted = ColorProvider(day = Color(0xFF5D6670), night = Color(0xFFA8B0B8))
private val OnEarn = ColorProvider(day = Color.White, night = Color(0xFF0B1F16))

@Composable
private fun Content(info: WidgetInfo) {
    Column(
        GlanceModifier.fillMaxSize().background(Ground).cornerRadius(20.dp).padding(14.dp)
            .clickable(actionStartActivity<MainActivity>()),
    ) {
        Text(info.points.removeSuffix(" pts"), style = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Earn))
        Text("points", style = TextStyle(fontSize = 12.sp, color = TextMuted))
        Spacer(GlanceModifier.defaultWeight())
        info.running?.let { Text(it, style = TextStyle(fontSize = 13.sp, color = TextMain), maxLines = 1) }
        val colors = ButtonDefaults.buttonColors(backgroundColor = Earn, contentColor = OnEarn)
        when {
            info.running != null -> Button("Stop", actionRunCallback<StopAction>(), GlanceModifier.fillMaxWidth().padding(top = 6.dp), colors = colors)
            info.startLabel != null -> Button(info.startLabel, actionRunCallback<StartLastAction>(), GlanceModifier.fillMaxWidth(), colors = colors, maxLines = 1)
        }
    }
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

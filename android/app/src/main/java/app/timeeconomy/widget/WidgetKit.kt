package app.timeeconomy.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.layout.height
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import app.timeeconomy.R
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.formatMinutes
import app.timeeconomy.formatPoints
import app.timeeconomy.ui.common.Appearance
import app.timeeconomy.ui.common.DarkMode
import app.timeeconomy.ui.common.iconFor

// ---- what the widgets show ---------------------------------------------------------------------

/** An activity or reward as a widget shows it. */
data class WItem(val id: String, val name: String, val icon: ImageVector, val color: Color?)

/** The running session. Times are wall-clock millis, so the model only changes when something does. */
data class WRun(
    val kind: SessionKind,
    val item: WItem,
    /** Running activity: elapsed = now - [anchor]. */
    val anchor: Long,
    /** Paused activity: the frozen running time. */
    val pausedElapsed: Long?,
    /** Reward: when it must stop. */
    val stopAt: Long?,
    val earned: Long,
    /** Whole minutes run, so ring progress redraws once a minute. */
    val minutes: Long,
) {
    val paused: Boolean get() = pausedElapsed != null
    /** What the widget calls it: the name, or "Paused" while paused. */
    val title: String get() = if (paused) "Paused" else item.name
    val isReward: Boolean get() = kind == SessionKind.REWARD
}

data class WModel(
    val points: Long = 0,
    val weeklyReset: Boolean = false,
    /** Activities in the user's order (archived and unused Work left out). */
    val activities: List<WItem> = emptyList(),
    /** The activity used last, for one-tap start. */
    val last: WItem? = null,
    val run: WRun? = null,
    /** Rewards with time that can be used now: name and millis. */
    val rewards: List<Pair<WItem, Long>> = emptyList(),
    val workDay: Boolean = false,
    val workLeft: Long = 0,
    val workFraction: Float = 0f,
    val productiveFraction: Float = 0f,
    val showProductive: Boolean = false,
)

internal fun widgetModel(live: EconomyRepository.Live?, last: app.timeeconomy.core.Activity?): WModel {
    if (live == null) return WModel()
    val e = live.economy
    val snap = live.snapshot
    val config = e.config
    val rules = config.rules
    fun item(a: app.timeeconomy.core.Activity) = WItem(a.id, a.name, iconFor(a.style, a.name, isReward = false, work = a.work), a.style.color?.let { Color(it) })
    val activities = config.activities
        .filter { !it.archived && !(it.work && rules.workMinutesInWeek(false) + rules.workMinutesInWeek(true) == 0) }
        .sortedBy { it.style.position }
        .map(::item)
    val run = snap.active?.let { a ->
        val s = a.session
        val wi = if (s.kind == SessionKind.ACTIVITY) {
            config.activity(s.targetId)?.let(::item) ?: WItem(s.targetId, "Activity", iconFor(app.timeeconomy.core.Style(), "", false), null)
        } else {
            val r = config.reward(s.targetId)
            WItem(s.targetId, r?.name ?: "Reward", iconFor(r?.style ?: app.timeeconomy.core.Style(), r?.name ?: "", true), r?.style?.color?.let { Color(it) })
        }
        val elapsed = a.soFar.durationMillis
        WRun(
            kind = s.kind, item = wi,
            anchor = s.start.toEpochMilli() + s.pausedMillis,
            pausedElapsed = if (s.paused) elapsed else null,
            stopAt = a.mustStopAt?.toEpochMilli(),
            earned = a.soFar.earnedPoints,
            minutes = elapsed / 60_000,
        )
    }
    val u = snap.unlock
    return WModel(
        points = snap.points,
        weeklyReset = rules.weeklyReset,
        activities = activities,
        last = last?.let(::item) ?: activities.firstOrNull(),
        run = run,
        rewards = config.rewards.filter { !it.archived }.sortedBy { it.style.position }.mapNotNull { r ->
            val left = e.spendable(r.id, snap) + snap.credit(r.id)
            if (left < 60_000) null else WItem(r.id, r.name, iconFor(r.style, r.name, true), r.style.color?.let { Color(it) }) to left
        },
        workDay = u.workDay,
        workLeft = u.workLeftMillis,
        workFraction = if (u.workNeededMillis <= 0) 1f else (u.workMillis.toFloat() / u.workNeededMillis).coerceIn(0f, 1f),
        productiveFraction = if (u.productiveNeededMillis <= 0) 1f else (u.productiveMillis.toFloat() / u.productiveNeededMillis).coerceIn(0f, 1f),
        showProductive = u.productiveNeededMillis > 0,
    )
}

/** "6", the balance without the unit (the coin is drawn next to it). */
internal fun pointsText(milli: Long) = formatPoints(milli).removeSuffix(" pts")

internal fun workLeftText(m: WModel): String? = when {
    !m.workDay -> null
    m.workLeft <= 0 -> "Work done"
    else -> "${formatMinutes(m.workLeft)} work left"
}

// ---- colours ------------------------------------------------------------------------------------

/** The app's theme for a widget: the user's palette, and light/dark as set in the app. */
class WColors(val appearance: Appearance) {
    private val p = appearance.palette
    private val b = appearance.background
    private val mode = appearance.mode

    /** Light/dark pair: follows the system, or is fixed when the app's mode is set. */
    fun pick(light: Color, dark: Color): ColorProvider = when (mode) {
        DarkMode.SYSTEM -> androidx.glance.color.ColorProvider(day = light, night = dark)
        DarkMode.LIGHT -> ColorProvider(light)
        DarkMode.DARK -> ColorProvider(dark)
    }
    fun fixed(c: Color): ColorProvider = ColorProvider(c)

    /** For views outside Glance (the live timer): (light, dark). */
    fun pair(light: Color, dark: Color): Pair<Color, Color> = when (mode) {
        DarkMode.SYSTEM -> light to dark
        DarkMode.LIGHT -> light to light
        DarkMode.DARK -> dark to dark
    }

    val earnL = p.earnLight
    val earnD = p.earnDark
    val spendL = p.spendLight
    val spendD = p.spendDark
    val nightL = p.nightLight
    val nightD = p.nightDark
    val earnContainerL = lerp(Color.White, p.earnLight, 0.16f)
    val earnContainerD = lerp(DARK_BASE, p.earnDark, 0.28f)
    val spendContainerL = lerp(Color.White, p.spendLight, 0.16f)
    val spendContainerD = lerp(DARK_BASE, p.spendDark, 0.28f)
    val onEarnContainerL = lerp(Color.Black, p.earnLight, 0.55f)
    val onEarnContainerD = lerp(Color.White, p.earnDark, 0.3f)
    val onSpendContainerL = lerp(Color.Black, p.spendLight, 0.55f)
    val onSpendContainerD = lerp(Color.White, p.spendDark, 0.3f)
    val cardL = b.card
    val cardD = Color(0xFF181C21)
    val textL = b.text
    val textD = Color(0xFFE4E8EC)
    val lineL = b.line
    val lineD = Color(0xFF2A3036)

    val earn get() = pick(earnL, earnD)
    val onEarn get() = pick(Color.White, DARK_BASE)
    val earnContainer get() = pick(earnContainerL, earnContainerD)
    val onEarnContainer get() = pick(onEarnContainerL, onEarnContainerD)
    val spend get() = pick(spendL, spendD)
    val onSpend get() = pick(Color.White, DARK_BASE)
    val spendContainer get() = pick(spendContainerL, spendContainerD)
    val onSpendContainer get() = pick(onSpendContainerL, onSpendContainerD)
    val card get() = pick(cardL, cardD)
    val text get() = pick(textL, textD)
    val night get() = pick(nightL, nightD)

    companion object {
        val DARK_BASE = Color(0xFF0E1114)
    }
}

// ---- drawn bitmaps (Glance has no Canvas): white shapes, tinted where they're used -------------

private object Bitmaps {
    private val cache = HashMap<String, Bitmap>()

    fun get(key: String, px: Int, draw: (Canvas, Int) -> Unit): Bitmap = synchronized(cache) {
        cache.getOrPut("$key@$px") {
            Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), px) }
        }
    }
}

private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }

/** The points coin (as in the app): a disc with a thin ring cut out, so the background shows through. */
internal fun coinBitmap(px: Int = 96): Bitmap = Bitmaps.get("coin", px) { c, s ->
    c.drawCircle(s / 2f, s / 2f, s / 2f, white)
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = s * 0.085f
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    c.drawCircle(s / 2f, s / 2f, s * 0.285f, ring)
}

/** A Material icon drawn into a bitmap. */
internal fun iconBitmap(icon: ImageVector, px: Int = 96): Bitmap = Bitmaps.get("icon:${icon.name}", px) { c, s ->
    c.save()
    c.scale(s / icon.viewportWidth, s / icon.viewportHeight)
    fun draw(g: VectorGroup) {
        for (node in g) when (node) {
            is VectorPath -> {
                val path = PathParser().addPathNodes(node.pathData).toPath().asAndroidPath()
                path.fillType = if (node.pathFillType == PathFillType.EvenOdd) android.graphics.Path.FillType.EVEN_ODD else android.graphics.Path.FillType.WINDING
                c.drawPath(path, white)
            }
            is VectorGroup -> draw(node)
        }
    }
    draw(icon.root)
    c.restore()
}

/** A progress ring: [fraction] of a circle from 12 o'clock, round ends. Full circle for the track. */
internal fun ringBitmap(fraction: Float, stroke: Float, px: Int = 240, alpha: Int = 255): Bitmap {
    val f = (fraction * 100).toInt().coerceIn(0, 100)
    // A see-through ring has its alpha drawn in: a tint keeps the bitmap's alpha, not the colour's.
    return Bitmaps.get("ring:$f:$stroke:$alpha", px) { c, s ->
        if (f == 0) return@get
        val w = s * stroke
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            this.alpha = alpha
            style = Paint.Style.STROKE
            strokeWidth = w
            strokeCap = Paint.Cap.ROUND
        }
        val r = RectF(w / 2, w / 2, s - w / 2, s - w / 2)
        if (f == 100) c.drawOval(r, paint) else c.drawArc(r, -90f, 360f * f / 100, false, paint)
    }
}

// ---- small building blocks ---------------------------------------------------------------------

@Composable
internal fun Tinted(bitmap: Bitmap, size: Dp, tint: ColorProvider, modifier: GlanceModifier = GlanceModifier, description: String? = null) {
    Image(ImageProvider(bitmap), description, modifier.size(size), colorFilter = ColorFilter.tint(tint))
}

@Composable
internal fun Coin(size: Dp, tint: ColorProvider) = Tinted(coinBitmap(), size, tint, description = "points")

/** "6 ◎": the balance with the coin after it. */
@Composable
internal fun Points(milli: Long, fontSize: TextUnit, color: ColorProvider, modifier: GlanceModifier = GlanceModifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(pointsText(milli), style = TextStyle(fontSize = fontSize, fontWeight = FontWeight.Bold, color = color), maxLines = 1)
        Spacer(GlanceModifier.width((fontSize.value * 0.18f).dp))
        Coin((fontSize.value * 0.55f).dp, color)
    }
}

/** "+23 ◎" */
@Composable
internal fun Earned(milli: Long, fontSize: TextUnit, color: ColorProvider, prefix: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$prefix+${pointsText(milli)}", style = TextStyle(fontSize = fontSize, fontWeight = FontWeight.Medium, color = color), maxLines = 1)
        Spacer(GlanceModifier.width(4.dp))
        Coin((fontSize.value * 0.85f).dp, color)
    }
}

/** A round icon button. */
@Composable
internal fun RoundButton(icon: ImageVector, description: String, action: Action, bg: ColorProvider, fg: ColorProvider, size: Dp = 44.dp) {
    Box(
        GlanceModifier.size(size).cornerRadius(size / 2).background(bg).clickable(action),
        contentAlignment = Alignment.Center,
    ) {
        Tinted(iconBitmap(icon), size * 0.45f, fg, description = description)
    }
}

/** Pause/Resume and Stop for a running activity; Stop only for a reward. */
@Composable
internal fun RunButtons(
    run: WRun, pauseBg: ColorProvider, pauseFg: ColorProvider, stopBg: ColorProvider, stopFg: ColorProvider,
    size: Dp = 44.dp, gap: Dp = 8.dp, stopOnly: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!run.isReward && !stopOnly) {
            if (run.paused) {
                RoundButton(Icons.Default.PlayArrow, "Resume", actionRunCallback<ResumeAction>(), pauseBg, pauseFg, size)
            } else {
                RoundButton(Icons.Default.Pause, "Pause", actionRunCallback<PauseAction>(), pauseBg, pauseFg, size)
            }
            Spacer(GlanceModifier.width(gap))
        }
        RoundButton(Icons.Default.Stop, "Stop", actionRunCallback<StopAction>(), stopBg, stopFg, size)
    }
}

/**
 * The live timer: counts up for an activity (frozen while paused), down for a reward. A real
 * Chronometer, so it ticks without the widget being redrawn. [color] is (light, dark).
 */
@Composable
internal fun LiveTimer(context: Context, run: WRun, fontSize: TextUnit, color: Pair<Color, Color>, modifier: GlanceModifier = GlanceModifier) {
    val views = RemoteViews(context.packageName, R.layout.widget_chrono)
    val now = System.currentTimeMillis()
    val realtime = SystemClock.elapsedRealtime()
    if (run.stopAt != null) {
        views.setChronometer(R.id.chrono, realtime + (run.stopAt - now).coerceAtLeast(0), null, run.stopAt > now)
        views.setChronometerCountDown(R.id.chrono, true)
    } else {
        val elapsed = run.pausedElapsed ?: (now - run.anchor)
        views.setChronometer(R.id.chrono, realtime - elapsed.coerceAtLeast(0), null, !run.paused)
    }
    views.setTextViewTextSize(R.id.chrono, TypedValue.COMPLEX_UNIT_SP, fontSize.value)
    if (Build.VERSION.SDK_INT >= 31 && color.first != color.second) {
        views.setColorInt(R.id.chrono, "setTextColor", color.first.toArgb(), color.second.toArgb())
    } else {
        views.setTextColor(R.id.chrono, color.first.toArgb())
    }
    // The view inside doesn't size itself to its text, so give it the size of the digits it
    // shows: "12:34", or "1:23:45" from an hour on (tabular figures are all the same width).
    val span = if (run.stopAt != null) run.stopAt - now else run.pausedElapsed ?: (now - run.anchor)
    val chars = if (span >= 3_600_000) 7 else 5
    val width = (fontSize.value * 0.6f * chars + 4).dp
    val height = (fontSize.value * 1.22f).dp
    AndroidRemoteViews(views, modifier.width(width).height(height))
}

internal fun startAction(id: String): Action = actionRunCallback<StartActivityAction>(actionParametersOf(ActivityKey to id))

// ---- actions ------------------------------------------------------------------------------------

internal val ActivityKey = ActionParameters.Key<String>("activityId")

class StartActivityAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[ActivityKey] ?: return
        context.widgetDeps().controller().startActivity(id)
        TimeWidget.refresh(context)
    }
}

class PauseAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        context.widgetDeps().controller().pause()
        TimeWidget.refresh(context)
    }
}

class ResumeAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        context.widgetDeps().controller().resume()
        TimeWidget.refresh(context)
    }
}

/** The Ring widget's tap: stops what runs, or starts the last activity. */
class ToggleLastAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val controller = context.widgetDeps().controller()
        val running = context.widgetDeps().economy().live.value?.snapshot?.active
        if (running != null) controller.stop() else controller.lastActivity()?.let { controller.startActivity(it.id) }
        TimeWidget.refresh(context)
    }
}

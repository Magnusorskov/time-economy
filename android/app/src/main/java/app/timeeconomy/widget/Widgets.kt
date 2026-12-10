package app.timeeconomy.widget

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.timeeconomy.MainActivity
import app.timeeconomy.formatMinutes

// Size classes (see ThemedWidget.sizeMode).
private class Shape(val tiny: Boolean, val narrow: Boolean, val short: Boolean, val tall: Boolean)

@Composable
private fun shape(): Shape {
    val s = LocalSize.current
    return Shape(tiny = s.width < 110.dp, narrow = s.width < 220.dp, short = s.height < 100.dp, tall = s.height >= 170.dp)
}

/** The widget's own surface: the system corner radius, and a tap opens the app. */
@Composable
private fun Surface(bg: ColorProvider?, padding: Dp, content: @Composable () -> Unit) {
    var mod = GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(android.R.dimen.system_app_widget_background_radius)
    if (bg != null) mod = mod.background(bg)
    Box(mod.padding(padding).clickable(actionStartActivity<MainActivity>()), contentAlignment = Alignment.Center) { content() }
}

/** A quick-start pill: icon and name. */
@Composable
private fun Chip(item: WItem, bg: ColorProvider, fg: ColorProvider, modifier: GlanceModifier = GlanceModifier) {
    Row(
        modifier.height(36.dp).cornerRadius(18.dp).background(bg).padding(horizontal = 12.dp).clickable(startAction(item.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Tinted(iconBitmap(item.icon), 16.dp, fg)
        Spacer(GlanceModifier.width(6.dp))
        Text(item.name, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = fg), maxLines = 1)
    }
}

private val translucentWhite = Color.White.copy(alpha = 0.22f)
private val translucentDark = WColors.DARK_BASE.copy(alpha = 0.16f)

// ================================================================================================
// A · Soft hero: the Today card's look. Tinted when idle, filled with the accent while running.
// ================================================================================================

@Composable
fun SoftContent(context: Context, m: WModel, c: WColors) {
    val sh = shape()
    val run = m.run
    if (run == null) {
        Surface(c.earnContainer, if (sh.short || sh.tiny) 10.dp else 16.dp) { SoftIdle(m, c, sh) }
        return
    }
    val bg = if (run.isReward) c.spend else c.earn
    val fg = if (run.isReward) c.onSpend else c.onEarn
    val accentL = if (run.isReward) c.spendL else c.earnL
    val accentD = if (run.isReward) c.spendD else c.earnD
    val timerColor = c.pair(Color.White, WColors.DARK_BASE)
    val pauseBg = c.pick(translucentWhite, translucentDark)
    val stopFg = c.pick(accentL, accentD)
    Surface(bg, if (sh.short || sh.tiny) 10.dp else 16.dp) {
        when {
            sh.tiny -> LiveTimer(context, run, 18.sp, timerColor)
            sh.short -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(GlanceModifier.width(6.dp))
                LiveTimer(context, run, 22.sp, timerColor)
                if (!sh.narrow) {
                    Spacer(GlanceModifier.width(10.dp))
                    RunLabel(run, fg, 13.sp)
                }
                Spacer(GlanceModifier.defaultWeight())
                RunButtons(run, pauseBg, fg, fg, stopFg, size = 36.dp, gap = 6.dp, stopOnly = sh.narrow)
            }
            sh.narrow -> Column(GlanceModifier.fillMaxSize()) {
                Text(run.title, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = fg), maxLines = 1)
                LiveTimer(context, run, 28.sp, timerColor)
                Spacer(GlanceModifier.defaultWeight())
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (!run.isReward) Earned(run.earned, 13.sp, fg)
                    Spacer(GlanceModifier.defaultWeight())
                    RunButtons(run, pauseBg, fg, fg, stopFg, size = 36.dp, gap = 6.dp)
                }
            }
            else -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    Text(run.title, style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = fg), maxLines = 1)
                    Spacer(GlanceModifier.height(2.dp))
                    LiveTimer(context, run, if (sh.tall) 44.sp else 38.sp, timerColor)
                    Spacer(GlanceModifier.height(4.dp))
                    if (run.isReward) {
                        Text("left", style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = fg))
                    } else {
                        Earned(run.earned, 13.sp, fg)
                    }
                }
                RunButtons(run, pauseBg, fg, fg, stopFg)
            }
        }
    }
}

/** "Coding · +23 ◎" or "YouTube · left". */
@Composable
private fun RunLabel(run: WRun, color: ColorProvider, size: androidx.compose.ui.unit.TextUnit) {
    if (run.isReward) {
        Text("${run.item.name} · left", style = TextStyle(fontSize = size, fontWeight = FontWeight.Medium, color = color), maxLines = 1)
    } else {
        Earned(run.earned, size, color, prefix = "${run.title} · ")
    }
}

@Composable
private fun SoftIdle(m: WModel, c: WColors, sh: Shape) {
    val start = m.last
    when {
        sh.tiny -> Points(m.points, 24.sp, c.earn)
        sh.short -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(GlanceModifier.width(6.dp))
            Points(m.points, 26.sp, c.earn)
            Spacer(GlanceModifier.defaultWeight())
            if (start != null) {
                if (sh.narrow) {
                    RoundButton(Icons.Default.PlayArrow, "Start ${start.name}", startAction(start.id), c.earn, c.onEarn, 36.dp)
                } else {
                    Chip(start, c.earn, c.onEarn)
                }
            }
        }
        else -> Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Points(m.points, if (sh.narrow) 34.sp else 42.sp, c.earn)
                Spacer(GlanceModifier.defaultWeight())
                if (!sh.narrow && m.weeklyReset) {
                    Text("Resets Monday", style = TextStyle(fontSize = 12.sp, color = c.onEarnContainer), maxLines = 1)
                }
            }
            Spacer(GlanceModifier.defaultWeight())
            when {
                sh.narrow -> start?.let { Chip(it, c.earn, c.onEarn, GlanceModifier.fillMaxWidth()) }
                sh.tall -> ActivityList(m, c, rows = 3)
                else -> ChipRow(m, c)
            }
        }
    }
}

/** Up to three quick-start chips; the first is filled. */
@Composable
private fun ChipRow(m: WModel, c: WColors) {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        m.activities.take(3).forEachIndexed { i, a ->
            if (i > 0) Spacer(GlanceModifier.width(8.dp))
            if (i == 0) Chip(a, c.earn, c.onEarn) else Chip(a, c.card, c.onEarnContainer)
        }
    }
}

/** The tall layout: activities with play buttons, and reward time left. */
@Composable
private fun ActivityList(m: WModel, c: WColors, rows: Int) {
    Column(GlanceModifier.fillMaxWidth()) {
        m.activities.take(rows).forEachIndexed { i, a ->
            if (i > 0) Spacer(GlanceModifier.height(6.dp))
            Row(
                GlanceModifier.fillMaxWidth().height(36.dp).cornerRadius(18.dp).background(c.card).padding(start = 12.dp, end = 3.dp)
                    .clickable(startAction(a.id)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tinted(iconBitmap(a.icon), 16.dp, a.color?.let { c.fixed(it) } ?: c.earn)
                Spacer(GlanceModifier.width(8.dp))
                Text(a.name, GlanceModifier.defaultWeight(), style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.text), maxLines = 1)
                RoundButton(Icons.Default.PlayArrow, "Start ${a.name}", startAction(a.id), c.earn, c.onEarn, 30.dp)
            }
        }
        m.rewards.firstOrNull()?.let { (r, left) ->
            Spacer(GlanceModifier.height(6.dp))
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Tinted(iconBitmap(r.icon), 14.dp, c.spend)
                Spacer(GlanceModifier.width(6.dp))
                Text("${r.name} · ${formatMinutes(left)} left", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.onSpendContainer), maxLines = 1)
            }
        }
    }
}

// ================================================================================================
// B · Night glass: dark and see-through, icon buttons instead of words.
// ================================================================================================

private val Glass = Color(0xB8101614)
private val GlassText = Color(0xFFEAF7F0)
private val GlassButton = Color.White.copy(alpha = 0.12f)

@Composable
fun NightContent(context: Context, m: WModel, c: WColors) {
    val sh = shape()
    val accent = c.fixed(if (m.run?.isReward == true) c.spendD else c.earnD)
    val accentColor = if (m.run?.isReward == true) c.spendD else c.earnD
    val text = c.fixed(GlassText)
    val onAccent = c.fixed(Color(0xFF10201A))
    val button = c.fixed(GlassButton)
    val run = m.run
    Surface(c.fixed(Glass), if (sh.short || sh.tiny) 10.dp else 16.dp) {
        if (run == null) {
            when {
                sh.tiny -> Points(m.points, 24.sp, accent)
                sh.short || sh.narrow -> {
                    val content: @Composable () -> Unit = {
                        Points(m.points, if (sh.short) 26.sp else 34.sp, accent)
                    }
                    if (sh.short) {
                        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            Spacer(GlanceModifier.width(6.dp))
                            content()
                            Spacer(GlanceModifier.defaultWeight())
                            if (sh.narrow) {
                                m.last?.let { RoundButton(Icons.Default.PlayArrow, "Start ${it.name}", startAction(it.id), accent, onAccent, 36.dp) }
                            } else {
                                IconButtons(m, accent, onAccent, button, text, 36.dp)
                            }
                        }
                    } else {
                        Column(GlanceModifier.fillMaxSize()) {
                            content()
                            Spacer(GlanceModifier.defaultWeight())
                            m.last?.let { RoundButton(Icons.Default.PlayArrow, "Start ${it.name}", startAction(it.id), accent, onAccent, 48.dp) }
                        }
                    }
                }
                else -> Column(GlanceModifier.fillMaxSize()) {
                    Points(m.points, if (sh.tall) 56.sp else 42.sp, accent)
                    Spacer(GlanceModifier.defaultWeight())
                    IconButtons(m, accent, onAccent, button, text, if (sh.tall) 52.dp else 48.dp, labels = sh.tall)
                    if (sh.tall) {
                        m.rewards.firstOrNull()?.let { (r, left) ->
                            Spacer(GlanceModifier.height(10.dp))
                            Text("${r.name} · ${formatMinutes(left)} left", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.fixed(c.spendD)), maxLines = 1)
                        }
                    }
                }
            }
            return@Surface
        }
        val timer = GlassText to GlassText
        when {
            sh.tiny -> LiveTimer(context, run, 18.sp, timer)
            sh.short -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(GlanceModifier.width(6.dp))
                LiveTimer(context, run, 22.sp, timer)
                Spacer(GlanceModifier.defaultWeight())
                RunButtons(run, button, text, accent, onAccent, size = 36.dp, gap = 6.dp, stopOnly = sh.narrow)
            }
            sh.narrow -> Column(GlanceModifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(run.item, accentColor, 32.dp)
                    Spacer(GlanceModifier.width(8.dp))
                    LiveTimer(context, run, 24.sp, timer)
                }
                Spacer(GlanceModifier.defaultWeight())
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (!run.isReward) Earned(run.earned, 13.sp, accent)
                    Spacer(GlanceModifier.defaultWeight())
                    RunButtons(run, button, text, accent, onAccent, size = 36.dp, gap = 6.dp)
                }
            }
            else -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                IconTile(run.item, accentColor, 44.dp)
                Spacer(GlanceModifier.width(12.dp))
                Column(GlanceModifier.defaultWeight()) {
                    LiveTimer(context, run, 30.sp, timer)
                    Spacer(GlanceModifier.height(2.dp))
                    RunLabel(run, accent, 13.sp)
                }
                RunButtons(run, button, text, accent, onAccent)
            }
        }
    }
}

/** Round start buttons for the first activities; the first is filled. */
@Composable
private fun IconButtons(m: WModel, accent: ColorProvider, onAccent: ColorProvider, button: ColorProvider, text: ColorProvider, size: Dp, labels: Boolean = false) {
    Row(verticalAlignment = Alignment.Top) {
        m.activities.take(4).forEachIndexed { i, a ->
            if (i > 0) Spacer(GlanceModifier.width(if (labels) 6.dp else 10.dp))
            if (labels) {
                Column(GlanceModifier.width(size + 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    RoundButton(a.icon, "Start ${a.name}", startAction(a.id), if (i == 0) accent else button, if (i == 0) onAccent else text, size)
                    Spacer(GlanceModifier.height(6.dp))
                    Text(a.name, style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = text), maxLines = 1)
                }
            } else {
                RoundButton(a.icon, "Start ${a.name}", startAction(a.id), if (i == 0) accent else button, if (i == 0) onAccent else text, size)
            }
        }
    }
}

@Composable
private fun IconTile(item: WItem, accent: Color, size: Dp) {
    Box(
        GlanceModifier.size(size).cornerRadius(size * 0.32f).background(ColorProvider(accent.copy(alpha = 0.18f))),
        contentAlignment = Alignment.Center,
    ) {
        Tinted(iconBitmap(item.icon), size * 0.48f, ColorProvider(accent))
    }
}

// ================================================================================================
// C · Slim bar: one row, like a search bar.
// ================================================================================================

@Composable
fun BarContent(context: Context, m: WModel, c: WColors) {
    val sh = shape()
    val size = LocalSize.current
    val run = m.run
    val bg = when {
        run == null -> c.card
        run.isReward -> c.spendContainer
        else -> c.earn
    }
    // The bar keeps its height on a taller widget, centred; the rest is see-through.
    val barHeight = min(size.height, 64.dp)
    Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(
            GlanceModifier.fillMaxWidth().height(barHeight).cornerRadius(barHeight / 2).background(bg)
                .padding(start = if (sh.tiny) 8.dp else 18.dp, end = 8.dp)
                .clickable(actionStartActivity<MainActivity>()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = if (sh.tiny) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            val button = min(barHeight - 16.dp, 44.dp)
            when {
                run == null && sh.tiny -> Points(m.points, 18.sp, c.earn)
                run == null -> {
                    Points(m.points, 22.sp, c.earn)
                    if (!sh.narrow && m.last != null) {
                        Spacer(GlanceModifier.width(12.dp))
                        Box(GlanceModifier.width(1.dp).height(26.dp).background(c.pick(c.lineL, c.lineD))) {}
                        Spacer(GlanceModifier.width(12.dp))
                        Text(m.last.name, GlanceModifier.defaultWeight(), style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.text), maxLines = 1)
                    } else {
                        Spacer(GlanceModifier.defaultWeight())
                    }
                    m.last?.let { RoundButton(Icons.Default.PlayArrow, "Start ${it.name}", startAction(it.id), c.earn, c.onEarn, button) }
                }
                run.isReward -> {
                    Tinted(iconBitmap(run.item.icon), 18.dp, c.spend)
                    Spacer(GlanceModifier.width(10.dp))
                    if (!sh.narrow) {
                        Text(run.title, GlanceModifier.defaultWeight(), style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.onSpendContainer), maxLines = 1)
                    } else {
                        Spacer(GlanceModifier.defaultWeight())
                    }
                    LiveTimer(context, run, 20.sp, c.pair(c.onSpendContainerL, c.onSpendContainerD))
                    if (!sh.tiny) {
                        Spacer(GlanceModifier.width(4.dp))
                        Text("left", style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.onSpendContainer))
                    }
                    Spacer(GlanceModifier.width(10.dp))
                }
                sh.tiny -> LiveTimer(context, run, 16.sp, c.pair(Color.White, WColors.DARK_BASE))
                else -> {
                    LiveTimer(context, run, 22.sp, c.pair(Color.White, WColors.DARK_BASE))
                    Spacer(GlanceModifier.width(10.dp))
                    if (!sh.narrow) {
                        Box(GlanceModifier.defaultWeight()) { RunLabel(run, c.onEarn, 13.sp) }
                    } else {
                        Spacer(GlanceModifier.defaultWeight())
                    }
                    RunButtons(run, c.pick(translucentWhite, translucentDark), c.onEarn, c.onEarn, c.earn, size = button, gap = 6.dp, stopOnly = sh.narrow)
                }
            }
        }
    }
}

// ================================================================================================
// D · Unlock ring: today's work (outer) and productive (inner) progress around the points.
// ================================================================================================

@Composable
fun RingContent(context: Context, m: WModel, c: WColors) {
    val sh = shape()
    val size = LocalSize.current
    val run = m.run
    val bg = when {
        run == null -> c.card
        run.isReward -> c.spend
        else -> c.earn
    }
    val fg = when {
        run == null -> c.earn
        run.isReward -> c.onSpend
        else -> c.onEarn
    }
    Surface(bg, if (sh.short) 8.dp else 12.dp) {
        val square = sh.tiny || (sh.narrow && !sh.short)
        val ringSide = if (square) min(size.width, size.height) - 24.dp else min(size.height - if (sh.short) 16.dp else 24.dp, 140.dp)
        val ring: @Composable () -> Unit = { Ring(context, m, c, ringSide, fg, showWorkLeft = square) }
        if (square) {
            ring()
            return@Surface
        }
        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            // A 2x1 running widget has no room for the ring next to the timer and Stop.
            if (!(sh.short && sh.narrow && run != null)) {
                ring()
                Spacer(GlanceModifier.width(14.dp))
            } else {
                Spacer(GlanceModifier.width(6.dp))
            }
            Column(GlanceModifier.defaultWeight()) {
                if (run == null) {
                    if (!sh.short) {
                        workLeftText(m)?.let {
                            Text(it, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.onEarnContainer), maxLines = 1)
                            Spacer(GlanceModifier.height(8.dp))
                        }
                    }
                    m.last?.let {
                        if (sh.short && sh.narrow) {
                            RoundButton(Icons.Default.PlayArrow, "Start ${it.name}", startAction(it.id), c.earn, c.onEarn, 36.dp)
                        } else {
                            Chip(it.copy(name = "Start ${it.name}"), c.earn, c.onEarn, GlanceModifier.fillMaxWidth())
                        }
                    }
                } else if (sh.short) {
                    LiveTimer(context, run, 20.sp, c.pair(Color.White, WColors.DARK_BASE))
                    if (!sh.narrow) Text(run.title, style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg), maxLines = 1)
                } else {
                    // The ring already shows the name, timer and points.
                    if (ringSide < 100.dp) {
                        Text(run.title, style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = fg), maxLines = 1)
                        if (!run.isReward) Earned(run.earned, 13.sp, fg)
                        Spacer(GlanceModifier.height(8.dp))
                    }
                    run.let {
                        RunButtons(
                            run, c.pick(translucentWhite, translucentDark), fg, fg,
                            if (run.isReward) c.pick(c.spendL, c.spendD) else c.pick(c.earnL, c.earnD), size = 48.dp, gap = 12.dp,
                        )
                    }
                }
            }
            if (sh.short && run != null) {
                RunButtons(run, c.pick(translucentWhite, translucentDark), fg, fg, if (run.isReward) c.pick(c.spendL, c.spendD) else c.pick(c.earnL, c.earnD), size = 36.dp, gap = 6.dp, stopOnly = sh.narrow)
            }
        }
    }
}

/** The ring with the points (idle) or the live timer (running) in the middle. Tapping it starts or stops the last activity. */
@Composable
private fun Ring(context: Context, m: WModel, c: WColors, side: Dp, fg: ColorProvider, showWorkLeft: Boolean) {
    val run = m.run
    val stroke = 0.075f
    Box(GlanceModifier.size(side).clickable(actionRunCallback<ToggleLastAction>()), contentAlignment = Alignment.Center) {
        if (run != null) {
            // Running: the current hour fills the ring.
            Tinted(ringBitmap(1f, stroke, alpha = 70), side, fg)
            Tinted(ringBitmap((run.minutes % 60) / 60f, stroke), side, fg)
            // A small ring (one-row widgets) has the timer beside it instead.
            if (side >= 56.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (side >= 100.dp) Text(run.title, style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg), maxLines = 1)
                    LiveTimer(context, run, if (side >= 100.dp) 24.sp else (side.value * 0.2f).sp, c.pair(Color.White, WColors.DARK_BASE))
                    if (side >= 100.dp && !run.isReward) Earned(run.earned, 12.sp, fg)
                }
            }
        } else {
            val work = if (m.workDay) m.workFraction else if (m.showProductive) m.productiveFraction else 1f
            Tinted(ringBitmap(1f, stroke), side, c.earnContainer)
            Tinted(ringBitmap(work, stroke), side, c.earn)
            if (m.workDay && m.showProductive) {
                val inner = side * 0.76f
                Tinted(ringBitmap(1f, stroke * 0.8f / 0.76f), inner, c.pick(lerp(Color.White, c.nightL, 0.16f), lerp(WColors.DARK_BASE, c.nightD, 0.28f)))
                Tinted(ringBitmap(m.productiveFraction, stroke * 0.8f / 0.76f), inner, c.night)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Points(m.points, if (side >= 100.dp) 30.sp else 16.sp, c.earn)
                if (showWorkLeft && side >= 110.dp) {
                    workLeftText(m)?.let {
                        Text(it.removeSuffix(" left"), style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = c.onEarnContainer), maxLines = 1)
                    }
                }
            }
        }
    }
}

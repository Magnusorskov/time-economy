package app.timeeconomy.widget

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.SizeF
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Debug builds only. Hosts one widget look at every size, so its layout can be checked without
 * placing widgets on a home screen by hand. Needs binding allowed once:
 *   adb shell appwidget grantbind --package app.timeeconomy --user 0
 * Start with: adb shell am start -n app.timeeconomy/.widget.WidgetGalleryActivity --es style night
 */
class WidgetGalleryActivity : Activity() {
    private lateinit var host: AppWidgetHost

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val style = intent.getStringExtra("style") ?: "soft"
        val receiver = when (style) {
            "night" -> NightWidgetReceiver::class.java
            "bar" -> BarWidgetReceiver::class.java
            "ring" -> RingWidgetReceiver::class.java
            else -> TimeWidgetReceiver::class.java
        }
        host = AppWidgetHost(this, 4711)
        host.deleteHost()
        host.startListening()
        val manager = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, receiver)
        val info = manager.installedProviders.first { it.provider == provider }
        val d = resources.displayMetrics.density

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), (24 * d).toInt(), (24 * d).toInt(), (24 * d).toInt())
        }
        // Sizes in dp, as a launcher would give them: 1x1, 2x1, 4x1, 2x2, 4x2, 4x3.
        val sizes = listOf(80 to 80, 160 to 70, 330 to 70, 160 to 160, 330 to 160, 330 to 240)
        val rows = listOf(sizes.take(3), sizes.subList(3, 5), sizes.drop(5))
        for (row in rows) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((w, h) in row) {
                val id = host.allocateAppWidgetId()
                if (!manager.bindAppWidgetIdIfAllowed(id, provider)) {
                    column.addView(TextView(this).apply { text = "Binding not allowed: run appwidget grantbind"; setTextColor(Color.RED) })
                    break
                }
                val view = host.createView(this, id, info)
                // Launchers report the size inside their padding; show exactly that size here.
                view.setPadding(0, 0, 0, 0)
                val options = Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h)
                    putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(w.toFloat(), h.toFloat())))
                }
                manager.updateAppWidgetOptions(id, options)
                line.addView(view, LinearLayout.LayoutParams((w * d).toInt(), (h * d).toInt()).apply {
                    marginEnd = (20 * d).toInt()
                    bottomMargin = (20 * d).toInt()
                })
            }
            column.addView(line)
        }
        // A wallpaper-like backdrop, so see-through looks show what they would on a home screen.
        val backdrop = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFFC9B6F0.toInt(), 0xFFE9C9DC.toInt(), 0xFFA99BE8.toInt()))
        setContentView(ScrollView(this).apply {
            background = backdrop
            addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
    }

    override fun onDestroy() {
        host.stopListening()
        host.deleteHost()
        super.onDestroy()
    }
}

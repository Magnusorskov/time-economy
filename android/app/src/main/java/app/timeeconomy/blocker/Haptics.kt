package app.timeeconomy.blocker

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import app.timeeconomy.core.PillVibration

/** One short vibration at the chosen strength (the time-left pill's 5- and 1-minute marks). */
object Haptics {
    fun play(context: Context, strength: PillVibration) {
        if (strength == PillVibration.OFF) return
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
        } ?: return
        if (!vibrator.hasVibrator()) return
        val predefined = when (strength) {
            PillVibration.SOFT -> VibrationEffect.EFFECT_TICK
            PillVibration.MEDIUM -> VibrationEffect.EFFECT_CLICK
            else -> VibrationEffect.EFFECT_HEAVY_CLICK
        }
        // Some phones don't have the built-in effects; a short buzz stands in.
        val supported = Build.VERSION.SDK_INT < 30 ||
            vibrator.areEffectsSupported(predefined).first() != Vibrator.VIBRATION_EFFECT_SUPPORT_NO
        val effect = when {
            supported -> VibrationEffect.createPredefined(predefined)
            vibrator.hasAmplitudeControl() -> when (strength) {
                PillVibration.SOFT -> VibrationEffect.createOneShot(30, 60)
                PillVibration.MEDIUM -> VibrationEffect.createOneShot(40, 140)
                else -> VibrationEffect.createOneShot(60, 255)
            }
            else -> VibrationEffect.createOneShot(
                when (strength) {
                    PillVibration.SOFT -> 15L
                    PillVibration.MEDIUM -> 30L
                    else -> 50L
                },
                VibrationEffect.DEFAULT_AMPLITUDE,
            )
        }
        runCatching { vibrator.vibrate(effect) }
    }
}

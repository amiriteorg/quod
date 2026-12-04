package app.quod.games.ui.theme

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.runtime.staticCompositionLocalOf
import app.quod.game.Haptics.Event as HapticEvent

/**
 * The feel of the app in one place: QuodCore `Haptics` on Android. Simple events use the view's
 * haptic constants (which follow the system's touch-feedback setting); the three celebrations use
 * vibration primitives where the device has them, with a plain constant as the fallback. Nothing
 * plays while the player has turned haptics off.
 */
class HapticsPlayer(context: Context, private val view: View) : Feedback {
    @Volatile var isEnabled: Boolean = true

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val primitives: Boolean = Build.VERSION.SDK_INT >= 31 && vibrator?.hasVibrator() == true &&
        vibrator.areAllPrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_TICK,
            VibrationEffect.Composition.PRIMITIVE_CLICK,
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
            VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
        )

    override fun play(event: HapticEvent) {
        if (!isEnabled) return
        val vib = vibrator
        if (Build.VERSION.SDK_INT >= 31 && primitives && vib != null) {
            val effect = pattern(event)
            if (effect != null) {
                if (Build.VERSION.SDK_INT >= 33) {
                    vib.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
                } else {
                    @Suppress("DEPRECATION")
                    vib.vibrate(effect)
                }
                return
            }
        }
        view.performHapticFeedback(constant(event))
    }

    /** The view constant for an event: all of them on older phones, the simple ones everywhere. */
    private fun constant(event: HapticEvent): Int {
        val confirm = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        return when (event) {
            HapticEvent.Tick, HapticEvent.Toggle, HapticEvent.Deny -> HapticFeedbackConstants.CLOCK_TICK
            HapticEvent.Press, HapticEvent.Note, HapticEvent.Erase, HapticEvent.Undo -> HapticFeedbackConstants.KEYBOARD_TAP
            HapticEvent.Place -> HapticFeedbackConstants.VIRTUAL_KEY
            HapticEvent.Mistake -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
            HapticEvent.UnitComplete, HapticEvent.DigitComplete, HapticEvent.Solved -> confirm
        }
    }

    /** A vibration composition for events with their own signature; null keeps the view constant. */
    @RequiresApi(31)
    private fun pattern(event: HapticEvent): VibrationEffect? {
        val tick = VibrationEffect.Composition.PRIMITIVE_TICK
        val click = VibrationEffect.Composition.PRIMITIVE_CLICK
        val c = VibrationEffect.startComposition()
        when (event) {
            HapticEvent.Tick, HapticEvent.Press, HapticEvent.Mistake, HapticEvent.Toggle -> return null
            HapticEvent.Place -> c.addPrimitive(click, 0.75f)
            HapticEvent.Note -> c.addPrimitive(tick, 0.55f)
            HapticEvent.Erase -> c.addPrimitive(click, 0.4f)
            HapticEvent.Undo -> c.addPrimitive(tick, 0.8f)
            HapticEvent.Deny -> c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.7f)
            HapticEvent.UnitComplete -> c.addPrimitive(click, 0.55f).addPrimitive(click, 0.85f, 85)
            HapticEvent.DigitComplete -> c.addPrimitive(tick, 0.5f).addPrimitive(tick, 0.5f, 60).addPrimitive(click, 0.75f, 60)
            // Five rising taps, then a soft swell.
            HapticEvent.Solved -> {
                for (i in 0 until 5) c.addPrimitive(tick, 0.35f + i * 0.15f, if (i == 0) 0 else 75)
                c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.55f, 45).addPrimitive(click, 1f, 10)
            }
        }
        return c.compose()
    }
}

/** Plays the game's feedback moments (`Haptics.Event`) on the device. */
fun interface Feedback {
    fun play(event: HapticEvent)
}

/** Stands in until the activity's view is attached, and in previews. */
object SilentFeedback : Feedback {
    override fun play(event: HapticEvent) = Unit
}

val LocalHaptics = staticCompositionLocalOf<Feedback> { SilentFeedback }

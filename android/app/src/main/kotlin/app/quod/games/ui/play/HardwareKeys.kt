package app.quod.games.ui.play

import android.view.KeyEvent
import androidx.compose.runtime.staticCompositionLocalOf
import app.quod.game.EventModifiers
import app.quod.game.KeyEquivalent
import app.quod.game.PlayAction
import app.quod.game.PlayKeys

/**
 * An Android key press as `:game`'s [PlayKeys] reads it (see the [KeyEquivalent] KDoc): special
 * keys by key code, every other key by its character before modifiers, Ctrl as ⌘, Meta as ⌃ (left to
 * the system), Alt as ⌥. Null leaves the key to the system.
 *
 * @param baseChar `KeyEvent.getUnicodeChar(0)`: the key's own character.
 * @param typedChar `KeyEvent.getUnicodeChar(metaState)`: what the press types.
 */
fun playAction(keyCode: Int, baseChar: Int, typedChar: Int, metaState: Int): PlayAction? {
    var modifiers = EventModifiers.none
    if (metaState and KeyEvent.META_SHIFT_ON != 0) modifiers += EventModifiers.shift
    if (metaState and KeyEvent.META_CTRL_ON != 0) modifiers += EventModifiers.command
    if (metaState and KeyEvent.META_META_ON != 0) modifiers += EventModifiers.control
    if (metaState and KeyEvent.META_ALT_ON != 0) modifiers += EventModifiers.option
    val numpadDigit = if (keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9) '0' + (keyCode - KeyEvent.KEYCODE_NUMPAD_0) else null
    if (numpadDigit != null) modifiers += EventModifiers.numericPad
    val key = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> KeyEquivalent.upArrow
        KeyEvent.KEYCODE_DPAD_DOWN -> KeyEquivalent.downArrow
        KeyEvent.KEYCODE_DPAD_LEFT -> KeyEquivalent.leftArrow
        KeyEvent.KEYCODE_DPAD_RIGHT -> KeyEquivalent.rightArrow
        KeyEvent.KEYCODE_DEL -> KeyEquivalent.delete
        KeyEvent.KEYCODE_FORWARD_DEL -> KeyEquivalent.deleteForward
        KeyEvent.KEYCODE_TAB -> KeyEquivalent.tab
        KeyEvent.KEYCODE_SPACE -> KeyEquivalent.space
        KeyEvent.KEYCODE_ENTER -> KeyEquivalent.`return`
        KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyEquivalent.keypadEnter
        KeyEvent.KEYCODE_ESCAPE -> KeyEquivalent.escape
        else -> when {
            numpadDigit != null -> KeyEquivalent(numpadDigit)
            baseChar > 0 -> KeyEquivalent(baseChar.toChar())
            else -> return null
        }
    }
    val characters = when {
        numpadDigit != null -> numpadDigit.toString()
        typedChar > 0 -> typedChar.toChar().toString()
        else -> ""
    }
    return PlayKeys.action(key, characters, modifiers)
}

/** Where the activity sends hardware key presses while a puzzle is on screen. */
class KeyRouter {
    /** Takes a key-down event; true when the puzzle used it. */
    var handler: ((KeyEvent) -> Boolean)? = null

    fun dispatch(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        return handler?.invoke(event) ?: false
    }
}

val LocalKeyRouter = staticCompositionLocalOf { KeyRouter() }

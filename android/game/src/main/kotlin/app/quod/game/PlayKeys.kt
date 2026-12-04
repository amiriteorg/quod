package app.quod.game

/**
 * One thing a player can do to the board from a keyboard or a menu. Every hardware keyboard goes
 * through [GameSession.perform], so keys and menus always agree.
 */
sealed interface PlayAction {
    /** A digit: written in pen, or toggled as a note in notes mode. */
    data class Enter(val digit: Int) : PlayAction
    /** A note, whatever the mode. */
    data class Note(val digit: Int) : PlayAction
    data class Move(val rows: Int, val cols: Int) : PlayAction
    /** The next or previous cell without a digit, in reading order. */
    data object NextEmpty : PlayAction
    data object PreviousEmpty : PlayAction
    data object Erase : PlayAction
    data object Undo : PlayAction
    data object Redo : PlayAction
    data object TogglePause : PlayAction
    data object ToggleNotesMode : PlayAction
    data object Hint : PlayAction
    data object AdvanceHint : PlayAction
    data object DismissHint : PlayAction
}

/**
 * The key pressed, as SwiftUI's `KeyEquivalent`: the key's own character before Shift or Option
 * ("4" for the 4 key even when Shift types "$"), or one of the special keys below.
 *
 * On Android, map `KeyEvent.keyCode` for the special keys (DPAD arrows, DEL → [delete],
 * FORWARD_DEL → [deleteForward], TAB, SPACE, ENTER → [return], NUMPAD_ENTER → [keypadEnter],
 * ESCAPE), and otherwise use `KeyEvent.getUnicodeChar(0)` (no meta state) as the character.
 */
@JvmInline
value class KeyEquivalent(val character: Char) {
    companion object {
        val upArrow = KeyEquivalent('')
        val downArrow = KeyEquivalent('')
        val leftArrow = KeyEquivalent('')
        val rightArrow = KeyEquivalent('')
        /** Backspace. */
        val delete = KeyEquivalent('\u0008')
        val deleteForward = KeyEquivalent('')
        val tab = KeyEquivalent('\t')
        val space = KeyEquivalent(' ')
        val `return` = KeyEquivalent('\r')
        val escape = KeyEquivalent('\u001B')
        /** Forward Delete as UIKit delivers it. */
        val forwardDeleteUIKit = KeyEquivalent('\u007F')
        val keypadEnter = KeyEquivalent('\u0003')
        val backTab = KeyEquivalent('\u0019')
    }
}

/**
 * Held modifier keys, as SwiftUI's `EventModifiers`. On Android, pass Ctrl as [command] (Ctrl+Z is
 * the platform's undo) and Meta as [control] (left to the system); Alt is [option].
 */
@JvmInline
value class EventModifiers(val raw: Int) {
    operator fun contains(other: EventModifiers): Boolean = raw and other.raw == other.raw && other.raw != 0
    operator fun plus(other: EventModifiers): EventModifiers = EventModifiers(raw or other.raw)

    companion object {
        val none = EventModifiers(0)
        val shift = EventModifiers(1)
        val control = EventModifiers(2)
        val option = EventModifiers(4)
        val command = EventModifiers(8)
        val numericPad = EventModifiers(16)
        val function = EventModifiers(32)
    }
}

/**
 * The keyboard map for play.
 *
 * | Keys | Action |
 * |---|---|
 * | 1–9, main row or keypad | digit (a note in notes mode) |
 * | Shift or Option + 1–9 | note, without switching modes |
 * | Arrows | move, wrapping at the edges |
 * | Tab, Shift-Tab | next, previous empty cell |
 * | Delete, Forward Delete | erase |
 * | ⌘Z, ⇧⌘Z (and U or Z) | undo, redo |
 * | N | notes mode |
 * | H | hint |
 * | Space | pause or resume |
 * | Return or Enter, Escape | next hint step, close hint |
 *
 * Port of `PlayKeys.swift`.
 */
object PlayKeys {
    /** The action for a key press, or null to leave the key to the system. */
    fun action(key: KeyEquivalent, characters: String, modifiers: EventModifiers): PlayAction? {
        if (EventModifiers.control in modifiers) return null
        val letter = characters.lowercase()
        if (EventModifiers.command in modifiers) {
            // Every other ⌘ combination belongs to the menus and the system.
            if (letter != "z") return null
            return if (EventModifiers.shift in modifiers) PlayAction.Redo else PlayAction.Undo
        }
        val keyDigit = digit(key.character.toString())
        val typedDigit = digit(characters)
        val digit = keyDigit ?: typedDigit
        if (digit != null) {
            // The key carries the digit before Shift or Option, so a held modifier means a note. On
            // a layout whose top row needs Shift for digits (AZERTY), the key is "&" and only the
            // typed characters hold the digit: that Shift is how a digit is typed, not a note.
            val modified = EventModifiers.shift in modifiers || EventModifiers.option in modifiers
            return if (modified && keyDigit != null) PlayAction.Note(digit) else PlayAction.Enter(digit)
        }
        when (key) {
            KeyEquivalent.upArrow -> return PlayAction.Move(rows = -1, cols = 0)
            KeyEquivalent.downArrow -> return PlayAction.Move(rows = 1, cols = 0)
            KeyEquivalent.leftArrow -> return PlayAction.Move(rows = 0, cols = -1)
            KeyEquivalent.rightArrow -> return PlayAction.Move(rows = 0, cols = 1)
            KeyEquivalent.delete, KeyEquivalent.deleteForward, KeyEquivalent.forwardDeleteUIKit -> return PlayAction.Erase
            KeyEquivalent.tab -> return if (EventModifiers.shift in modifiers) PlayAction.PreviousEmpty else PlayAction.NextEmpty
            KeyEquivalent.space -> return PlayAction.TogglePause
            KeyEquivalent.`return`, KeyEquivalent.keypadEnter -> return PlayAction.AdvanceHint
            KeyEquivalent.escape -> return PlayAction.DismissHint
            KeyEquivalent.backTab -> return PlayAction.PreviousEmpty
        }
        return when (letter) {
            "n" -> PlayAction.ToggleNotesMode
            "u", "z" -> PlayAction.Undo
            "h" -> PlayAction.Hint
            else -> null
        }
    }

    /** 1–9, or null. Like Swift's `Int(text)`, the whole text must be the number. */
    private fun digit(text: String): Int? {
        val value = text.toIntOrNull() ?: return null
        return if (value in 1..9) value else null
    }
}

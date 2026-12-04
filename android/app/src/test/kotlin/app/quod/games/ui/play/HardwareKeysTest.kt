package app.quod.games.ui.play

import android.view.KeyEvent
import app.quod.game.PlayAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HardwareKeysTest {
    private fun key(code: Int, char: Char? = null, typed: Char? = char, meta: Int = 0) =
        playAction(code, char?.code ?: 0, typed?.code ?: 0, meta)

    @Test fun digitsWriteAndShiftedDigitsNote() {
        assertEquals(PlayAction.Enter(5), key(KeyEvent.KEYCODE_5, '5'))
        assertEquals(PlayAction.Note(5), key(KeyEvent.KEYCODE_5, '5', '%', KeyEvent.META_SHIFT_ON))
        assertEquals(PlayAction.Enter(7), key(KeyEvent.KEYCODE_NUMPAD_7))
    }

    @Test fun arrowsMoveAndSpecialKeysAct() {
        assertEquals(PlayAction.Move(-1, 0), key(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(PlayAction.Move(0, 1), key(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(PlayAction.Erase, key(KeyEvent.KEYCODE_DEL))
        assertEquals(PlayAction.Erase, key(KeyEvent.KEYCODE_FORWARD_DEL))
        assertEquals(PlayAction.NextEmpty, key(KeyEvent.KEYCODE_TAB, '\t'))
        assertEquals(PlayAction.PreviousEmpty, key(KeyEvent.KEYCODE_TAB, '\t', meta = KeyEvent.META_SHIFT_ON))
        assertEquals(PlayAction.TogglePause, key(KeyEvent.KEYCODE_SPACE, ' '))
        assertEquals(PlayAction.AdvanceHint, key(KeyEvent.KEYCODE_ENTER))
        assertEquals(PlayAction.DismissHint, key(KeyEvent.KEYCODE_ESCAPE))
        assertEquals(PlayAction.ToggleNotesMode, key(KeyEvent.KEYCODE_N, 'n'))
        assertEquals(PlayAction.Hint, key(KeyEvent.KEYCODE_H, 'h'))
    }

    @Test fun ctrlIsCommandAndMetaIsLeftToTheSystem() {
        assertEquals(PlayAction.Undo, key(KeyEvent.KEYCODE_Z, 'z', meta = KeyEvent.META_CTRL_ON))
        assertEquals(PlayAction.Redo, key(KeyEvent.KEYCODE_Z, 'z', 'Z', KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON))
        assertNull(key(KeyEvent.KEYCODE_C, 'c', meta = KeyEvent.META_CTRL_ON))
        assertNull(key(KeyEvent.KEYCODE_5, '5', meta = KeyEvent.META_META_ON))
    }

    @Test fun keysWithoutACharacterAreIgnored() {
        assertNull(key(KeyEvent.KEYCODE_VOLUME_UP))
        assertNull(key(KeyEvent.KEYCODE_Q, 'q'))
    }
}

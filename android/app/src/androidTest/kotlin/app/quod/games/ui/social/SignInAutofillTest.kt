package app.quod.games.ui.social

import android.view.View
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.quod.game.InMemoryKeyValueStore
import app.quod.game.InMemoryStorage
import app.quod.game.ProfileStore
import app.quod.online.Account
import app.quod.online.MemoryTokenStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * On a device: the sign-in fields carry the autofill hints password managers read (Google Password
 * Manager, Bitwarden, 1Password): `username`, and `newPassword` when creating an account or
 * `password` when signing in. These are the hints Compose puts in the Autofill ViewStructure.
 */
class SignInAutofillTest {
    @get:Rule val compose = createComposeRule()

    /** The Android autofill hints a field's content type carries. */
    private fun hints(tag: String): Set<String> {
        val type: ContentType = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentType)
            ?: return emptySet()
        @Suppress("UNCHECKED_CAST")
        return type.javaClass.getMethod("getAndroidAutofillHints").invoke(type) as Set<String>
    }

    @Test fun signInFieldsCarryPasswordManagerHints() {
        val account = Account(MemoryTokenStore(), InMemoryKeyValueStore(), base = "https://api.invalid/v1")
        compose.setContent { SignInPage(account, ProfileStore(InMemoryStorage()), afterSignIn = {}, onClose = {}) }

        // Creating an account: a new password, which password managers offer to generate and save.
        assertEquals(setOf(View.AUTOFILL_HINT_USERNAME), hints("username"))
        assertEquals(setOf("newPassword"), hints("password"))

        // Signing in to an existing account: the saved password.
        compose.onNodeWithText("Sign in").performClick()
        compose.waitForIdle()
        assertEquals(setOf(View.AUTOFILL_HINT_USERNAME), hints("username"))
        assertEquals(setOf(View.AUTOFILL_HINT_PASSWORD), hints("password"))
    }
}

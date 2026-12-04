package app.quod.games.ui.social

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.ProfileStore
import app.quod.games.ui.AccountAction
import app.quod.games.ui.components.Hairline
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.card
import app.quod.games.ui.components.pressable
import app.quod.games.ui.profile.AvatarView
import app.quod.games.ui.settings.Segmented
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import app.quod.online.Account
import kotlinx.coroutines.launch

/**
 * Username and password, nothing else, set up for password managers: the fields carry autofill
 * content types (username; password, or new password when creating), and a successful sign-in or
 * sign-up commits the autofill session so Google Password Manager, Bitwarden and the rest offer to
 * save. SudokuGame `SignInView`.
 */
@Composable
fun SignInPage(account: Account, profile: ProfileStore, afterSignIn: suspend () -> Unit, onClose: () -> Unit) {
    val t = theme
    val p = t.palette
    val feedback = LocalHaptics.current
    val autofill = LocalAutofillManager.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val form = remember { SignInForm(account, profile, afterSignIn) }
    val username = rememberTextFieldState()
    val password = rememberTextFieldState()
    var reveal by rememberSaveable { mutableStateOf(false) }
    val look by profile.state.collectAsState()
    val nameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { nameFocus.requestFocus() } }

    val name = username.text.toString()
    val secret = password.text.toString()

    fun submit() {
        if (!form.canSubmit(name, secret) || form.busy) return
        scope.launch {
            if (form.submit(name, secret)) {
                // Tell the Autofill framework the form went through: password managers offer to save now.
                autofill?.commit()
                focus.clearFocus()
                feedback.play(HapticEvent.UnitComplete)
                onClose()
            } else {
                feedback.play(HapticEvent.Mistake)
            }
        }
    }

    Page(
        title = if (form.creating) "Create account" else "Sign in",
        onBack = {
            autofill?.cancel()
            onClose()
        },
    ) {
        AvatarView(look.look, 84.dp, Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp), localData = profile.localAvatarData)
        Segmented(listOf(true, false), form.creating, { if (it) "Create account" else "Sign in" }) {
            form.creating = it
            form.error = null
        }
        FieldBox(radius = 16.dp) {
            Column {
                QuodTextField(
                    username, "Username",
                    Modifier.focusRequester(nameFocus).semantics { testTag = "username" },
                    contentType = ContentType.Username,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Next,
                    onAction = { passwordFocus.requestFocus() },
                    trailing = {
                        AnimatedVisibility(form.nameLooksGood(name), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                            QIcon(QuodIcons.CheckCircle, p.accent, 18.dp, Modifier.padding(end = 0.dp), contentDescription = "Username available to try")
                        }
                    },
                )
                Hairline()
                QuodPasswordField(
                    password, "Password",
                    newPassword = form.creating,
                    reveal = reveal,
                    onReveal = { reveal = !reveal; feedback.play(HapticEvent.Tick) },
                    modifier = Modifier.focusRequester(passwordFocus).semantics { testTag = "password" },
                    imeAction = ImeAction.Go,
                    onAction = { submit() },
                )
            }
        }
        form.liveHint(name, secret)?.let { Text(it, style = t.ui(13f), color = p.inkSoft, modifier = Modifier.fillMaxWidth()) }
        form.error?.let { ErrorLine(it, Modifier.semantics { testTag = "signInError" }) }
        PrimaryButton(
            if (form.creating) "Create account" else "Sign in",
            onClick = ::submit,
            enabled = form.canSubmit(name, secret),
            busy = form.busy,
            modifier = Modifier.semantics { testTag = "submit" },
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Text(
                if (form.creating) "Just a username and a password. Your puzzles and solves sync to it, so your other devices have them. Works with Google Password Manager, Bitwarden and 1Password. Keep usernames, bios and avatars respectful."
                else "The puzzles and solves on this device join the account’s. Forgot your password? There’s no email on file, so it can’t be reset. Create a new account if needed.",
                style = t.ui(12f), color = p.inkSoft, textAlign = TextAlign.Center,
            )
            LegalLinks()
        }
    }
}

/** "Privacy Policy · Terms of Use", each a 48dp link. */
@Composable
fun LegalLinks() {
    val t = theme
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((i, link) in listOf("Privacy Policy" to "https://quod.app/privacy/", "Terms of Use" to "https://quod.app/terms/").withIndex()) {
            if (i > 0) Text("·", style = t.ui(12f), color = t.palette.inkFaint)
            Text(
                link.first, style = t.ui(12f, FontWeight.Medium), color = t.palette.accent,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .pressable(scale = 0.96f, haptic = null) { context.startActivity(Intent(Intent.ACTION_VIEW, link.second.toUri())) }
                    .padding(horizontal = 6.dp, vertical = 15.dp),
            )
        }
    }
}

/** Change the password, or delete the account; both ask for the current password. SudokuGame `AccountActionSheet`. */
@Composable
fun AccountActionPage(account: Account, action: AccountAction, onClose: () -> Unit) {
    val t = theme
    val p = t.palette
    val feedback = LocalHaptics.current
    val autofill = LocalAutofillManager.current
    val scope = rememberCoroutineScope()
    val form = remember(action) { AccountActionForm(account, action) }
    val current = rememberTextFieldState()
    val fresh = rememberTextFieldState()
    var revealCurrent by rememberSaveable { mutableStateOf(false) }
    var revealNew by rememberSaveable { mutableStateOf(false) }
    val currentFocus = remember { FocusRequester() }
    val newFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { currentFocus.requestFocus() } }
    val delete = action == AccountAction.Delete

    fun run() {
        val now = current.text.toString()
        val next = fresh.text.toString()
        if (!form.canRun(now, next) || form.busy) return
        scope.launch {
            if (form.run(now, next)) {
                if (!delete) autofill?.commit() // offers to save the new password
                feedback.play(HapticEvent.Place)
                onClose()
            } else {
                feedback.play(HapticEvent.Mistake)
            }
        }
    }

    Page(if (delete) "Delete account" else "Change password", onBack = { autofill?.cancel(); onClose() }) {
        Text(
            if (delete) "This deletes your account, your daily times, friends, profile and synced puzzles and solves from the server. Your puzzles and stickers on this device stay."
            else "Other devices signed in to this account will be signed out.",
            style = t.ui(14f), color = p.inkSoft,
        )
        account.username?.let { handle ->
            Text("Signed in as $handle", style = t.ui(13f, FontWeight.Medium), color = p.inkSoft)
        }
        FieldBox {
            QuodPasswordField(
                current, "Current password", newPassword = false, reveal = revealCurrent,
                onReveal = { revealCurrent = !revealCurrent },
                modifier = Modifier.focusRequester(currentFocus),
                imeAction = if (delete) ImeAction.Done else ImeAction.Next,
                onAction = { if (delete) run() else newFocus.requestFocus() },
            )
        }
        if (!delete) {
            FieldBox {
                QuodPasswordField(
                    fresh, "New password (8+ characters)", newPassword = true, reveal = revealNew,
                    onReveal = { revealNew = !revealNew },
                    modifier = Modifier.focusRequester(newFocus),
                    onAction = { run() },
                )
            }
        }
        form.error?.let { ErrorLine(it) }
        PrimaryButton(
            if (delete) "Delete account" else "Change password",
            onClick = ::run,
            enabled = form.canRun(current.text.toString(), fresh.text.toString()),
            busy = form.busy,
            destructive = delete,
        )
    }
}

/** Players you've blocked, with Unblock. SudokuGame `BlockedAccountsSheet`. */
@Composable
fun BlockedPage(account: Account, onClose: () -> Unit) {
    val t = theme
    val p = t.palette
    val feedback = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val state by account.state.collectAsState()
    var failure by remember { mutableStateOf<String?>(null) }
    val names = state.blocked.sorted()
    Page("Blocked accounts", onBack = onClose) {
        if (names.isEmpty()) {
            Text("You haven’t blocked anyone.", style = t.ui(14f), color = p.inkSoft, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 40.dp))
        } else {
            Column(Modifier.fillMaxWidth().card(4.dp)) {
                names.forEachIndexed { i, name ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, style = t.ui(16f, FontWeight.Medium), color = p.ink, modifier = Modifier.weight(1f))
                        SmallAction("Unblock", onClick = {
                            scope.launch {
                                val error = quietlyError { account.unblock(name) }
                                failure = error
                                feedback.play(outcomeHaptic(error == null))
                            }
                        }, quiet = true, description = "Unblock $name")
                    }
                    if (i != names.lastIndex) Hairline(start = 16.dp)
                }
            }
        }
        failure?.let { ErrorLine(it) }
    }
}

/** The friendly message of a failed call, or null when it worked. */
internal suspend fun quietlyError(block: suspend () -> Unit): String? = try {
    block()
    null
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: app.quod.online.APIError) {
    e.friendlyMessage
} catch (_: Exception) {
    "Something went wrong."
}

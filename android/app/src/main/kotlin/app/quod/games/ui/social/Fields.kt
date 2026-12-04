package app.quod.games.ui.social

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.pressable
import app.quod.games.ui.theme.theme

/**
 * A one-line text field in the app's look. [contentType] is what password managers read (Google
 * Password Manager, Bitwarden, 1Password...): Compose's autofill semantics, which Android's
 * Autofill framework sees as the view's hints.
 *
 * State-based ([TextFieldState]), as Compose's autofill needs. [label] doubles as the placeholder
 * and the field's accessibility label.
 */
@Composable
fun QuodTextField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    contentType: ContentType? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    onAction: KeyboardActionHandler? = null,
    autoCorrect: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val t = theme
    BasicTextField(
        state = state,
        modifier = modifier
            .fillMaxWidth()
            .then(if (contentType != null) Modifier.semantics { this.contentType = contentType } else Modifier),
        textStyle = t.ui(17f, FontWeight.Normal).copy(color = t.palette.ink),
        cursorBrush = SolidColor(t.palette.accent),
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = autoCorrect,
            keyboardType = keyboardType,
            imeAction = imeAction,
        ),
        onKeyboardAction = onAction,
        decorator = { inner -> FieldRow(state.text.isEmpty(), label, leading, trailing) { inner() } },
    )
}

/** A password field: hidden, with a show/hide button once something is typed. */
@Composable
fun QuodPasswordField(
    state: TextFieldState,
    label: String,
    newPassword: Boolean,
    reveal: Boolean,
    onReveal: () -> Unit,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Done,
    onAction: KeyboardActionHandler? = null,
) {
    val t = theme
    BasicSecureTextField(
        state = state,
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentType = if (newPassword) ContentType.NewPassword else ContentType.Password },
        textStyle = t.ui(17f, FontWeight.Normal).copy(color = t.palette.ink),
        cursorBrush = SolidColor(t.palette.accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction, autoCorrectEnabled = false),
        onKeyboardAction = onAction,
        textObfuscationMode = if (reveal) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        decorator = { inner ->
            FieldRow(state.text.isEmpty(), label, null, if (state.text.isEmpty()) null else {
                {
                    Box(
                        Modifier.size(48.dp).pressable(scale = 0.9f, onClick = onReveal),
                        contentAlignment = Alignment.Center,
                    ) {
                        QIcon(
                            if (reveal) QuodIcons.EyeSlash else QuodIcons.Eye, t.palette.inkFaint, 20.dp,
                            contentDescription = if (reveal) "Hide password" else "Show password",
                        )
                    }
                }
            }) { inner() }
        },
    )
}

@Composable
private fun FieldRow(
    empty: Boolean,
    label: String,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    inner: @Composable () -> Unit,
) {
    val t = theme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        leading?.invoke()
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (empty) Text(label, style = t.ui(17f, FontWeight.Normal), color = t.palette.inkFaint, maxLines = 1)
            inner()
        }
        trailing?.invoke()
    }
}

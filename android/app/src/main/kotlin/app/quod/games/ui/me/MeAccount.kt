package app.quod.games.ui.me

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.ProfileStore
import app.quod.game.Sticker
import app.quod.game.StickerCatalog
import app.quod.games.ui.components.Hairline
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.SectionLabel
import app.quod.games.ui.components.group
import app.quod.games.ui.components.pressable
import app.quod.games.ui.profile.ProfileHeader
import app.quod.games.ui.profile.StickerView
import app.quod.games.ui.social.Confirm
import app.quod.games.ui.theme.theme
import app.quod.online.Account

/** What Me needs from the profile and the account, and where its buttons go. */
class MeOnline(
    val profile: ProfileStore.State,
    val localAvatar: ByteArray?,
    val account: Account.State,
    val onEdit: () -> Unit,
    val onSticker: (Sticker) -> Unit,
    val onStickers: () -> Unit,
    val onSignIn: () -> Unit,
    val onBlocked: () -> Unit,
    val onPassword: () -> Unit,
    val onDelete: () -> Unit,
    val onSignOut: () -> Unit,
)

/** Your card at the top of Me: name or Guest, edit, copy your handle. */
@Composable
fun MeHeader(me: MeOnline, modifier: Modifier = Modifier) {
    ProfileHeader(
        me.profile.look,
        me.account.username ?: "Guest",
        modifier,
        username = me.account.username,
        localAvatarData = me.localAvatar,
        subtitle = if (me.account.isSignedIn) null else "Sign in to keep a name and play with friends",
        copyableHandle = me.account.username,
        onEdit = me.onEdit,
        onSelectSticker = me.onSticker,
    )
}

/** Your stickers, newest first, with the way into the sticker book. */
@Composable
fun StickerStrip(me: MeOnline) {
    val t = theme
    val p = t.palette
    val owned = StickerCatalog.all.filter { me.profile.stickers[it.id] != null }.sortedByDescending { me.profile.stickers[it.id] }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Stickers", Modifier.weight(1f))
            Row(
                Modifier.heightIn(min = 48.dp).pressable(scale = 0.96f, onClickLabel = "Open sticker book", onClick = me.onStickers),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("${me.profile.stickers.size} of ${StickerCatalog.all.size}", style = t.ui(13f, FontWeight.SemiBold), color = p.accent)
                QIcon(QuodIcons.ChevronRight, p.accent, 16.dp)
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            for (sticker in owned) {
                Box(Modifier.pressable(scale = 0.94f, haptic = HapticEvent.Tick) { me.onSticker(sticker) }) {
                    StickerView(sticker, 58.dp)
                    if (sticker.id in me.profile.unseen) {
                        Box(Modifier.align(Alignment.TopEnd).size(10.dp).background(p.accent, CircleShape).semantics { contentDescription = "New" })
                    }
                }
            }
        }
    }
}

/** Sign in, or manage the account; and the policies. SudokuGame `MeView.accountSection`. */
@Composable
fun AccountSection(me: MeOnline) {
    val t = theme
    val p = t.palette
    val context = LocalContext.current
    var confirmSignOut by remember { mutableStateOf(false) }
    val account = me.account
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel("Account")
        Column(Modifier.fillMaxWidth().group()) {
            if (account.isSignedIn) {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp).semantics(mergeDescendants = true) { }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    QIcon(QuodIcons.Person, p.ink, 20.dp, Modifier.width(22.dp))
                    Text("Signed in as ${account.username ?: ""}", style = t.ui(16f, FontWeight.Normal), color = p.ink)
                }
                Hairline(start = 52.dp)
                if (account.blocked.isNotEmpty()) {
                    AccountRow(QuodIcons.Block, "Blocked accounts (${account.blocked.size})", p.ink, onClick = me.onBlocked)
                    Hairline(start = 52.dp)
                }
                AccountRow(QuodIcons.Key, "Change password", p.ink, onClick = me.onPassword)
                Hairline(start = 52.dp)
                AccountRow(QuodIcons.SignOut, "Sign out", p.ink) { confirmSignOut = true }
                Hairline(start = 52.dp)
                AccountRow(QuodIcons.Trash, "Delete account", p.error, onClick = me.onDelete)
            } else {
                AccountRow(QuodIcons.PersonAdd, "Sign in or create an account", p.accent, onClick = me.onSignIn)
            }
            for ((icon, link) in listOf(
                QuodIcons.Shield to ("Privacy policy" to "https://quod.app/privacy/"),
                QuodIcons.Document to ("Terms of use" to "https://quod.app/terms/"),
                QuodIcons.Help to ("Support" to "https://quod.app/support/"),
            )) {
                Hairline(start = 52.dp)
                AccountRow(icon, link.first, p.ink, external = true) { context.startActivity(Intent(Intent.ACTION_VIEW, link.second.toUri())) }
            }
        }
        Text(
            if (account.isSignedIn) "Your username, look, stats and daily times, and your puzzles in progress and finished solves, are stored on api.quod.app, so every device you sign in on has them. Deleting the account deletes them there."
            else "Without an account, your puzzles and progress stay on this device. Signed in, your username, look, stats, daily times, puzzles in progress and finished solves are stored on api.quod.app to keep your devices in step.",
            style = t.ui(12f), color = p.inkSoft, modifier = Modifier.padding(start = 4.dp),
        )
    }
    if (confirmSignOut) {
        Confirm(
            title = "Sign out of ${account.username ?: "Quod"}?",
            text = "Your puzzles, stats and stickers stay on this device, and stop syncing until you sign in again.",
            action = "Sign out",
            onConfirm = { confirmSignOut = false; me.onSignOut() },
            onDismiss = { confirmSignOut = false },
        )
    }
}

@Composable
private fun AccountRow(icon: ImageVector, title: String, tint: Color, external: Boolean = false, onClick: () -> Unit) {
    val t = theme
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .pressable(scale = 0.98f, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        QIcon(icon, tint, 20.dp, Modifier.width(22.dp))
        Text(title, style = t.ui(16f, FontWeight.Normal), color = tint, modifier = Modifier.weight(1f))
        if (external) QIcon(QuodIcons.External, t.palette.inkFaint, 14.dp)
    }
}

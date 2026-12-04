package app.quod.games.ui.social

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.quod.game.Clock
import app.quod.game.Day
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.ProfileStore
import app.quod.game.Sticker
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.card
import app.quod.games.ui.components.pressable
import app.quod.games.ui.profile.ProfileHeader
import app.quod.games.ui.state.Days
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import app.quod.online.Account
import app.quod.online.Relation
import kotlinx.coroutines.launch

/**
 * Another player's card: profile, stats, friend management, and the ⋯ menu with Block and
 * Report, as Google Play's user-generated-content rules ask. SudokuGame `PlayerSheet`.
 */
@Composable
fun PlayerSheet(account: Account, profile: ProfileStore, username: String, onClose: () -> Unit, onSticker: (Sticker) -> Unit) {
    val t = theme
    val p = t.palette
    val feedback = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val model = remember(username) { PlayerModel(account, username) }
    var menu by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    LaunchedEffect(username) { model.fetch() }

    fun perform(success: HapticEvent, action: suspend PlayerModel.() -> Boolean, then: (Boolean) -> Unit = {}) {
        scope.launch {
            val ok = model.action()
            feedback.play(outcomeHaptic(ok, success))
            then(ok)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp)) {
            HeaderAction("Done", onClick = onClose)
            val page = model.page
            if (page != null && page.relation != Relation.Self) {
                Box(Modifier.align(Alignment.CenterEnd)) {
                    Box(
                        Modifier.size(48.dp).pressable(scale = 0.9f, haptic = HapticEvent.Tick) { menu = true }.semantics { contentDescription = "More, block or report" },
                        contentAlignment = Alignment.Center,
                    ) { QIcon(QuodIcons.More, p.accent, 26.dp) }
                    DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = p.surface) {
                        DropdownMenuItem(
                            text = { Text("Block $username", style = t.ui(15f, FontWeight.Medium), color = p.error) },
                            leadingIcon = { QIcon(QuodIcons.Block, p.error, 20.dp) },
                            onClick = { menu = false; confirmBlock = true },
                        )
                        DropdownMenuItem(
                            text = { Text("Report", style = t.ui(15f, FontWeight.Medium), color = p.ink) },
                            leadingIcon = { QIcon(QuodIcons.Flag, p.ink, 20.dp) },
                            onClick = { menu = false; reporting = true },
                        )
                    }
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            val page = model.page
            val loadError = model.loadError
            when {
                page != null -> {
                    val joined = page.profile.joined?.let(Day::parse)?.let { "Joined ${Days.shortTitle(it)}" }
                    ProfileHeader(
                        page.profile.look, page.profile.username,
                        username = page.profile.username,
                        localAvatarData = if (page.relation == Relation.Self) profile.localAvatarData else null,
                        subtitle = joined,
                        onSelectSticker = onSticker,
                    )
                    page.profile.stats?.let { stats ->
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Tile("${stats.streak}", "Streak", QuodIcons.FlameFill, Modifier.weight(1f))
                                Tile("${stats.solved}", "Solved", QuodIcons.Verified, Modifier.weight(1f))
                                Tile("${stats.stickers}", "Stickers", QuodIcons.Star, Modifier.weight(1f))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Tile(stats.best.easy?.let { Clock.format(it.toDouble()) } ?: "—", "Easy best", null, Modifier.weight(1f))
                                Tile(stats.best.medium?.let { Clock.format(it.toDouble()) } ?: "—", "Medium best", null, Modifier.weight(1f))
                                Tile(stats.best.hard?.let { Clock.format(it.toDouble()) } ?: "—", "Hard best", null, Modifier.weight(1f))
                            }
                        }
                    }
                    when (page.relation) {
                        Relation.Self -> Unit
                        Relation.Blocked -> SecondaryButton("Unblock $username", p.ink, { perform(HapticEvent.Place, { unblock() }) })
                        Relation.Friends -> SecondaryButton("Remove friend", p.error, { confirmRemove = true })
                        Relation.Outgoing -> SecondaryButton("Cancel friend request", p.inkSoft, { perform(HapticEvent.Erase, { removeFriend() }) })
                        Relation.Incoming -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SecondaryButton("Decline", p.ink, { perform(HapticEvent.Erase, { removeFriend() }) }, Modifier.weight(1f), height = 50.dp)
                            PrimaryButton("Accept request", { perform(HapticEvent.Place, { addFriend() }) }, Modifier.weight(1f))
                        }
                        Relation.None -> PrimaryButton("Add friend", { perform(HapticEvent.Place, { addFriend() }) })
                    }
                    model.note?.let {
                        Text(it, style = t.ui(13f), color = p.inkSoft, textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
                loadError != null -> Column(
                    Modifier.padding(top = 60.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    QIcon(QuodIcons.Person, p.inkFaint, 32.dp)
                    Text(loadError, style = t.ui(14f), color = p.inkSoft, textAlign = TextAlign.Center)
                    SmallAction("Try again", { scope.launch { model.fetch() } })
                }
                else -> CircularProgressIndicator(color = p.accent, modifier = Modifier.padding(60.dp))
            }
        }
    }

    if (confirmRemove) {
        Confirm(
            title = "Remove $username from friends?", text = null, action = "Remove friend",
            onConfirm = { confirmRemove = false; perform(HapticEvent.Erase, { removeFriend() }) },
            onDismiss = { confirmRemove = false },
        )
    }
    if (confirmBlock) {
        Confirm(
            title = "Block $username?", text = "They won’t see you on leaderboards or search, and any friendship will end.", action = "Block",
            onConfirm = { confirmBlock = false; perform(HapticEvent.Erase, { block() }) { ok -> if (ok) onClose() } },
            onDismiss = { confirmBlock = false },
        )
    }
    if (reporting) {
        val reason = rememberTextFieldState()
        AlertDialog(
            onDismissRequest = { reporting = false },
            containerColor = p.surface,
            title = { Text("Report $username", style = t.ui(18f, FontWeight.SemiBold), color = p.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Reports go to the people who run Quod.", style = t.ui(15f), color = p.inkSoft)
                    FieldBox { QuodTextField(reason, "What’s wrong?", autoCorrect = true) }
                }
            },
            confirmButton = {
                TextButton({
                    reporting = false
                    val text = reason.text.toString()
                    perform(HapticEvent.Place, { report(text) })
                }) { Text("Send", style = t.ui(15f, FontWeight.SemiBold), color = p.accent) }
            },
            dismissButton = { TextButton({ reporting = false }) { Text("Cancel", style = t.ui(15f, FontWeight.SemiBold), color = p.ink) } },
        )
    }
}

@Composable
private fun Tile(value: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, modifier: Modifier) {
    val t = theme
    Column(modifier.card(12.dp).semantics(mergeDescendants = true) { }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (icon != null) QIcon(icon, t.palette.accent, 13.dp)
            Text(value, style = t.clock(18f), color = t.palette.ink, maxLines = 1)
        }
        Text(label, style = t.ui(11f), color = t.palette.inkSoft, maxLines = 1)
    }
}

/** A destructive confirmation, in the app's look. */
@Composable
fun Confirm(title: String, text: String?, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val t = theme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = t.palette.surface,
        title = { Text(title, style = t.ui(18f, FontWeight.SemiBold), color = t.palette.ink) },
        text = text?.let { { Text(it, style = t.ui(15f), color = t.palette.inkSoft) } },
        confirmButton = { TextButton(onConfirm) { Text(action, style = t.ui(15f, FontWeight.SemiBold), color = t.palette.error) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", style = t.ui(15f, FontWeight.SemiBold), color = t.palette.ink) } },
    )
}

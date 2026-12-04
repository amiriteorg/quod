package app.quod.games.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.ProfileStore
import app.quod.game.Sticker
import app.quod.game.StickerCatalog
import app.quod.games.ui.components.ProgressBar
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.card
import app.quod.games.ui.components.currentLocale
import app.quod.games.ui.components.pressable
import app.quod.games.ui.settings.Segmented
import app.quod.games.ui.social.Page
import app.quod.games.ui.social.StickerActions
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.hex
import app.quod.games.ui.theme.theme
import app.quod.online.Account
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private enum class StickerFilter(val title: String) { All("All"), Unlocked("Unlocked"), Locked("Locked"), Holo("Holo") }

/** Every sticker, earned ones in color, with filters; tap for its card. SudokuGame `StickerBookView`. */
@Composable
fun StickerBookPage(profile: ProfileStore, onBack: () -> Unit, onSticker: (Sticker) -> Unit) {
    val t = theme
    val p = t.palette
    val state by profile.state.collectAsState()
    var filter by rememberSaveable { mutableStateOf(StickerFilter.All) }
    // Leaving the book marks new stickers seen, as iOS does on disappear.
    DisposableEffect(Unit) { onDispose { profile.markSeen() } }
    val total = StickerCatalog.all.size
    val owned = state.stickers.size
    val holo = StickerCatalog.all.filter { it.rarity == Sticker.Rarity.Holo }
    val shown = StickerCatalog.all.filter { s ->
        val has = state.stickers[s.id] != null
        when (filter) {
            StickerFilter.All -> true
            StickerFilter.Unlocked -> has
            StickerFilter.Locked -> !has
            StickerFilter.Holo -> s.rarity == Sticker.Rarity.Holo
        }
    }
    Page("Stickers", onBack = onBack) {
        Column(Modifier.fillMaxWidth().card(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$owned of $total collected", style = t.ui(16f, FontWeight.SemiBold), color = p.ink, modifier = Modifier.weight(1f))
                Text("${holo.count { state.stickers[it.id] != null }}/${holo.size} holo", style = t.clock(13f, FontWeight.Medium), color = p.inkSoft)
            }
            ProgressBar(if (total > 0) owned.toFloat() / total else 0f)
        }
        Segmented(StickerFilter.entries, filter, { it.title }) { filter = it }
        if (shown.isEmpty()) {
            Column(Modifier.fillMaxWidth().heightIn(min = 160.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                QIcon(QuodIcons.Sparkles, p.inkFaint, 26.dp)
                Text(if (filter == StickerFilter.Locked) "You’ve collected every sticker!" else "None here yet.", style = t.ui(14f), color = p.inkSoft)
            }
        } else {
            Grid(shown, 4, spacing = 12.dp) { sticker ->
                val has = state.stickers[sticker.id] != null
                Column(
                    Modifier.fillMaxWidth().pressable(scale = 0.94f, haptic = HapticEvent.Tick) { onSticker(sticker) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box {
                        StickerView(sticker, 64.dp, locked = !has)
                        if (sticker.id in state.unseen) Box(Modifier.align(Alignment.TopEnd).offset(2.dp, (-2).dp).size(10.dp).background(p.accent, CircleShape))
                    }
                    Text(if (has) sticker.name else "?", style = t.ui(11f, FontWeight.Medium), color = if (has) p.ink else p.inkFaint, textAlign = TextAlign.Center, maxLines = 2, minLines = 2)
                }
            }
        }
    }
}

/**
 * One sticker, large. With [equip] (your own stickers) it offers "Use as avatar" and the showcase,
 * which change the look here and on the account. SudokuGame `StickerDetailSheet`.
 */
@Composable
fun StickerDetail(sticker: Sticker, profile: ProfileStore, account: Account, equip: Boolean) {
    val t = theme
    val p = t.palette
    val feedback = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val state by profile.state.collectAsState()
    val actions = remember(profile, account) { StickerActions(profile, account) }
    val owned = if (equip) state.stickers[sticker.id] != null else true
    val unlocked: Instant? = state.stickers[sticker.id]
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        StickerView(sticker, 142.dp, locked = !owned)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (owned) sticker.name else "Locked", style = t.ui(22f, FontWeight.Bold), color = p.ink)
            val (label, color) = when (sticker.rarity) {
                Sticker.Rarity.Common -> "Common" to p.inkSoft
                Sticker.Rarity.Rare -> "Rare" to p.accent
                Sticker.Rarity.Holo -> "Holo" to hex(0xB86BFF)
            }
            Text(
                label.uppercase(currentLocale), style = t.ui(10f, FontWeight.Bold).copy(letterSpacing = 0.08.em), color = color,
                modifier = Modifier.background(color.copy(alpha = 0.14f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        Text(sticker.hint, style = t.ui(15f), color = p.inkSoft, textAlign = TextAlign.Center)
        if (owned && unlocked != null && unlocked.epochSecond > 1) {
            val day = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(currentLocale).format(unlocked.atZone(ZoneId.systemDefault()))
            Text("Unlocked $day", style = t.ui(12f, FontWeight.Medium), color = p.accent)
        }
        if (equip && owned) {
            val isAvatar = state.look.avatarSticker == sticker.id && !state.hasLocalAvatar && state.look.avatarImageVersion == null
            val inShowcase = sticker.id in state.look.showcase
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill(
                    if (isAvatar) QuodIcons.Check else QuodIcons.Person,
                    if (isAvatar) "Avatar" else "Use as avatar",
                    if (isAvatar) p.inkSoft else p.accentInk,
                    Modifier.weight(1f),
                    fill = if (isAvatar) p.surfaceHigh else p.accent,
                    wide = true,
                ) {
                    if (!isAvatar) {
                        feedback.play(HapticEvent.Place)
                        scope.launch { actions.useAsAvatar(sticker) }
                    }
                }
                Pill(if (inShowcase) QuodIcons.Star else QuodIcons.StarOutline, if (inShowcase) "In showcase" else "Showcase", p.ink, Modifier.weight(1f), wide = true) {
                    feedback.play(HapticEvent.Place)
                    scope.launch { actions.toggleShowcase(sticker) }
                }
            }
        }
    }
}

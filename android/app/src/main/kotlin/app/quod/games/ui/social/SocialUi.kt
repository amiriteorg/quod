package app.quod.games.ui.social

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.quod.game.Clock
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.TitleCatalog
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.ThemedBackground
import app.quod.games.ui.components.card
import app.quod.games.ui.components.pressable
import app.quod.games.ui.play.GlassButton
import app.quod.games.ui.profile.AvatarView
import app.quod.games.ui.profile.look
import app.quod.games.ui.state.spokenTime
import app.quod.games.ui.theme.hex
import app.quod.games.ui.theme.theme
import app.quod.online.LeaderboardEntry

/*
 * Small pieces the online screens share, in the app's own look: capsule buttons, notice cards,
 * board rows, and a full-screen page with a back button.
 */

/** The wide capsule that confirms a form. Shows a spinner while [busy]. */
@Composable
fun PrimaryButton(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    destructive: Boolean = false,
) {
    val t = theme
    val p = t.palette
    val fill = if (destructive) p.error else p.accent
    val ink = if (destructive) p.errorInk else p.accentInk
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .pressable(enabled = enabled && !busy, scale = 0.97f, onClick = onClick)
            .background(fill.copy(alpha = if (enabled) 1f else 0.45f), if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape)
            .semantics { if (busy) contentDescription = "$title, working" },
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(color = ink, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        else Text(title, style = t.ui(17f, FontWeight.SemiBold), color = ink, maxLines = 1)
    }
}

/** A full-width capsule on the raised surface (secondary actions on a player card). */
@Composable
fun SecondaryButton(title: String, ink: Color, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 48.dp) {
    val t = theme
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = height)
            .pressable(scale = 0.97f, onClick = onClick)
            .background(t.palette.surfaceHigh, if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape),
        contentAlignment = Alignment.Center,
    ) { Text(title, style = t.ui(15f, FontWeight.SemiBold), color = ink, maxLines = 1) }
}

/** A small accent capsule in a row: Add, Accept. Its touch area is 48dp tall. */
@Composable
fun SmallAction(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, quiet: Boolean = false, enabled: Boolean = true, description: String? = null) {
    val t = theme
    val p = t.palette
    Box(
        modifier
            .heightIn(min = 48.dp)
            .pressable(enabled = enabled, scale = 0.94f, haptic = null, onClick = onClick)
            .then(if (description != null) Modifier.clearAndSetSemantics { contentDescription = description } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title,
            style = t.ui(if (quiet) 13f else 14f, FontWeight.SemiBold),
            color = if (quiet) p.inkSoft else p.accentInk,
            maxLines = 1,
            modifier = Modifier
                .background((if (quiet) p.surfaceHigh else p.accent).copy(alpha = if (enabled) 1f else 0.5f), if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape)
                .padding(horizontal = if (quiet) 12.dp else 14.dp, vertical = 7.dp),
        )
    }
}

/** A card with an icon and a sentence: empty, offline and error states. [action] adds a "Try again" style button. */
@Composable
fun NoticeCard(icon: ImageVector, text: String, modifier: Modifier = Modifier, title: String? = null, action: Pair<String, () -> Unit>? = null) {
    val t = theme
    val p = t.palette
    Column(
        modifier.fillMaxWidth().heightIn(min = 150.dp).card(20.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        QIcon(icon, p.inkFaint, 28.dp)
        if (title != null) Text(title, style = t.ui(17f, FontWeight.SemiBold), color = p.ink, textAlign = TextAlign.Center)
        Text(text, style = t.ui(14f), color = p.inkSoft, textAlign = TextAlign.Center)
        if (action != null) SmallAction(action.first, action.second)
    }
}

/** "Loading times…" with a spinner. */
@Composable
fun LoadingBlock(text: String) {
    val t = theme
    Column(
        Modifier.fillMaxWidth().heightIn(min = 150.dp).semantics(mergeDescendants = true) { },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        CircularProgressIndicator(color = t.palette.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
        Text(text, style = t.ui(13f), color = t.palette.inkFaint)
    }
}

/** An error line under a form, in the error color, read out when it appears. */
@Composable
fun ErrorLine(text: String, modifier: Modifier = Modifier) {
    val t = theme
    Row(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        QIcon(QuodIcons.ErrorCircle, t.palette.error, 18.dp)
        Text(text, style = t.ui(14f, FontWeight.Medium), color = t.palette.error, modifier = Modifier.weight(1f))
    }
}

private val podium = listOf(hex(0xE0A800), hex(0x9AA6B4), hex(0xC27A45))

/** Gold, silver and bronze for the top three; a plain number after. */
@Composable
fun RankBadge(rank: Int) {
    val t = theme
    if (rank in 1..3) {
        val color = podium[rank - 1]
        Box(Modifier.size(28.dp).background(color.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            Text("$rank", style = t.clock(14f, FontWeight.Bold), color = color)
        }
    } else {
        Text("$rank", style = t.clock(14f), color = t.palette.inkSoft, textAlign = TextAlign.Center, modifier = Modifier.width(28.dp))
    }
}

/** One line of a board. [onClick] opens the player's card; null (the public board) is read-only. */
@Composable
fun LeaderRow(entry: LeaderboardEntry, isMe: Boolean, onClick: (() -> Unit)?) {
    val t = theme
    val p = t.palette
    val mistakes = if (entry.mistakes == 0) "clean" else "${entry.mistakes} ${if (entry.mistakes == 1) "mistake" else "mistakes"}"
    val spoken = "Number ${entry.rank}, ${entry.username}${if (isMe) ", you" else ""}, ${spokenTime(entry.seconds.toDouble())}, $mistakes"
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onClick != null) Modifier.pressable(scale = 0.98f, onClickLabel = "Open profile", onClick = onClick) else Modifier)
            .background(if (isMe) p.accent.copy(alpha = 0.09f) else Color.Transparent, RoundedCornerShape(12.dp))
            .clearAndSetSemantics { contentDescription = spoken }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RankBadge(entry.rank)
        AvatarView(entry.avatar.look, 38.dp, username = entry.username)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(entry.username, style = t.ui(16f, if (isMe) FontWeight.Bold else FontWeight.SemiBold), color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (isMe) Text("you", style = t.ui(10f, FontWeight.Bold), color = p.accentInk, modifier = Modifier.background(p.accent, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp))
            }
            TitleCatalog.name(entry.title)?.let { Text(it, style = t.ui(11f, FontWeight.Medium), color = p.inkSoft, maxLines = 1) }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(Clock.format(entry.seconds.toDouble()), style = t.clock(16f), color = p.ink)
            if (entry.mistakes == 0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    QIcon(QuodIcons.Sparkles, p.inkFaint, 10.dp)
                    Text("clean", style = t.ui(10f, FontWeight.Medium), color = p.inkFaint)
                }
            } else {
                Text(mistakes, style = t.ui(10f, FontWeight.Medium), color = p.inkSoft)
            }
        }
    }
}

/** A full-screen page over the tabs with a back button and a centred title, scrolling its [content]. */
@Composable
fun Page(title: String, onBack: () -> Unit, trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val t = theme
    Box(Modifier.fillMaxSize()) {
        ThemedBackground()
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp)) {
                GlassButton(Modifier.align(Alignment.CenterStart), onClick = onBack) {
                    QIcon(QuodIcons.ChevronLeft, t.palette.accent, 28.dp, contentDescription = "Back")
                }
                Text(title, style = t.ui(17f, FontWeight.SemiBold), color = t.palette.ink, modifier = Modifier.align(Alignment.Center))
                if (trailing != null) Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
            }
            Box(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 8.dp, bottom = 32.dp)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    content = content,
                )
            }
        }
    }
}

/** A text action for a page header ("Save"), 48dp tall. */
@Composable
fun HeaderAction(title: String, enabled: Boolean = true, onClick: () -> Unit) {
    val t = theme
    Box(Modifier.heightIn(min = 48.dp).pressable(enabled = enabled, scale = 0.95f, haptic = null, onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(title, style = t.ui(17f, FontWeight.SemiBold), color = t.palette.accent.copy(alpha = if (enabled) 1f else 0.45f))
    }
}

/** Space that keeps a row's trailing controls apart from its text. */
@Composable
fun Gap(width: Dp = 4.dp) = Spacer(Modifier.width(width))

/** The haptic for an action's outcome, as iOS plays them. */
fun outcomeHaptic(ok: Boolean, success: HapticEvent = HapticEvent.Place): HapticEvent = if (ok) success else HapticEvent.Deny

/** Hairline-bordered field surface, as iOS's rounded text fields. */
@Composable
fun FieldBox(modifier: Modifier = Modifier, radius: Dp = 14.dp, content: @Composable () -> Unit) {
    val t = theme
    val shape = RoundedCornerShape(if (t.isPixel) 2.dp else radius)
    Box(modifier.fillMaxWidth().background(t.palette.surface, shape).border(0.5.dp, t.palette.hairline, shape)) { content() }
}

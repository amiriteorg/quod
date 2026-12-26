package app.quod.games.ui.me

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.quod.games.ui.components.DifficultyDots
import app.quod.games.ui.components.Hairline
import app.quod.games.ui.components.ProgressBar
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.SectionLabel
import app.quod.games.ui.components.ThemedTitle
import app.quod.games.ui.components.card
import app.quod.games.ui.components.pressable
import app.quod.game.Accomplishment
import app.quod.game.Accomplishments
import app.quod.game.Clock
import app.quod.games.ui.state.Days
import app.quod.engine.Difficulty
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.games.ui.state.StoreView
import app.quod.games.ui.state.level
import app.quod.game.Trophies
import app.quod.game.Trophy
import app.quod.games.ui.theme.hex
import app.quod.games.ui.theme.mix
import app.quod.games.ui.theme.theme

/**
 * You: profile, accomplishments, stickers, streak, the last year, personal bests (with History),
 * trophies and the account. SudokuGame `MeView`. Without [me] (tests of the offline game) the
 * profile, stickers and account are left out.
 */
@Composable
fun MeScreen(
    store: StoreView,
    onHistory: () -> Unit,
    onTrophy: (Trophy) -> Unit,
    onAccomplishment: (Accomplishment) -> Unit,
    modifier: Modifier = Modifier,
    me: MeOnline? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(28.dp)) {
        if (me != null) MeHeader(me, Modifier.padding(top = 8.dp)) else ThemedTitle("Me", 40f, Modifier.padding(top = 12.dp))
        AccomplishmentList(store, onAccomplishment)
        if (me != null) StickerStrip(me)
        StreakCard(store)
        if (store.records.isNotEmpty()) YearCard(store)
        Bests(store, onHistory)
        TrophyGrid(store, onTrophy)
        if (me != null) AccountSection(me)
    }
}

@Composable
private fun AccomplishmentList(store: StoreView, onOpen: (Accomplishment) -> Unit) {
    val t = theme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Accomplishments", Modifier.weight(1f))
            val reached = Accomplishments.all.sumOf { it.tier(store.value(it)) }
            Text("$reached of ${Accomplishments.all.size * 3}", style = t.clock(13f, FontWeight.Medium), color = t.palette.inkSoft)
        }
        Column(Modifier.fillMaxWidth().card(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Accomplishments.all.forEachIndexed { i, a ->
                AccomplishmentRow(a, store.value(a)) { onOpen(a) }
                if (i != Accomplishments.all.lastIndex) Hairline(start = 58.dp)
            }
        }
    }
}

private val tierColors = listOf(hex(0xC98A4F), hex(0xA9B4C2), hex(0xF0C24F))

@Composable
fun AccomplishmentRow(a: Accomplishment, value: Int?, onTap: (() -> Unit)?) {
    val t = theme
    val p = t.palette
    val tier = a.tier(value)
    val next = a.tiers.getOrNull(tier)
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onTap != null) Modifier.pressable(scale = 0.98f, haptic = HapticEvent.Tick, onClick = onTap) else Modifier)
            .semantics(mergeDescendants = true) { stateDescription = "Tier $tier of 3" }
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(44.dp).background(if (tier > 0) p.accent.copy(alpha = 0.16f) else p.background, CircleShape),
            contentAlignment = Alignment.Center,
        ) { QIcon(QuodIcons.symbol(a.symbol), if (tier > 0) p.accent else p.inkFaint, 20.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(a.name, style = t.ui(15f, FontWeight.SemiBold), color = p.ink, modifier = Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (i in 0 until 3) Box(Modifier.size(14.dp, 5.dp).background(if (i < tier) tierColors[i] else p.hairline, CircleShape))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    next?.let(a.detail) ?: "All 3 tiers complete",
                    style = t.ui(12f), color = if (next == null) p.accent else p.inkSoft,
                    maxLines = 2, modifier = Modifier.weight(1f),
                )
                progressText(a, value, next)?.let { Text(it, style = t.clock(12f, FontWeight.Medium), color = p.inkSoft) }
            }
            if (next != null) ProgressBar(fraction(a, value, next, a.tiers.getOrNull(tier - 1)))
        }
        if (onTap != null) QIcon(QuodIcons.ChevronRight, p.inkFaint, 18.dp)
    }
}

private fun progressText(a: Accomplishment, value: Int?, next: Int?): String? {
    next ?: return null
    return when (a.measure) {
        Accomplishment.Measure.Count -> "${value ?: 0}/$next"
        Accomplishment.Measure.Fastest -> value?.let { "Best ${Clock.format(it.toDouble())}" }
    }
}

private fun fraction(a: Accomplishment, value: Int?, next: Int, previous: Int?): Float {
    value ?: return 0f
    return when (a.measure) {
        Accomplishment.Measure.Count -> minOf(1f, value.toFloat() / next)
        Accomplishment.Measure.Fastest -> {
            val start = (previous ?: (next * 2)).toFloat()
            ((start - value) / (start - next)).coerceIn(0f, 1f)
        }
    }
}

@Composable
private fun StreakCard(store: StoreView) {
    val t = theme
    val p = t.palette
    val today = store.today
    Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.clearAndSetSemantics { contentDescription = "${store.currentStreak}-day streak, longest ${store.longestStreak}" },
        ) {
            QIcon(QuodIcons.FlameFill, if (store.currentStreak > 0) p.accent else p.inkFaint, 34.dp, Modifier.padding(bottom = 6.dp))
            Text("${store.currentStreak}", style = t.clock(48f), color = p.ink)
            Text("day streak", style = t.ui(17f), color = p.inkSoft, modifier = Modifier.padding(bottom = 9.dp).weight(1f))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                Text("${store.longestStreak}", style = t.clock(20f), color = p.ink)
                Text("Longest", style = t.ui(12f), color = p.inkSoft)
            }
        }
        // The last two weeks, oldest first.
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (back in 13 downTo 0) {
                val day = today.adding(-back)
                val done = day in store.streakDays
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    val r = if (t.isPixel) 0.dp else 4.dp
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(26.dp)
                            .background(if (done) p.accent else p.hairline.copy(alpha = 0.7f), RoundedCornerShape(r))
                            .then(
                                if (day == today && !done) Modifier.drawBehind {
                                    val w = 1.5.dp.toPx()
                                    drawRoundRect(
                                        p.accent, Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                                        CornerRadius(r.toPx()), style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))),
                                    )
                                } else Modifier,
                            ),
                    )
                    Text(Days.narrowWeekday(day), style = t.ui(10f), color = if (day == today) p.ink else p.inkFaint)
                }
            }
        }
        Text("Solve any daily on its own day to keep the flame lit.", style = t.ui(12f), color = p.inkSoft)
    }
}

@Composable
private fun Bests(store: StoreView, onHistory: () -> Unit) {
    val t = theme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Personal bests", Modifier.weight(1f))
            Row(
                Modifier.heightIn(min = 48.dp).pressable(scale = 0.96f, onClick = onHistory),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("History", style = t.ui(13f, FontWeight.SemiBold), color = t.palette.accent)
                QIcon(QuodIcons.ChevronRight, t.palette.accent, 16.dp)
            }
        }
        // Three cards side by side when they fit; otherwise one row per level.
        BoxWithConstraints {
            if (maxWidth / 3 >= 108.dp * t.textScale) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (d in Difficulty.entries) BestCard(store, d, Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (d in Difficulty.entries) BestRow(store, d)
                }
            }
        }
        Text("Solves with hints don’t count toward bests or averages.", style = t.ui(12f), color = t.palette.inkSoft, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun BestCard(store: StoreView, d: Difficulty, modifier: Modifier) {
    val t = theme
    val p = t.palette
    Column(modifier.card(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DifficultyDots(d.level)
            Text(d.title, style = t.ui(14f, FontWeight.SemiBold), color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(store.best(d)?.let(Clock::format) ?: "—", style = t.clock(26f), color = p.ink, maxLines = 1)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            StatLine("Average", store.average(d)?.let(Clock::format) ?: "—")
            StatLine("Solved", "${store.solvedCount(d)}")
        }
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    val t = theme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = t.ui(12f), color = t.palette.inkSoft, maxLines = 1, modifier = Modifier.weight(1f))
        Text(value, style = t.clock(12f, FontWeight.Medium), color = t.palette.ink)
    }
}

@Composable
private fun BestRow(store: StoreView, d: Difficulty) {
    val t = theme
    val p = t.palette
    Row(Modifier.fillMaxWidth().card(14.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DifficultyDots(d.level)
                Text(d.title, style = t.ui(14f, FontWeight.SemiBold), color = p.ink)
            }
            Text("Average ${store.average(d)?.let(Clock::format) ?: "—"} · Solved ${store.solvedCount(d)}", style = t.ui(12f), color = p.inkSoft)
        }
        Spacer(Modifier.width(8.dp))
        Text(store.best(d)?.let(Clock::format) ?: "—", style = t.clock(24f), color = p.ink)
    }
}

@Composable
private fun TrophyGrid(store: StoreView, onOpen: (Trophy) -> Unit) {
    val t = theme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Trophies", Modifier.weight(1f))
            Text("${store.trophies.size} of ${Trophies.all.size}", style = t.clock(13f, FontWeight.Medium), color = t.palette.inkSoft)
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in Trophies.all.chunked(3)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (trophy in row) TrophyTile(trophy, store.trophies.containsKey(trophy.id), Modifier.weight(1f)) { onOpen(trophy) }
                }
            }
        }
    }
}

@Composable
private fun TrophyTile(trophy: Trophy, earned: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    val t = theme
    val p = t.palette
    val shape = RoundedCornerShape(if (t.isPixel) 3.dp else 18.dp)
    Column(
        modifier
            .pressable(scale = 0.95f, haptic = HapticEvent.Tick, onClick = onOpen)
            .background(p.surface, shape)
            .border(if (t.isPixel) 2.dp else 0.5.dp, p.hairline, shape)
            .clearAndSetSemantics { contentDescription = "${trophy.name}, ${if (earned) "earned" else "locked"}" }
            .padding(vertical = 14.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Medallion(trophy.symbol, earned, 52.dp)
        Text(
            trophy.name, style = t.ui(12f, FontWeight.SemiBold), color = if (earned) p.ink else p.inkFaint,
            textAlign = TextAlign.Center, maxLines = 2, minLines = 2,
        )
    }
}

/** A struck coin: accent face when earned, a quiet outline when not. */
@Composable
fun Medallion(symbol: String, earned: Boolean, size: Dp) {
    val t = theme
    val p = t.palette
    val shape = if (t.isPixel) RoundedCornerShape(0.dp) else CircleShape
    Box(
        Modifier
            .size(size)
            .then(if (earned && !t.isPixel) Modifier.shadow(8.dp, shape, ambientColor = p.accent.copy(alpha = 0.35f), spotColor = p.accent.copy(alpha = 0.35f)) else Modifier)
            .background(
                if (earned) Brush.linearGradient(listOf(p.accent.mix(Color.White, 0.25f), p.accent)) else Brush.linearGradient(listOf(p.background, p.background)),
                shape,
            )
            .then(
                if (earned) Modifier.padding(3.dp).border(if (t.isPixel) 3.dp else 2.dp, Color.White.copy(alpha = 0.35f), shape)
                else Modifier.border(1.dp, p.hairline, shape),
            ),
        contentAlignment = Alignment.Center,
    ) {
        val numeral = QuodIcons.numeral(symbol)
        when {
            !earned -> QIcon(QuodIcons.Lock, p.inkFaint, size * 0.3f)
            numeral != null -> Text(numeral, style = t.ui(size.value * 0.3f, FontWeight.SemiBold).copy(fontSize = t.fixed(size.value * 0.3f)), color = p.accentInk)
            else -> QIcon(QuodIcons.symbol(symbol), p.accentInk, size * 0.42f)
        }
    }
}

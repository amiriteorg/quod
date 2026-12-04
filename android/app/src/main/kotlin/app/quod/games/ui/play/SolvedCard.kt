package app.quod.games.ui.play

import app.quod.games.ui.state.spokenTime
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.ThemedTitle
import app.quod.games.ui.components.pressable
import app.quod.game.Clock
import app.quod.games.ui.state.Days
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.PuzzleKind
import app.quod.games.data.SudokuRepository
import app.quod.game.Trophy
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import app.quod.game.Sticker
import app.quod.games.ui.profile.StickerView
import app.quod.online.ScoreResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.ui.unit.em
import kotlinx.coroutines.delay

/**
 * The moment after the last digit: time, what it took, what it earned. Pieces arrive in sequence,
 * each with its own small tap. SudokuGame `SolvedView`. A daily's [rank] arrives once the server
 * has taken the score; tapping it opens that day's board ([onShowBoard]).
 */
@Composable
fun SolvedCard(
    result: SudokuRepository.Solve,
    onNext: () -> Unit,
    onDone: () -> Unit,
    reduceMotion: Boolean,
    rank: ScoreResult? = null,
    onShowBoard: (() -> Unit)? = null,
) {
    val t = theme
    val p = t.palette
    val feedback = LocalHaptics.current
    val context = LocalContext.current
    var stage by remember { mutableIntStateOf(0) }
    var shownStreak by remember { mutableIntStateOf(if (result.result.streakGrew) maxOf(0, result.result.streak - 1) else result.result.streak) }
    val rise = remember { Animatable(1f) }

    LaunchedEffect(result) {
        stage = 1
        rise.animateTo(0f, spring(dampingRatio = 0.82f, stiffness = 160f))
    }
    LaunchedEffect(result, "sequence") {
        val beat = if (reduceMotion) 30L else 170L
        delay(beat * 2); stage = 2; feedback.play(HapticEvent.Place)
        delay(beat * 2); stage = 3; if (result.result.isNewBest) feedback.play(HapticEvent.UnitComplete)
        delay(beat * 2); stage = 4
        if (result.result.streakGrew) {
            delay(beat); shownStreak = result.result.streak; feedback.play(HapticEvent.DigitComplete)
        }
        for (i in result.result.earned.take(3).indices) {
            delay(beat * 2); stage = 5 + i; feedback.play(HapticEvent.Tick)
        }
    }

    val kicker = when (val k = result.result.record.kind) {
        is PuzzleKind.Daily -> "Daily · ${Days.shortTitle(k.day)} · ${result.result.record.difficulty.title}"
        is PuzzleKind.Practice -> "Practice #${k.number} · ${result.result.record.difficulty.title}"
    }
    val shape = RoundedCornerShape(if (t.isPixel) 4.dp else 32.dp)

    Box(
        Modifier
            .fillMaxSize()
            .background(p.background.copy(alpha = if (t.isDark) 0.72f else 0.6f))
            // Swallow touches meant for the board underneath, without a semantics node of its own.
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp)
                .padding(bottom = 8.dp)
                .widthIn(max = 520.dp)
                .graphicsLayer { translationY = rise.value * size.height * 1.2f }
                .shadow(30.dp, shape, ambientColor = Color.Black.copy(alpha = 0.18f), spotColor = Color.Black.copy(alpha = 0.18f))
                .background(p.surface, shape)
                .border(if (t.isPixel) 2.dp else 0.5.dp, p.hairline, shape)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(top = 28.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(kicker, style = t.ui(13f), color = p.inkSoft)
                ThemedTitle("Solved", 34f)
            }
            TimeBlock(result, stage)
            RankLine(rank, onShowBoard)
            StatsRow(result, Modifier.alpha(if (stage >= 3) 1f else 0f))
            if (result.result.record.kind.isDaily) StreakLine(shownStreak, Modifier.alpha(if (stage >= 4) 1f else 0f))
            if (result.result.stickers.isNotEmpty()) NewStickers(result.result.stickers, Modifier.alpha(if (stage >= 4) 1f else 0f))
            if (result.result.earned.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                result.result.earned.take(3).forEachIndexed { i, trophy -> TrophyLine(trophy, visible = stage >= 5 + i) }
            }
            Row(Modifier.alpha(if (stage >= 2) 1f else 0f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(52.dp)
                        .pressable {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText(result, kicker))
                            context.startActivity(Intent.createChooser(send, null))
                        }
                        .background(p.surfaceHigh, CircleShape)
                        .semantics { contentDescription = "Share" },
                    contentAlignment = Alignment.Center,
                ) { QIcon(QuodIcons.Share, p.ink, 20.dp) }
                CapsuleButton("Done", p.surfaceHigh, p.ink, Modifier.weight(1f), onDone)
                if (result.hasNext) {
                    CapsuleButton(if (result.result.record.kind.isDaily) "Next daily" else "New puzzle", p.accent, p.accentInk, Modifier.weight(1f), onNext)
                }
            }
        }
    }
}

@Composable
private fun CapsuleButton(title: String, fill: Color, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    val t = theme
    Box(
        modifier
            .heightIn(min = 52.dp)
            .pressable(onClick = onClick)
            .background(fill, if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape),
        contentAlignment = Alignment.Center,
    ) { Text(title, style = t.ui(17f, FontWeight.SemiBold), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
private fun TimeBlock(result: SudokuRepository.Solve, stage: Int) {
    val t = theme
    val p = t.palette
    val timeScale by animateFloatAsState(if (stage >= 2) 1f else 0.94f, spring(0.86f, 270f), label = "time")
    val noteScale by animateFloatAsState(if (stage >= 3) 1f else 0.92f, spring(0.86f, 300f), label = "note")
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            Clock.format(result.result.record.seconds), style = t.clock(64f), color = p.ink,
            modifier = Modifier
                .graphicsLayer { scaleX = timeScale; scaleY = timeScale; alpha = if (stage >= 2) 1f else 0f }
                .semantics { contentDescription = "Time ${spokenTime(result.result.record.seconds)}" },
        )
        Box(Modifier.graphicsLayer { scaleX = noteScale; scaleY = noteScale; alpha = if (stage >= 3) 1f else 0f }) {
            val style = t.ui(13f, FontWeight.SemiBold)
            when {
                result.result.isNewBest -> Row(
                    Modifier.background(p.accent, CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    QIcon(QuodIcons.Star, p.accentInk, 14.dp)
                    Text("New personal best", style = style, color = p.accentInk)
                }
                result.result.record.countsForBest && result.best != null -> Text("Best ${Clock.format(result.best)}", style = style, color = p.inkSoft)
                !result.result.record.countsForBest -> Text("Hinted solves don’t count toward bests", style = style, color = p.inkSoft)
            }
        }
    }
}

/** "#3 of 12 today", once the server has ranked the score; a way to the board. */
@Composable
private fun RankLine(rank: ScoreResult?, onShowBoard: (() -> Unit)?) {
    val t = theme
    val place = rank?.rank
    val total = rank?.total
    AnimatedVisibility(rank != null && rank.ranked && place != null && total != null, enter = fadeIn() + scaleIn(initialScale = 0.95f)) {
        Row(
            Modifier
                .heightIn(min = 48.dp)
                .then(if (onShowBoard != null) Modifier.pressable(scale = 0.95f, onClickLabel = "Show the board", onClick = onShowBoard) else Modifier)
                .semantics(mergeDescendants = true) { contentDescription = "Number $place of $total today" }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            QIcon(QuodIcons.Ranked, t.palette.accent, 16.dp)
            Text("#$place of $total today", style = t.ui(13f, FontWeight.SemiBold), color = t.palette.accent)
            if (onShowBoard != null) QIcon(QuodIcons.ChevronRight, t.palette.accent, 14.dp)
        }
    }
}

/** Stickers this solve unlocked. */
@Composable
private fun NewStickers(stickers: List<Sticker>, modifier: Modifier) {
    val t = theme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (stickers.size == 1) "NEW STICKER" else "NEW STICKERS",
            style = t.ui(12f, FontWeight.Bold).copy(letterSpacing = 0.08.em), color = t.palette.inkSoft,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (sticker in stickers.take(4)) {
                Column(Modifier.widthIn(max = 90.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StickerView(sticker, 62.dp)
                    Text(sticker.name, style = t.ui(11f), color = t.palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun StatsRow(result: SudokuRepository.Solve, modifier: Modifier) {
    val t = theme
    val p = t.palette
    Row(
        modifier
            .fillMaxWidth()
            .background(p.background.copy(alpha = 0.6f), RoundedCornerShape(if (t.isPixel) 2.dp else 16.dp))
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun stat(value: String, label: String) = Column(
            Modifier.weight(1f).padding(horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            // "Hidden single" is wider than a third of the card: shrink a little rather than cut it (iOS minimumScaleFactor 0.6).
            val style = t.ui(17f, FontWeight.SemiBold).copy(color = p.ink)
            BasicText(value, style = style, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.6f, maxFontSize = style.fontSize))
            Text(label, style = t.ui(12f), color = p.inkSoft, maxLines = 1)
        }
        val divider = @Composable { Box(Modifier.width(0.5.dp).heightIn(min = 30.dp).background(p.hairline)) }
        stat("${result.result.record.mistakes}", if (result.result.record.mistakes == 1) "Mistake" else "Mistakes")
        divider()
        stat("${result.result.record.hints}", if (result.result.record.hints == 1) "Hint" else "Hints")
        divider()
        stat(result.hardest?.title ?: "—", "Hardest step")
    }
}

@Composable
private fun StreakLine(streak: Int, modifier: Modifier) {
    val t = theme
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QIcon(QuodIcons.FlameFill, t.palette.accent, 22.dp)
        AnimatedContent(streak, transitionSpec = { slideInVertically { it } + fadeIn() togetherWith slideOutVertically { -it } + fadeOut() }, label = "streak") {
            Text("$it", style = t.clock(20f), color = t.palette.ink)
        }
        Text("day streak", style = t.ui(15f), color = t.palette.inkSoft)
    }
}

@Composable
private fun TrophyLine(trophy: Trophy, visible: Boolean) {
    val t = theme
    val p = t.palette
    val shift by animateFloatAsState(if (visible) 0f else 10f, spring(0.86f, 300f), label = "trophy")
    Row(
        Modifier.fillMaxWidth().graphicsLayer { alpha = if (visible) 1f else 0f; translationY = shift * density },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(34.dp).background(p.accent, CircleShape), contentAlignment = Alignment.Center) {
            val numeral = QuodIcons.numeral(trophy.symbol)
            if (numeral != null) Text(numeral, style = t.ui(12f, FontWeight.SemiBold), color = p.accentInk)
            else QIcon(QuodIcons.symbol(trophy.symbol), p.accentInk, 18.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(trophy.name, style = t.ui(15f, FontWeight.SemiBold), color = p.ink)
            Text(trophy.detail, style = t.ui(12f), color = p.inkSoft)
        }
        Spacer(Modifier.width(0.dp))
    }
}

private fun shareText(result: SudokuRepository.Solve, kicker: String): String {
    val r = result.result.record
    val lines = mutableListOf("Quod · Sudoku", kicker, "⏱ ${Clock.format(r.seconds)}")
    val extras = buildList {
        if (r.mistakes == 0) add("no mistakes")
        if (r.hints == 0) add("no hints")
    }
    if (extras.isNotEmpty()) lines[2] = lines[2] + " · " + extras.joinToString(", ")
    if (r.kind.isDaily && result.result.streak > 1) lines += "🔥 ${result.result.streak} day streak"
    return lines.joinToString("\n")
}

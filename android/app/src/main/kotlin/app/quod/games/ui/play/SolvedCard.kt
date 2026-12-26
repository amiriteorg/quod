package app.quod.games.ui.play

import app.quod.games.ui.state.spokenTime
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.Pill
import app.quod.games.ui.components.Stat
import app.quod.games.ui.components.StatRow
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.ThemedTitle
import app.quod.games.ui.components.pressable
import app.quod.game.Clock
import app.quod.games.ui.state.Days
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.SolveShare
import app.quod.game.SolveStory
import app.quod.games.data.SudokuRepository
import app.quod.game.Trophy
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import app.quod.game.Sticker
import app.quod.games.ui.profile.StickerView
import app.quod.games.ui.review.Fingerprint
import app.quod.games.ui.review.shareSolve
import app.quod.online.ScoreResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.ui.unit.em
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    /** Opens the replay, from the solve's picture. */
    onReview: () -> Unit = {},
) {
    val t = theme
    val p = t.palette
    val scope = rememberCoroutineScope()
    val story = remember(result) { result.log?.let(SolveStory::of) }
    // The picture fills in, first digit to last, as the card lands.
    val filled = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val feedback = LocalHaptics.current
    val context = LocalContext.current
    var stage by remember { mutableIntStateOf(0) }
    var shownStreak by remember { mutableIntStateOf(if (result.result.streakGrew) maxOf(0, result.result.streak - 1) else result.result.streak) }
    val rise = remember { Animatable(1f) }

    LaunchedEffect(result) {
        stage = 1
        rise.animateTo(0f, spring(dampingRatio = 0.82f, stiffness = 160f))
    }
    LaunchedEffect(result, "picture") { filled.animateTo(1f, tween(1600, delayMillis = 250, easing = FastOutSlowInEasing)) }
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

    val record = result.result.record
    val kicker = SolveShare.title(record) { Days.shortTitle(it) }
    val shape = RoundedCornerShape(if (t.isPixel) 4.dp else 32.dp)

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(p.background.copy(alpha = if (t.isDark) 0.72f else 0.6f))
            // Swallow touches meant for the board underneath, without a semantics node of its own.
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        // A phone on its side: the picture beside the time, or it would push the time out of view.
        val short = maxWidth > maxHeight && maxHeight < 480.dp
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
                .padding(horizontal = 24.dp),
        ) {
            // Early solves bring stickers and trophies, and those can outgrow a small screen: then they
            // scroll, fading out above the buttons, which stay in reach.
            val scroll = rememberScrollState()
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .fadingBelow(scroll)
                    .verticalScroll(scroll)
                    .padding(top = 28.dp, bottom = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                val picture = @Composable { if (story != null) Picture(story, { filled.value }, badge = stage >= 4, onReview) }
                val title = @Composable {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(kicker, style = t.ui(13f), color = p.inkSoft)
                        ThemedTitle("Solved", 34f)
                    }
                }
                if (short) {
                    Row(horizontalArrangement = Arrangement.spacedBy(44.dp), verticalAlignment = Alignment.CenterVertically) {
                        picture()
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            title()
                            TimeBlock(result, stage)
                        }
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        picture()
                        title()
                    }
                    TimeBlock(result, stage)
                }
                RankLine(rank, onShowBoard)
                StatRow(
                    listOf(
                        Stat("${record.mistakes}", if (record.mistakes == 1) "Mistake" else "Mistakes"),
                        Stat("${record.hints}", if (record.hints == 1) "Hint" else "Hints"),
                    ),
                    Stat(result.hardest?.title ?: "—", "Hardest step"),
                    Modifier
                        .alpha(if (stage >= 3) 1f else 0f)
                        .fillMaxWidth()
                        .background(p.background.copy(alpha = 0.6f), RoundedCornerShape(if (t.isPixel) 2.dp else 16.dp))
                        .padding(vertical = 12.dp, horizontal = 6.dp),
                    dividers = true,
                )
                if (record.kind.isDaily) StreakLine(shownStreak, Modifier.alpha(if (stage >= 4) 1f else 0f))
                if (result.result.stickers.isNotEmpty()) NewStickers(result.result.stickers, Modifier.alpha(if (stage >= 4) 1f else 0f))
                if (result.result.earned.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    result.result.earned.take(3).forEachIndexed { i, trophy -> TrophyLine(trophy, visible = stage >= 5 + i) }
                }
            }
            Row(
                Modifier.alpha(if (stage >= 2) 1f else 0f).padding(bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(52.dp)
                        .pressable { scope.launch { shareSolve(context, record, result.givens, story?.order, result.result.streak, t) } }
                        .background(p.surfaceHigh, CircleShape)
                        .semantics { contentDescription = "Share" },
                    contentAlignment = Alignment.Center,
                ) { QIcon(QuodIcons.Share, p.ink, 20.dp) }
                Pill("Done", Modifier.weight(1f), fill = p.surfaceHigh, ink = p.ink, minHeight = 52.dp, onClick = onDone)
                if (result.hasNext) Pill(if (record.kind.isDaily) "Next daily" else "New puzzle", Modifier.weight(1f), minHeight = 52.dp, onClick = onNext)
            }
        }
    }
}

/** Fades the content out at the bottom edge for as long as there is more of it below. */
@Composable
private fun Modifier.fadingBelow(scroll: ScrollState): Modifier {
    val fade by animateFloatAsState(if (scroll.canScrollForward) 1f else 0f, tween(150), label = "fade")
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val height = 28.dp.toPx()
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Black.copy(alpha = 1 - fade)), startY = size.height - height, endY = size.height),
                blendMode = BlendMode.DstIn,
            )
        }
}

/** The solve as it was filled in, faint to full. It opens the replay. */
@Composable
private fun Picture(story: SolveStory, progress: () -> Float, badge: Boolean, onReview: () -> Unit) {
    val p = theme.palette
    val shown by animateFloatAsState(if (badge) 1f else 0f, tween(200), label = "badge")
    Box(
        Modifier
            .size(112.dp)
            .pressable(onClick = onReview)
            .semantics { contentDescription = "Replay the solve" },
    ) {
        Fingerprint(story.givens, story.order, Modifier.size(112.dp), progress)
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 10.dp, y = 10.dp)
                .alpha(shown)
                .size(28.dp)
                .background(p.surface, CircleShape)
                .padding(3.dp)
                .background(p.accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) { QIcon(QuodIcons.Play, p.accentInk, 15.dp) }
    }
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

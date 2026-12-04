package app.quod.games.ui.social

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.quod.game.Clock
import app.quod.game.Day
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.PuzzleKind
import app.quod.game.PuzzleSeed
import app.quod.game.StickerCatalog
import app.quod.games.data.OnlineServices
import app.quod.games.ui.BoardFocus
import app.quod.games.ui.components.Hairline
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.SectionLabel
import app.quod.games.ui.components.ThemedTitle
import app.quod.games.ui.components.card
import app.quod.games.ui.components.pressable
import app.quod.games.ui.profile.AvatarView
import app.quod.games.ui.profile.StickerView
import app.quod.games.ui.profile.look
import app.quod.games.ui.settings.Segmented
import app.quod.games.ui.state.Days
import app.quod.games.ui.state.StoreView
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import app.quod.games.ui.today.DifficultyPicker
import app.quod.online.Account
import app.quod.online.Relation
import app.quod.online.RemoteProfile
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The Friends tab: the day's leaderboards and your friends when signed in; today's public board
 * and an invitation when not. SudokuGame `SocialView`.
 *
 * [revision] reloads the panels (pull to refresh, a player card closing). [focus] opens the board on
 * a given day and level (the Solved card's rank) and is handed back through [onFocusUsed].
 */
@Composable
fun FriendsScreen(
    online: OnlineServices,
    store: StoreView,
    revision: Int,
    focus: BoardFocus?,
    onFocusUsed: () -> Unit,
    onSignIn: () -> Unit,
    onPlayer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = theme
    val p = t.palette
    val state by online.account.state.collectAsState()
    var section by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(focus) { if (focus != null) section = 0 }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(22.dp)) {
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            ThemedTitle("Friends", 40f, Modifier.weight(1f))
            state.username?.let { handle ->
                Text(
                    "@$handle", style = t.ui(13f, FontWeight.SemiBold), color = p.inkSoft,
                    modifier = Modifier
                        .background(p.surface, CircleShape)
                        .border(0.5.dp, p.hairline, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        if (state.isSignedIn) {
            val requests = state.incomingRequests
            Segmented(listOf(0, 1), section, { if (it == 0) "Leaderboard" else if (requests > 0) "Friends ($requests)" else "Friends" }) { section = it }
            if (section == 0) LeaderboardPanel(online, store, revision, focus, onFocusUsed, onPlayer)
            else FriendsPanel(online.account, revision, onPlayer)
        } else {
            SignedOutCard(onSignIn)
            PublicLeaderboardPanel(online, store, revision)
        }
    }
}

@Composable
private fun SignedOutCard(onSignIn: () -> Unit) {
    val t = theme
    Column(Modifier.fillMaxWidth().card(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(Modifier.padding(top = 10.dp)) {
            listOf("habit", "deep", "star").forEachIndexed { i, id ->
                StickerCatalog.sticker(id)?.let { StickerView(it, 70.dp, Modifier.offset(x = (-14 * i).dp)) }
            }
        }
        Text("Race your friends on the daily", style = t.ui(20f, FontWeight.Bold), color = t.palette.ink, textAlign = TextAlign.Center)
        Text(
            "Same three grids for everyone, every day. Upload your own avatar, see who was fastest, add friends by username, and show off your stickers.",
            style = t.ui(15f), color = t.palette.inkSoft, textAlign = TextAlign.Center,
        )
        PrimaryButton("Create account or sign in", onSignIn)
    }
}

// MARK: Leaderboard

/** Any day's times for one level, worldwide or among friends. SudokuGame `LeaderboardPanel`. */
@Composable
private fun LeaderboardPanel(
    online: OnlineServices,
    store: StoreView,
    revision: Int,
    focus: BoardFocus?,
    onFocusUsed: () -> Unit,
    onPlayer: (String) -> Unit,
) {
    val t = theme
    val p = t.palette
    val account = online.account
    val me by account.state.collectAsState()
    val syncRevision by online.sync.syncRevision.collectAsState()
    val connected by online.online.collectAsState()
    val today = store.today
    var dayKey by rememberSaveable { mutableStateOf<String?>(null) }
    var difficulty by rememberSaveable { mutableStateOf(LeaderboardModel.initialDifficulty(store.dailiesSolved(today))) }
    var friendsOnly by rememberSaveable { mutableStateOf(false) }
    val model = remember(account) { LeaderboardModel(account) }
    val scope = rememberCoroutineScope()
    val shown = dayKey?.let(Day::parse)?.takeIf { it <= today } ?: today

    LaunchedEffect(focus) {
        if (focus != null) {
            dayKey = focus.day.key
            difficulty = focus.difficulty
            friendsOnly = false
            onFocusUsed()
        }
    }
    LaunchedEffect(shown.key, difficulty, friendsOnly, revision, store.records.size, syncRevision, connected) {
        model.load(shown, difficulty, friendsOnly)
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DayStep(QuodIcons.ChevronLeft, "Previous day", LeaderboardModel.step(shown, -1, today) != null) {
                LeaderboardModel.step(shown, -1, today)?.let { dayKey = it.key }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (shown == today) "Today" else Days.longTitle(shown), style = t.ui(16f, FontWeight.SemiBold), color = p.ink)
                if (shown < today) {
                    Text(
                        "Back to today", style = t.ui(11f, FontWeight.SemiBold), color = p.accent,
                        modifier = Modifier.pressable(scale = 0.95f, haptic = HapticEvent.Tick) { dayKey = null }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            DayStep(QuodIcons.ChevronRight, "Next day", LeaderboardModel.step(shown, 1, today) != null) {
                LeaderboardModel.step(shown, 1, today)?.let { dayKey = it.key }
            }
        }
        DifficultyPicker(difficulty, { difficulty = it }) { d -> store.status(PuzzleKind.Daily(shown), d) }
        Segmented(listOf(false, true), friendsOnly, { if (it) "Friends" else "Everyone" }) { friendsOnly = it }

        val board = model.board
        if (board != null) {
            val mine = board.me
            if (mine != null) {
                Row(Modifier.fillMaxWidth().card(14.dp).semantics(mergeDescendants = true) { }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("YOUR RANK", style = t.ui(10f, FontWeight.Bold).copy(letterSpacing = 0.1.em), color = p.accent)
                        Text("#${mine.rank} of ${board.total}", style = t.ui(16f, FontWeight.Bold), color = p.ink)
                    }
                    if (mine.mistakes == 0) {
                        Row(
                            Modifier.background(p.accent.copy(alpha = 0.14f), CircleShape).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            QIcon(QuodIcons.Sparkles, p.accent, 12.dp)
                            Text("Clean", style = t.ui(12f, FontWeight.SemiBold), color = p.accent)
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(Clock.format(mine.seconds.toDouble()), style = t.clock(18f), color = p.ink)
                }
            } else if (shown == today) {
                Row(Modifier.fillMaxWidth().card(13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QIcon(QuodIcons.Trophy, p.accent, 18.dp)
                    Text("Solve today’s ${difficulty.title} without hints to join this board.", style = t.ui(13f), color = p.inkSoft, modifier = Modifier.weight(1f))
                }
            }
        }

        when {
            model.loading && board == null -> LoadingBlock("Loading times…")
            model.error != null && board == null -> NoticeCard(
                if (!connected) QuodIcons.WifiOff else QuodIcons.ErrorCircle, model.error ?: "",
                action = "Try again" to { scope.launch { model.load(shown, difficulty, friendsOnly) } },
            )
            board != null && board.entries.isNotEmpty() -> {
                Box {
                    Column(Modifier.fillMaxWidth().card(6.dp)) {
                        board.entries.forEachIndexed { i, entry ->
                            LeaderRow(entry, entry.username == me.username) { onPlayer(entry.username) }
                            if (i != board.entries.lastIndex) Hairline(start = 60.dp)
                        }
                        val mine = board.me
                        if (mine != null && board.entries.none { it.username == mine.username }) {
                            Hairline()
                            LeaderRow(mine, true) { onPlayer(mine.username) }
                        }
                    }
                    if (model.loading) CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).size(16.dp))
                }
                Text(
                    "${board.total} ${if (board.total == 1) "player" else "players"} · unassisted solves on the day",
                    style = t.ui(12f), color = p.inkSoft, modifier = Modifier.padding(start = 4.dp),
                )
            }
            else -> NoticeCard(
                QuodIcons.Flag,
                if (friendsOnly) "None of your friends have solved this one yet." else "No times yet. Be the first on the board.",
            )
        }
    }
}

@Composable
private fun DayStep(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val t = theme
    Box(
        Modifier
            .size(48.dp)
            .pressable(enabled = enabled, scale = 0.9f, haptic = HapticEvent.Tick, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .background(t.palette.surface, CircleShape)
                .border(0.5.dp, t.palette.hairline, CircleShape),
            contentAlignment = Alignment.Center,
        ) { QIcon(icon, t.palette.accent.copy(alpha = if (enabled) 1f else 0.35f), 20.dp) }
    }
}

// MARK: Public board

/** Today's worldwide board when signed out: read-only, one level at a time. SudokuGame `PublicLeaderboardPanel`. */
@Composable
private fun PublicLeaderboardPanel(online: OnlineServices, store: StoreView, revision: Int) {
    val t = theme
    val p = t.palette
    val today = store.today
    val connected by online.online.collectAsState()
    var difficulty by rememberSaveable { mutableStateOf(LeaderboardModel.initialDifficulty(store.dailiesSolved(today))) }
    val model = remember(online.account) { PublicBoardModel(online.account) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(today.key, difficulty, revision, store.records.size, connected) { model.load(today, difficulty) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionLabel("Today’s board", Modifier.padding(start = 4.dp))
        DifficultyPicker(difficulty, { difficulty = it }) { d -> store.status(PuzzleKind.Daily(today), d) }
        val record = store.records.lastOrNull { it.id == PuzzleSeed.id(PuzzleKind.Daily(today), difficulty) && it.countsForStreak }
        Row(Modifier.fillMaxWidth().card(13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QIcon(QuodIcons.Trophy, p.accent, 18.dp)
            Text(
                when {
                    record != null && record.countsForBest -> "You solved it in ${Clock.format(record.seconds)}. Sign in to put it on the board."
                    record != null -> "Solves with hints stay off the board. Tomorrow is another grid."
                    else -> "Solve today’s ${difficulty.title} without hints, then sign in to join this board."
                },
                style = t.ui(13f), color = p.inkSoft, modifier = Modifier.weight(1f),
            )
        }
        val board = model.board
        when {
            model.loading && board == null -> LoadingBlock("Loading times…")
            model.error != null && board == null -> NoticeCard(
                if (!connected) QuodIcons.WifiOff else QuodIcons.ErrorCircle, model.error ?: "",
                action = "Try again" to { scope.launch { model.load(today, difficulty) } },
            )
            board != null && board.entries.isNotEmpty() -> {
                Column(Modifier.fillMaxWidth().card(6.dp)) {
                    board.entries.forEachIndexed { i, entry ->
                        LeaderRow(entry, isMe = false, onClick = null)
                        if (i != board.entries.lastIndex) Hairline(start = 60.dp)
                    }
                }
                Text(
                    "${board.total} ${if (board.total == 1) "player" else "players"} · unassisted solves on the day",
                    style = t.ui(12f), color = p.inkFaint, modifier = Modifier.padding(start = 4.dp),
                )
            }
            else -> NoticeCard(QuodIcons.Flag, "No times yet today. The podium is open.")
        }
    }
}

// MARK: Friends

/** Find people by username, answer requests, see your friends. SudokuGame `FriendsPanel`. */
@Composable
private fun FriendsPanel(account: Account, revision: Int, onPlayer: (String) -> Unit) {
    val t = theme
    val p = t.palette
    val feedback = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val model = remember(account) { FriendsModel(account) }
    val me by account.state.collectAsState()
    val query = rememberTextFieldState()
    val q = query.text.toString().trim()
    LaunchedEffect(revision) { model.reload() }
    LaunchedEffect(q) {
        if (q.isEmpty()) {
            model.clearSearch()
        } else {
            delay(250)
            model.search(q)
        }
    }
    fun act(success: HapticEvent, action: suspend Account.() -> Unit) {
        scope.launch { feedback.play(outcomeHaptic(model.act(action), success)) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        FieldBox {
            QuodTextField(
                query, "Find a player by username",
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Search,
                leading = { QIcon(QuodIcons.Search, p.inkFaint, 20.dp) },
                trailing = {
                    when {
                        model.searching -> CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.padding(end = 12.dp).size(16.dp))
                        query.text.isNotEmpty() -> Box(
                            Modifier.size(48.dp).pressable(scale = 0.9f, haptic = null) { query.clearText(); model.clearSearch() }.semantics { contentDescription = "Clear search" },
                            contentAlignment = Alignment.Center,
                        ) { QIcon(QuodIcons.Close, p.inkFaint, 18.dp) }
                    }
                },
            )
        }

        if (q.isNotEmpty()) {
            val found = model.visibleResults
            if (found.isEmpty() && !model.searching) {
                Text(
                    model.searchError ?: "No players found matching “$q”.",
                    style = t.ui(13f), color = p.inkSoft, modifier = Modifier.fillMaxWidth().card(16.dp),
                )
            } else if (found.isNotEmpty()) {
                PeopleGroup("Results", found, onPlayer) { person ->
                    val relation = model.relation(person.username)
                    if (relation == Relation.Outgoing) {
                        SmallAction("Cancel", { act(HapticEvent.Erase) { removeFriend(person.username) } }, quiet = true, description = "Cancel request to ${person.username}")
                    } else {
                        SmallAction(
                            if (relation == Relation.None) "Add" else FriendsModel.label(relation),
                            { act(HapticEvent.Place) { addFriend(person.username) } },
                            enabled = relation != Relation.Friends,
                            description = "${if (relation == Relation.None) "Add" else FriendsModel.label(relation)} ${person.username}",
                        )
                    }
                }
            }
        }

        val list = model.list
        if (list.incoming.isNotEmpty()) {
            PeopleGroup("Requests · ${list.incoming.size}", list.incoming, onPlayer) { person ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SmallAction("Accept", { act(HapticEvent.Place) { addFriend(person.username) } }, description = "Accept ${person.username}")
                    Box(
                        Modifier
                            .size(48.dp)
                            .pressable(scale = 0.9f, haptic = null) { act(HapticEvent.Erase) { removeFriend(person.username) } }
                            .semantics { contentDescription = "Decline ${person.username}" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(32.dp).background(p.surfaceHigh, CircleShape), contentAlignment = Alignment.Center) {
                            QIcon(QuodIcons.Close, p.inkSoft, 15.dp)
                        }
                    }
                }
            }
        }

        if (list.friends.isNotEmpty()) {
            PeopleGroup("Friends · ${list.friends.size}", list.friends, onPlayer) { person ->
                Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val streak = person.stats?.streak ?: 0
                    if (streak > 0) {
                        Row(
                            Modifier.semantics(mergeDescendants = true) { contentDescription = "$streak day streak" },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            QIcon(QuodIcons.FlameFill, p.accent, 15.dp)
                            Text("$streak", style = t.clock(14f), color = p.accent)
                        }
                    }
                    QIcon(QuodIcons.ChevronRight, p.inkFaint, 16.dp)
                }
            }
        } else if (model.loaded && list.incoming.isEmpty() && list.outgoing.isEmpty() && q.isEmpty()) {
            EmptyFriendsCard(me.username)
        }

        if (list.outgoing.isNotEmpty()) {
            PeopleGroup("Waiting for them", list.outgoing, onPlayer) { person ->
                SmallAction("Cancel", { act(HapticEvent.Erase) { removeFriend(person.username) } }, quiet = true, description = "Cancel request to ${person.username}")
            }
        }

        model.error?.let { error ->
            Row(Modifier.fillMaxWidth().card(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QIcon(QuodIcons.ErrorCircle, p.error, 18.dp)
                Text(error, style = t.ui(13f), color = p.error, modifier = Modifier.weight(1f))
                Text(
                    "Retry", style = t.ui(13f, FontWeight.SemiBold), color = p.accent,
                    modifier = Modifier.heightIn(min = 48.dp).pressable(scale = 0.95f) { scope.launch { model.reload() } }.padding(horizontal = 8.dp, vertical = 15.dp),
                )
            }
        }
    }
}

@Composable
private fun EmptyFriendsCard(handle: String?) {
    val t = theme
    val p = t.palette
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val feedback = LocalHaptics.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
    Column(Modifier.fillMaxWidth().card(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        QIcon(QuodIcons.People, p.inkFaint, 28.dp)
        Text("No friends yet", style = t.ui(17f, FontWeight.SemiBold), color = p.ink)
        Text("Search by username above, or share your handle so friends can add you.", style = t.ui(14f), color = p.inkSoft, textAlign = TextAlign.Center)
        if (handle != null) {
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                app.quod.games.ui.profile.Pill(
                    if (copied) QuodIcons.Check else QuodIcons.Copy,
                    if (copied) "Copied @$handle" else "Copy @$handle",
                    p.accentInk, fill = p.accent,
                ) {
                    feedback.play(HapticEvent.Tick)
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Quod username", handle))) }
                    copied = true
                }
                Box(
                    Modifier
                        .size(48.dp)
                        .pressable(scale = 0.94f) {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Add me on Quod: @$handle — https://quod.app")
                            context.startActivity(Intent.createChooser(send, null))
                        }
                        .semantics { contentDescription = "Share username" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(40.dp).background(p.surfaceHigh, CircleShape), contentAlignment = Alignment.Center) { QIcon(QuodIcons.Share, p.ink, 17.dp) }
                }
            }
        }
    }
}

/** A titled card of people; tapping a person opens their card, [trailing] holds the row's actions. */
@Composable
private fun PeopleGroup(title: String, people: List<RemoteProfile>, onPlayer: (String) -> Unit, trailing: @Composable (RemoteProfile) -> Unit) {
    val t = theme
    val p = t.palette
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(title)
        Column(Modifier.fillMaxWidth().card(2.dp)) {
            people.forEachIndexed { i, person ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val subtitle = FriendsModel.subtitle(person)
                    Row(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                            .pressable(scale = 0.98f, onClickLabel = "Open profile") { onPlayer(person.username) }
                            .semantics(mergeDescendants = true) { },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AvatarView(person.look, 42.dp, username = person.username)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(person.username, style = t.ui(16f, FontWeight.SemiBold), color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            subtitle?.let { Text(it, style = t.ui(12f), color = p.inkSoft, maxLines = 1) }
                        }
                    }
                    trailing(person)
                }
                if (i != people.lastIndex) Hairline(start = 66.dp)
            }
        }
    }
}

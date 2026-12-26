package app.quod.games.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.quod.games.ui.archive.ArchiveScreen
import app.quod.games.ui.archive.DaySheet
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.ThemedBackground
import app.quod.games.ui.me.AccomplishmentDetail
import app.quod.games.ui.me.HistoryScreen
import app.quod.games.ui.me.MeScreen
import app.quod.games.ui.me.TrophyDetail
import app.quod.games.ui.play.GlassButton
import app.quod.games.ui.play.PlayScreen
import app.quod.games.ui.settings.SettingsScreen
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.LocalQuodTheme
import app.quod.games.ui.learn.LessonScreen
import app.quod.games.ui.learn.TechniquesScreen
import app.quod.games.ui.review.ReviewScreen
import app.quod.games.ui.theme.QuodTheme
import app.quod.games.ui.theme.theme
import app.quod.games.ui.today.TodayScreen
import app.quod.games.data.AvatarImages
import app.quod.games.ui.me.MeOnline
import app.quod.games.ui.profile.AvatarSource
import app.quod.games.ui.profile.LocalAvatarSource
import app.quod.games.ui.profile.ProfileEditorPage
import app.quod.games.ui.profile.StickerBookPage
import app.quod.games.ui.profile.StickerDetail
import app.quod.games.ui.social.AccountActionPage
import app.quod.games.ui.social.BlockedPage
import app.quod.games.ui.social.FriendsScreen
import app.quod.games.ui.social.PlayerSheet
import app.quod.games.ui.social.SignInPage
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.quod.games.ui.today.ZoomKeys
import app.quod.games.ui.play.LocalKeyRouter
import app.quod.games.ui.state.StoreView
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The resolved look for the current settings, system appearance and text size. */
@Composable
fun rememberQuodTheme(vm: QuodViewModel): QuodTheme {
    val look by vm.repository.settings.state.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val fontScale = LocalDensity.current.fontScale
    return remember(look.style, look.appearance, look.tint, systemDark, fontScale) {
        QuodTheme.resolve(look.style, look.appearance, look.tint, systemDark, fontScale)
    }
}

/** Today, Archive and Me, with puzzles full screen over them. SudokuGame `SudokuRootView`. */
@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)
@Composable
fun QuodApp(vm: QuodViewModel, quodTheme: QuodTheme, avatars: AvatarImages? = null) {
    val p = quodTheme.palette
    val scheme = if (quodTheme.isDark) {
        darkColorScheme(primary = p.accent, onPrimary = p.accentInk, background = p.background, onBackground = p.ink, surface = p.surface, onSurface = p.ink, surfaceVariant = p.surfaceHigh, onSurfaceVariant = p.inkSoft, error = p.error, onError = p.errorInk, outline = p.hairline, surfaceContainer = p.surface, surfaceContainerHigh = p.surface, surfaceContainerLow = p.surface)
    } else {
        lightColorScheme(primary = p.accent, onPrimary = p.accentInk, background = p.background, onBackground = p.ink, surface = p.surface, onSurface = p.ink, surfaceVariant = p.surfaceHigh, onSurfaceVariant = p.inkSoft, error = p.error, onError = p.errorInk, outline = p.hairline, surfaceContainer = p.surface, surfaceContainerHigh = p.surface, surfaceContainerLow = p.surface)
    }
    val online = vm.online
    val avatarSource = remember(online, avatars) { if (online != null && avatars != null) AvatarSource(online.account, avatars) else null }
    CompositionLocalProvider(
        LocalQuodTheme provides quodTheme, LocalHaptics provides vm.feedback, LocalKeyRouter provides vm.keys,
        LocalAvatarSource provides avatarSource,
    ) {
        MaterialTheme(colorScheme = scheme) {
            Box(Modifier.fillMaxSize().background(p.background)) {
                Stack(vm)
                Sheets(vm)
                Overlays(vm)
                LoadingVeil(vm.loading)
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Stack(vm: QuodViewModel) {
    val storeState by vm.store.state.collectAsState()
    val store = remember(storeState) { vm.view(storeState) }
    val prefs by vm.repository.prefs.state.collectAsState()
    val holder = rememberSaveableStateHolder()
    val top = vm.routes.last()
    val seek = remember { SeekableTransitionState<Route>(top) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(top) { seek.animateTo(top) }

    // Predictive back: the gesture scrubs the transition to the screen below; release commits it.
    PredictiveBackHandler(enabled = vm.routes.size > 1 && vm.sheet == null && vm.overlays.isEmpty()) { progress ->
        val below = vm.routes[vm.routes.size - 2]
        val current = vm.routes.last()
        try {
            progress.collect { event -> seek.seekTo(event.progress, targetState = below) }
            vm.back()
        } catch (e: CancellationException) {
            scope.launch { seek.animateTo(current) }
            throw e
        }
    }

    val transition = rememberTransition(seek, label = "routes")
    SharedTransitionLayout {
        val shared = this
        transition.AnimatedContent(
            contentKey = { it.key },
            transitionSpec = {
                when {
                    initialState is Route.Play || targetState is Route.Play -> fadeIn(tween(320)) togetherWith fadeOut(tween(320))
                    targetState.depth > initialState.depth ->
                        (slideInHorizontally(spring(dampingRatio = 0.9f, stiffness = 400f)) { it } + fadeIn()) togetherWith
                            (slideOutHorizontally { -it / 4 } + fadeOut())
                    else ->
                        (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith
                            (slideOutHorizontally(spring(dampingRatio = 0.9f, stiffness = 400f)) { it } + fadeOut())
                }
            },
        ) { route ->
            val animated: AnimatedVisibilityScope = this
            val zoom: @Composable (String) -> Modifier = { key -> with(shared) { zoomModifier(key, animated) } }
            when (route) {
                Route.Home -> holder.SaveableStateProvider("home") { Home(vm, store, zoom) }
                Route.History -> holder.SaveableStateProvider("history") { HistoryPage(vm) }
                Route.Techniques -> holder.SaveableStateProvider("techniques") { TechniquesPage(vm) }
                Route.SignIn -> vm.online?.let { online ->
                    SignInPage(online.account, vm.repository.profile, afterSignIn = { online.sync.syncOnline(online.account) }, onClose = { vm.back() })
                }
                Route.EditProfile -> vm.online?.let { online ->
                    ProfileEditorPage(vm.repository.profile, online.account, LocalAvatarSource.current?.images, onClose = { vm.back() })
                }
                Route.Stickers -> StickerBookPage(vm.repository.profile, onBack = { vm.back() }) { vm.sheet = Sheet.StickerDetail(it, equip = true) }
                Route.Blocked -> vm.online?.let { BlockedPage(it.account, onClose = { vm.back() }) }
                is Route.Account -> vm.online?.let { AccountActionPage(it.account, route.action, onClose = { vm.back() }) }
                is Route.Play -> {
                    val game = remember(route.gameId) { vm.session(route.gameId) }
                    if (game != null) {
                        // The sync engine keeps every move made here and hands the board moves made elsewhere.
                        DisposableEffect(game) {
                            vm.online?.sync?.attach(game)
                            onDispose { vm.online?.sync?.detach(game) }
                        }
                        val state by game.state.collectAsState()
                        PlayScreen(
                            game = game,
                            state = state,
                            prefs = prefs,
                            onBack = { vm.back() },
                            onSettings = { vm.sheet = Sheet.Settings },
                            onNext = { vm.next(game) },
                            onExplain = { vm.openLesson(it) },
                            covered = vm.overlays.isNotEmpty(),
                            onReview = { solve -> vm.openReview(solve.result.record, solve.log) },
                            result = vm.results[route.gameId],
                            finish = { vm.finish(route.gameId, game) },
                            modifier = with(shared) { zoomModifier(route.source, animated) },
                            rank = vm.ranks[route.gameId],
                            onShowBoard = {
                                val solved = vm.results[route.gameId]?.result?.record
                                val day = solved?.kind?.day
                                if (solved != null && day != null) vm.showBoard(day, solved.difficulty)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** The container transform a puzzle opens with: the board grows out of the card that opened it. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.zoomModifier(key: String, scope: AnimatedVisibilityScope): Modifier {
    val t = theme
    return Modifier.sharedBounds(
        sharedContentState = rememberSharedContentState(key),
        animatedVisibilityScope = scope,
        // The outgoing side leaves quickly, so a scaled-up thumbnail never lingers over the board.
        enter = fadeIn(tween(200, delayMillis = 60)),
        exit = fadeOut(tween(120)),
        resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Crop, Alignment.Center),
        clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(t.cardRadius)),
    )
}

@Composable
private fun Home(vm: QuodViewModel, store: StoreView, zoom: @Composable (String) -> Modifier) {
    val t = theme
    // Compose today's three grids for the card's thumbnail (and warm them for Play).
    LaunchedEffect(store.today) { vm.loadPreviews(store.today) }
    LaunchedEffect(store.today, store.records.size) { vm.loadStories(store.today) }
    val feedback = LocalHaptics.current
    val tabs = rememberSaveableStateHolder()
    fun select(tab: Tab) {
        if (vm.tab != tab) {
            feedback.play(HapticEvent.Tick)
            vm.tab = tab
        }
    }
    fun icon(tab: Tab) = when (tab) {
        Tab.Today -> QuodIcons.SunHorizon
        Tab.Archive -> QuodIcons.Calendar
        Tab.Friends -> QuodIcons.People
        Tab.Me -> QuodIcons.Person
    }
    val online = vm.online
    val accountState = online?.account?.state?.collectAsState()?.value
    val profileState by vm.repository.profile.state.collectAsState()
    /** Friend requests on Friends, new stickers on Me, as iOS's tab badges. */
    fun badge(tab: Tab): Int = when (tab) {
        Tab.Friends -> accountState?.incomingRequests ?: 0
        Tab.Me -> if (online != null) profileState.unseen.size else 0
        else -> 0
    }
    fun tabLabel(tab: Tab): String {
        val count = badge(tab)
        return if (tab == Tab.Friends) "$count ${if (count == 1) "friend request" else "friend requests"}"
        else "$count new ${if (count == 1) "sticker" else "stickers"}"
    }
    @Composable
    fun TabIcon(tab: Tab) {
        val count = badge(tab)
        val tint = if (vm.tab == tab) t.palette.accent else t.palette.ink
        if (count > 0) {
            BadgedBox(badge = {
                Badge(containerColor = t.palette.accent, contentColor = t.palette.accentInk) {
                    Text("$count", style = t.ui(10f, FontWeight.SemiBold), modifier = Modifier.semantics { contentDescription = tabLabel(tab) })
                }
            }) { QIcon(icon(tab), tint, 24.dp) }
        } else {
            QIcon(icon(tab), tint, 24.dp)
        }
    }
    var refreshing by remember { mutableStateOf(false) }
    val refreshScope = rememberCoroutineScope()
    @Composable
    fun Content(contentModifier: Modifier) {
        Box(contentModifier) {
            ThemedBackground()
            tabs.SaveableStateProvider(vm.tab.name) {
                val scroll = rememberScrollState()
                // Friends and Me pull to refresh: the session, queued scores and stats, and the panels.
                val pullable = online != null && (vm.tab == Tab.Friends || vm.tab == Tab.Me)
                Refreshable(
                    enabled = pullable,
                    refreshing = refreshing,
                    onRefresh = {
                        if (online == null) return@Refreshable
                        refreshScope.launch {
                            refreshing = true
                            try {
                                online.refresh(progress = vm.tab == Tab.Me)
                            } finally {
                                vm.socialRevision++
                                refreshing = false
                            }
                        }
                    },
                ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(scroll)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val content = Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp)
                    when (vm.tab) {
                        Tab.Today -> TodayScreen(
                            store = store,
                            previews = vm.previews,
                            stories = vm.stories,
                            onReview = { vm.openReview(it) },
                            zoomSource = zoom,
                            onPlayDaily = { d -> vm.openDaily(store.today, d, ZoomKeys.DAILY) },
                            onContinue = { vm.openGame(it.id, ZoomKeys.CONTINUE) },
                            onPractice = { vm.openPractice(it) },
                            learn = vm.repository.learn.state.collectAsState().value,
                            onLearn = { vm.openTechniques() },
                            onStreak = { vm.tab = Tab.Me },
                            onSettings = { vm.sheet = Sheet.Settings },
                            modifier = content,
                        )
                        Tab.Archive -> ArchiveScreen(store, zoom, { vm.sheet = Sheet.Day(it) }, content)
                        Tab.Friends -> if (online != null) FriendsScreen(
                            online, store,
                            revision = vm.socialRevision,
                            focus = vm.boardFocus,
                            onFocusUsed = { vm.boardFocus = null },
                            onSignIn = { vm.open(Route.SignIn) },
                            onPlayer = { vm.sheet = Sheet.Player(it) },
                            modifier = content,
                        )
                        Tab.Me -> MeScreen(
                            store,
                            onHistory = { vm.openHistory() },
                            onTrophy = { vm.sheet = Sheet.TrophyDetail(it) },
                            onAccomplishment = { vm.sheet = Sheet.AccomplishmentDetail(it) },
                            modifier = content,
                            me = if (online != null && accountState != null) MeOnline(
                                profile = profileState,
                                localAvatar = vm.repository.profile.localAvatarData,
                                account = accountState,
                                onEdit = { vm.open(Route.EditProfile) },
                                onSticker = { vm.sheet = Sheet.StickerDetail(it, equip = true) },
                                onStickers = { vm.open(Route.Stickers) },
                                onSignIn = { vm.open(Route.SignIn) },
                                onBlocked = { vm.open(Route.Blocked) },
                                onPassword = { vm.open(Route.Account(AccountAction.Password)) },
                                onDelete = { vm.open(Route.Account(AccountAction.Delete)) },
                                onSignOut = { refreshScope.launch { online.account.logout() } },
                            ) else null,
                        )
                    }
                }
                }
            }
            // Content scrolls under the transparent status bar; a scrim keeps the clock readable.
            Box(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars)
                    .background(Brush.verticalGradient(listOf(t.palette.background, t.palette.background.copy(alpha = 0.85f)))),
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // A wide, short window (a phone on its side, a tablet) takes a rail; a phone in portrait the bar.
        if (maxWidth > maxHeight && maxWidth >= 600.dp) {
            Row(Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = t.palette.surface,
                    windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start),
                ) {
                    Spacer(Modifier.weight(1f))
                    for (tab in Tab.entries) {
                        NavigationRailItem(
                            selected = vm.tab == tab,
                            onClick = { select(tab) },
                            icon = { TabIcon(tab) },
                            label = { Text(tab.title, style = t.ui(12f, FontWeight.Medium)) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedTextColor = t.palette.accent,
                                unselectedTextColor = t.palette.ink,
                                indicatorColor = t.palette.accent.copy(alpha = 0.14f),
                            ),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
                Content(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Content(Modifier.weight(1f).fillMaxWidth())
                NavigationBar(containerColor = t.palette.surface, tonalElevation = 0.dp) {
                    for (tab in Tab.entries) {
                        NavigationBarItem(
                            selected = vm.tab == tab,
                            onClick = { select(tab) },
                            icon = { TabIcon(tab) },
                            label = { Text(tab.title, style = t.ui(12f, FontWeight.Medium)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedTextColor = t.palette.accent,
                                unselectedTextColor = t.palette.ink,
                                indicatorColor = t.palette.accent.copy(alpha = 0.14f),
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryPage(vm: QuodViewModel) {
    val storeState by vm.store.state.collectAsState()
    val store = remember(storeState) { vm.view(storeState) }
    Page("History", onBack = { vm.back() }) { HistoryScreen(store, { record -> vm.openReview(record) }, it) }
}

@Composable
private fun TechniquesPage(vm: QuodViewModel) {
    val progress by vm.repository.learn.state.collectAsState()
    Page("Techniques", onBack = { vm.back() }) { TechniquesScreen(progress, { t -> vm.openLesson(t) }, it) }
}

/** A page pushed over the tabs: a bar with its title and the way back, and content that scrolls under it. */
@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable (Modifier) -> Unit) {
    val t = theme
    Box(Modifier.fillMaxSize()) {
        ThemedBackground()
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp)) {
                GlassButton(Modifier.align(Alignment.CenterStart), onClick = onBack) {
                    QIcon(QuodIcons.ChevronLeft, t.palette.accent, 28.dp, contentDescription = "Back")
                }
                Text(title, style = t.ui(17f, FontWeight.SemiBold), color = t.palette.ink, modifier = Modifier.align(Alignment.Center))
            }
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                content(
                    Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxWidth()
                        .padding(20.dp)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
                )
            }
        }
    }
}

/** Lessons and reviews, each a full-height sheet above the last. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Overlays(vm: QuodViewModel) {
    val t = theme
    for (overlay in vm.overlays) key(overlay) {
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val scope = rememberCoroutineScope()
        fun close() {
            scope.launch { state.hide() }.invokeOnCompletion { vm.close(overlay) }
        }
        ModalBottomSheet(
            onDismissRequest = { vm.close(overlay) },
            sheetState = state,
            // A phone on its side needs the width for the board and its text side by side.
            sheetMaxWidth = 840.dp,
            containerColor = t.palette.background,
            shape = sheetShape(t),
            // Closer to its edges than the default: a board needs the height.
            dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 2.dp).size(32.dp, 4.dp).background(t.palette.inkFaint.copy(alpha = 0.5f), CircleShape)) },
            properties = ModalBottomSheetProperties(isAppearanceLightStatusBars = !t.isDark, isAppearanceLightNavigationBars = !t.isDark),
        ) {
            when (overlay) {
                is Overlay.Lesson -> LessonScreen(overlay.session, vm.repository.learn, onDone = { close() })
                is Overlay.Review -> ReviewScreen(overlay.state, onLesson = { vm.openLesson(it) }, onDone = { close() })
            }
        }
    }
}

private fun sheetShape(t: QuodTheme) = (if (t.isPixel) 4.dp else 28.dp).let { RoundedCornerShape(topStart = it, topEnd = it) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheets(vm: QuodViewModel) {
    val sheet = vm.sheet ?: return
    val t = theme
    val storeState by vm.store.state.collectAsState()
    val store = remember(storeState) { vm.view(storeState) }
    val look by vm.repository.settings.state.collectAsState()
    val prefs by vm.repository.prefs.state.collectAsState()
    val context = LocalContext.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close(then: () -> Unit = {}) {
        scope.launch { state.hide() }.invokeOnCompletion {
            vm.sheet = null
            then()
        }
    }
    ModalBottomSheet(
        onDismissRequest = {
            if (sheet is Sheet.Player) vm.socialRevision++
            vm.sheet = null
        },
        sheetState = state,
        containerColor = t.palette.background,
        shape = sheetShape(t),
        dragHandle = { BottomSheetDefaults.DragHandle(color = t.palette.inkFaint.copy(alpha = 0.5f)) },
        // The sheet has its own window: keep the bar icons legible on the app's own appearance.
        properties = ModalBottomSheetProperties(isAppearanceLightStatusBars = !t.isDark, isAppearanceLightNavigationBars = !t.isDark),
    ) {
        when (sheet) {
            Sheet.Settings -> SettingsScreen(
                writeLook = vm.repository.settings,
                writePrefs = vm.repository.prefs,
                look = look,
                prefs = prefs,
                solveCount = store.records.size,
                export = {
                    val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
                    vm.repository.export(version)
                },
                onReset = { vm.store.resetProgress() },
                onDone = { close() },
                signedIn = vm.online?.account?.state?.collectAsState()?.value?.isSignedIn == true,
                apiBase = if (app.quod.games.BuildConfig.DEBUG) vm.online?.account?.client?.base else null,
            )
            is Sheet.TrophyDetail -> TrophyDetail(sheet.trophy, store.trophies[sheet.trophy.id])
            is Sheet.AccomplishmentDetail -> AccomplishmentDetail(sheet.accomplishment, store.value(sheet.accomplishment))
            // A solved one is looked back on, over the day, which is still there afterwards.
            is Sheet.Day -> DaySheet(store, sheet.day, onReview = { vm.openReview(it) }) { d ->
                // Opened once the sheet has gone, so the puzzle grows out of the day it belongs to.
                close { vm.openDaily(sheet.day, d, ZoomKeys.day(sheet.day.key)) }
            }
            is Sheet.Player -> vm.online?.let { online ->
                PlayerSheet(
                    online.account, vm.repository.profile, sheet.username,
                    onClose = { close { vm.socialRevision++ } },
                    onSticker = { vm.sheet = Sheet.StickerDetail(it, equip = false) },
                )
            }
            is Sheet.StickerDetail -> vm.online?.let { online ->
                StickerDetail(sheet.sticker, vm.repository.profile, online.account, sheet.equip)
            }
        }
    }
}

/** Pull to refresh where [enabled] (Friends and Me); a plain box elsewhere. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Refreshable(enabled: Boolean, refreshing: Boolean, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    if (enabled) {
        PullToRefreshBox(refreshing, onRefresh, Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { content() }
    } else {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { content() }
    }
}

/** A brief veil while a puzzle is composed; usually too quick to notice. */
@Composable
private fun LoadingVeil(loading: Boolean) {
    val t = theme
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) {
            delay(180)
            visible = true
        } else {
            visible = false
        }
    }
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(t.palette.background.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = t.palette.accent)
        }
    }
}

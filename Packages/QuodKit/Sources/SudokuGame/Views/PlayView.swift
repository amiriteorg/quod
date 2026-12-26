#if os(iOS)
import QuodCore
import QuodOnline
import SudokuEngine
import SwiftUI

struct PlayRoute: Hashable, Identifiable {
    let id: String
}

/// Owns navigation for the Sudoku tabs so any screen can open a puzzle or move to the next one.
@MainActor
@Observable
final class SudokuRouter {
    /// The puzzle on screen, full screen over the tabs (see PlayCover); nil when none is open.
    var presented: PlayRoute?
    /// What it zooms out of: the card or row that opened it.
    var sourceID = "daily"
    var isLoading = false

    /// Show a game. Only one is ever on screen, so opening the one already open changes nothing:
    /// there is no second, stale copy to save over newer moves.
    func open(_ game: SavedGame) {
        presented = PlayRoute(id: game.id)
    }

    /// Swap the open puzzle for the next one, in place.
    func replace(with game: SavedGame) {
        presented = PlayRoute(id: game.id)
    }

    /// Generate (or resume) off the main thread, then show it.
    func open(from source: String = "daily", _ load: @escaping @MainActor () async -> SavedGame) {
        guard !isLoading else { return }
        isLoading = true
        sourceID = source
        Task { @MainActor in
            let game = await load()
            isLoading = false
            open(game)
        }
    }
}

struct PlayView: View {
    @Environment(\.theme) private var theme
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(SudokuRouter.self) private var router

    @State private var session: GameSession
    @State private var result: SudokuStore.Result?
    @State private var rank: ScoreResult?
    @State private var showSettings = false
    @State private var lesson: Technique?
    @State private var confirmRestart = false
    @State private var notQuiteVisible = false
    @State private var advancing = false
    @FocusState private var focused: Bool

    private let store: SudokuStore
    private let prefs: SudokuPreferences
    private let settings: QuodSettings

    init(game: SavedGame, store: SudokuStore = .shared, prefs: SudokuPreferences = .shared, settings: QuodSettings = .shared) {
        _session = State(initialValue: GameSession(game: game, prefs: prefs))
        self.store = store
        self.prefs = prefs
        self.settings = settings
    }

    var body: some View {
        playArea
        .animation(.spring(response: 0.38, dampingFraction: 0.86), value: session.hint)
        .background(ThemedBackground())
        .overlay(alignment: .top) { notQuiteToast }
        .overlay {
            if let result {
                SolvedView(result: result, game: session.game, store: store, rank: rank, onNext: next, onDone: { dismiss() })
                    .transition(.opacity)
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { toolbar }
        .sheet(isPresented: $showSettings) { SudokuSettingsView() }
        // Reading up on a technique stops the clock: the lesson covers the board.
        .sheet(item: $lesson) { LessonView(technique: $0) }
        .onChange(of: lesson) { _, open in
            session.setActive(open == nil && scenePhase == .active)
            if open == nil { focused = true }
        }
        .confirmationDialog("Start this puzzle again?", isPresented: $confirmRestart, titleVisibility: .visible) {
            Button("Restart", role: .destructive) { withAnimation { session.restart() } }
        } message: {
            Text("Your digits and notes will be cleared. The clock keeps running.")
        }
        .onChange(of: scenePhase) { _, phase in
            session.setActive(phase == .active && lesson == nil)
            // Leaving the app pauses the game, so the player comes back to the paused card.
            if phase == .background {
                session.pause()
                store.settle()
            }
        }
        .onChange(of: session.isSolved) { _, solved in if solved { finish() } }
        .onChange(of: session.notQuite) { showNotQuite() }
        .onAppear {
            Haptics.shared.prepare()
            focused = true
            // While this screen lives, a sync never yanks its board (see ProgressMerge).
            store.attach(session)
            // onDisappear stops the clock when another screen covers this one; start it again on return.
            session.setActive(scenePhase == .active)
        }
        .onDisappear {
            session.setActive(false)
            store.settle()
        }
        // The board keeps the keyboard: take it back when a sheet or dialog closes.
        .onChange(of: showSettings) { _, shown in if !shown { focused = true } }
        .onChange(of: confirmRestart) { _, shown in if !shown { focused = true } }
        .focusable()
        .focused($focused)
        .focusEffectDisabled()
        .onKeyPress(phases: .down, action: handleKey)
        .focusedSceneValue(\.sudokuPlay, PlayMenuTarget(
            session: ObjectIdentifier(session),
            state: menuState,
            perform: { perform($0) },
            setAutoNotes: { on in withAnimation(.easeOut(duration: 0.2)) { session.setAutoNotes(on) } },
            restart: { confirmRestart = true },
            newPuzzle: { next() },
            showSettings: { showSettings = true }))
        #if targetEnvironment(macCatalyst)
        // Menu shortcuts keep the enabled state of the last validation, and a disabled one swallows
        // its key. Revalidate once the board is up and whenever what the menu shows changes.
        .task { UIMenuSystem.main.setNeedsRevalidate() }
        .onChange(of: menuState) { UIMenuSystem.main.setNeedsRevalidate() }
        #endif
    }

    private var menuState: PlayMenuState { PlayMenuState(session) }

    // MARK: Layout

    /// iPhone: board above the keypad. A wide window (the Mac): board on the left as large as the
    /// window allows, keypad beside it. A tall regular-width window keeps the iPhone stack, narrowed.
    @ViewBuilder
    private var playArea: some View {
        if sizeClass == .regular {
            GeometryReader { proxy in
                if proxy.size.width > proxy.size.height * 1.1 {
                    wideLayout(proxy.size)
                } else {
                    tallLayout(regular: true)
                        .frame(maxWidth: 600)
                        .frame(maxWidth: .infinity)
                }
            }
        } else {
            tallLayout(regular: false)
        }
    }

    private func tallLayout(regular: Bool) -> some View {
        VStack(spacing: 0) {
            Spacer(minLength: 4).frame(maxHeight: 36)
            if regular {
                header
                    .padding(.horizontal, 14)
                    .padding(.bottom, 16)
            } else {
                subtitle
                    .padding(.bottom, 12)
            }
            board
                .padding(.horizontal, 10)
                .layoutPriority(1)
            Spacer(minLength: 10)
            pad(hintReplacesTools: true)
                .padding(.horizontal, 10)
                .padding(.bottom, 6)
                // Before the spacers, so the keys are full height wherever there is room.
                .layoutPriority(0.5)
        }
    }

    private func wideLayout(_ size: CGSize) -> some View {
        let margin: CGFloat = 32, gap: CGFloat = 40, column: CGFloat = 320
        let side = max(0, min(size.height - margin * 2, size.width - margin * 2 - gap - column))
        return HStack(alignment: .top, spacing: gap) {
            board
                .frame(width: side, height: side)
            VStack(alignment: .leading, spacing: 14) {
                header
                    .padding(.horizontal, 4)
                #if targetEnvironment(macCatalyst)
                // Only where it fits: a hint banner needs the room first.
                if side >= (session.hint == nil ? 600 : 760) {
                    KeyLegend()
                        .padding(.top, 22)
                        .padding(.horizontal, 4)
                        .transition(.opacity)
                }
                #endif
                Spacer(minLength: 0)
                if let hint = session.hint {
                    HintBanner(hint: hint, session: session, onExplain: { lesson = $0 })
                        .transition(.move(edge: .trailing).combined(with: .opacity))
                }
                pad(hintReplacesTools: false)
            }
            .frame(width: column, height: side)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var board: some View {
        BoardView(session: session, prefs: prefs, hidden: session.isPaused)
            .overlay { if session.isPaused { pausedCard } }
    }

    private func pad(hintReplacesTools: Bool) -> some View {
        PadView(session: session, prefs: prefs, hintReplacesTools: hintReplacesTools, onExplain: { lesson = $0 })
            .disabled(session.isPaused || session.isSolved)
            .opacity(session.isSolved ? 0.4 : 1)
    }

    // MARK: Chrome

    private var title: String {
        session.game.difficulty.title
    }

    private var subtitle: some View {
        var parts: [String] = []
        switch session.game.kind {
        case let .daily(day): parts.append("Daily · \(day.shortTitle)")
        case let .practice(n): parts.append("Practice #\(n)")
        }
        if session.game.mistakes > 0 && prefs.checkMistakes {
            parts.append(session.game.mistakes == 1 ? "1 mistake" : "\(session.game.mistakes) mistakes")
        }
        return Text(parts.joined(separator: "  ·  "))
            .font(theme.uiFont(13))
            .foregroundStyle(theme.palette.inkSoft)
            .contentTransition(.numericText())
            .animation(.default, value: session.game.mistakes)
    }

    @ToolbarContentBuilder
    private var toolbar: some ToolbarContent {
        // A regular-width window (the Mac) shows these in the content instead: Catalyst folds the
        // navigation bar into the title bar, where a principal item does not survive.
        if sizeClass != .regular {
            // Puzzles open full screen in their own stack, so Back is ours: it closes the cover.
        ToolbarItem(placement: .topBarLeading) {
            Button { dismiss() } label: {
                Image(systemName: "chevron.left")
            }
            .accessibilityLabel("Back")
        }
        ToolbarItem(placement: .principal) {
                HStack(spacing: 10) {
                    Text(title)
                        .font(theme.uiFont(17, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                    if prefs.showTimer {
                        clock(size: 17, color: theme.palette.inkSoft)
                    }
                }
            }
        }
        ToolbarItemGroup(placement: .topBarTrailing) {
            Button {
                withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) { session.togglePause() }
            } label: {
                Image(systemName: session.isPaused ? "play.fill" : "pause.fill")
                    .contentTransition(.symbolEffect(.replace))
            }
            .disabled(session.isSolved)
            .accessibilityLabel(session.isPaused ? "Resume" : "Pause")

            Menu {
                Toggle(isOn: Binding(get: { session.game.autoNotes }, set: { session.setAutoNotes($0) })) {
                    Label("Auto notes", systemImage: "square.grid.3x3.topleft.filled")
                }
                Button { confirmRestart = true } label: { Label("Restart", systemImage: "arrow.counterclockwise") }
                if !session.game.kind.isDaily {
                    Button { next() } label: { Label("New puzzle", systemImage: "plus.square.on.square") }
                }
                Divider()
                Button { showSettings = true } label: { Label("Settings", systemImage: "gearshape") }
            } label: {
                Image(systemName: "ellipsis")
            }
            .disabled(session.isSolved)
            .accessibilityLabel("More")
        }
    }

    private func clock(size: CGFloat, color: Color) -> some View {
        // Ticks on the clock's own seconds (a hair after, so rounding never shows the one before).
        TimelineView(.periodic(from: session.clockOrigin.addingTimeInterval(0.01), by: 1)) { context in
            Text(Clock.format(session.elapsed(at: context.date)))
                .font(theme.clockFont(size, weight: .medium))
                .foregroundStyle(color)
                .contentTransition(.numericText(countsDown: false))
                .animation(.snappy, value: Int(session.elapsed(at: context.date)))
                // Inside the timeline, so VoiceOver reads the time now, not the time at first draw.
                .accessibilityLabel("Time \(Clock.spoken(session.elapsed(at: context.date)))")
        }
    }

    /// Difficulty, puzzle and clock above the keypad, for a regular-width window.
    private var header: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(theme.uiFont(24, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
            subtitle
            if prefs.showTimer {
                clock(size: 40, color: theme.palette.ink)
                    .padding(.top, 10)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var pausedCard: some View {
        Button {
            withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) { session.togglePause() }
        } label: {
            VStack(spacing: 12) {
                Image(systemName: "play.fill")
                    .font(.system(size: 26, weight: .semibold))
                    .foregroundStyle(theme.palette.accentInk)
                    .frame(width: 68, height: 68)
                    .background(Circle().fill(theme.palette.accent))
                Text("Paused")
                    .font(theme.uiFont(17, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                if prefs.showTimer {
                    Text(Clock.format(session.elapsed()))
                        .font(theme.clockFont(15))
                        .foregroundStyle(theme.palette.inkSoft)
                }
            }
            .padding(28)
        }
        .buttonStyle(.press(scale: 0.94))
        .transition(.scale(scale: 0.9).combined(with: .opacity))
    }

    @ViewBuilder
    private var notQuiteToast: some View {
        if notQuiteVisible {
            Label("Not quite — one or more digits are wrong", systemImage: "exclamationmark.circle")
                .font(theme.uiFont(14, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .background(Capsule().fill(theme.palette.surfaceHigh))
                .padding(.top, 8)
                .transition(.move(edge: .top).combined(with: .opacity))
        }
    }

    // MARK: Actions

    private func finish() {
        let game = session.snapshot
        let outcome = store.finish(game, style: settings.style, appearance: settings.appearance)
        if !outcome.isReplay { submitOnline(game, outcome.record) }
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(reduceMotion ? 300 : 1150))
            withAnimation(.easeOut(duration: 0.3)) { result = outcome }
        }
    }

    /// Queue/post a daily solved on its own day and keep remote stats & leaderboards in sync.
    private func submitOnline(_ game: SavedGame, _ record: SolveRecord) {
        Task { @MainActor in
            rank = await store.submitOnline(game, record: record, using: Account.shared)
        }
    }

    private func next() {
        guard !advancing else { return }
        advancing = true
        switch session.game.kind {
        case .practice:
            Task { @MainActor in
                let current = session.snapshot
                // The store lets go of an untouched puzzle; this screen must not save it back as it closes.
                if current.isUntouched { session.abandon() }
                router.replace(with: await store.nextPractice(after: current))
            }
        case let .daily(day):
            let open = Difficulty.allCases.first { !isSolved(day, $0) }
            if let open {
                Task { @MainActor in
                    let game = await store.daily(day, open)
                    router.replace(with: game)
                }
            } else {
                dismiss()
            }
        }
    }

    private func isSolved(_ day: Day, _ difficulty: Difficulty) -> Bool {
        if case .solved = store.status(.daily(day), difficulty) { return true }
        return false
    }

    private func showNotQuite() {
        withAnimation(.spring(response: 0.4, dampingFraction: 0.8)) { notQuiteVisible = true }
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(2.6))
            withAnimation(.easeOut(duration: 0.3)) { notQuiteVisible = false }
        }
    }

    private func handleKey(_ press: KeyPress) -> KeyPress.Result {
        guard let action = PlayKeys.action(key: press.key, characters: press.characters, modifiers: press.modifiers) else {
            return .ignored
        }
        return perform(action) ? .handled : .ignored
    }

    /// Keys and the Mac menu bar both land here, with the motion each action has on screen.
    @discardableResult
    private func perform(_ action: PlayAction) -> Bool {
        switch action {
        case .hint:
            withAnimation(.spring(response: 0.32, dampingFraction: 0.9)) { session.perform(action) }
        case .advanceHint, .togglePause:
            withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) { session.perform(action) }
        case .dismissHint:
            withAnimation { session.perform(action) }
        default:
            session.perform(action)
        }
    }
}
#endif

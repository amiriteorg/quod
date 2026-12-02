#if os(iOS)
import QuodCore
import QuodOnline
import SudokuEngine
import SwiftUI

struct PlayRoute: Hashable {
    let id: String
}

/// Owns navigation for the Sudoku tabs so any screen can open a puzzle or move to the next one.
@MainActor
@Observable
final class SudokuRouter {
    var path: [PlayRoute] = []
    var isLoading = false

    func open(_ game: SavedGame) {
        path.append(PlayRoute(id: game.id))
    }

    func replace(with game: SavedGame) {
        if path.isEmpty { path = [PlayRoute(id: game.id)] } else { path[path.count - 1] = PlayRoute(id: game.id) }
    }

    /// Generate (or resume) off the main thread, then push.
    func open(_ load: @escaping @MainActor () async -> SavedGame) {
        guard !isLoading else { return }
        isLoading = true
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
    @Environment(SudokuRouter.self) private var router

    @State private var session: GameSession
    @State private var result: SudokuStore.Result?
    @State private var rank: ScoreResult?
    @State private var showSettings = false
    @State private var confirmRestart = false
    @State private var notQuiteVisible = false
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
        VStack(spacing: 0) {
            Spacer(minLength: 4).frame(maxHeight: 36)
            subtitle
                .padding(.bottom, 12)
            BoardView(session: session, prefs: prefs, hidden: session.isPaused)
                .padding(.horizontal, 10)
                .overlay { if session.isPaused { pausedCard } }
                .layoutPriority(1)
            Spacer(minLength: 10)
            if let hint = session.hint {
                HintBanner(hint: hint, session: session)
                    .padding(.horizontal, 14)
                    .padding(.bottom, 10)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
            PadView(session: session, prefs: prefs)
                .padding(.horizontal, 10)
                .padding(.bottom, 6)
                .disabled(session.isPaused || session.isSolved)
                .opacity(session.isSolved ? 0.4 : 1)
        }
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
        .toolbar(.hidden, for: .tabBar)
        .sheet(isPresented: $showSettings) { SudokuSettingsView() }
        .confirmationDialog("Start this puzzle again?", isPresented: $confirmRestart, titleVisibility: .visible) {
            Button("Restart", role: .destructive) { withAnimation { session.restart() } }
        } message: {
            Text("Your digits, notes and time will be cleared.")
        }
        .onChange(of: scenePhase) { _, phase in session.setActive(phase == .active) }
        .onChange(of: session.isSolved) { _, solved in if solved { finish() } }
        .onChange(of: session.notQuite) { showNotQuite() }
        .onAppear {
            Haptics.shared.prepare()
            focused = true
        }
        .onDisappear { session.setActive(false) }
        .focusable()
        .focused($focused)
        .focusEffectDisabled()
        .onKeyPress(phases: .down, action: handleKey)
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
        ToolbarItem(placement: .principal) {
            HStack(spacing: 10) {
                Text(title)
                    .font(theme.uiFont(17, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                if prefs.showTimer {
                    TimelineView(.periodic(from: .now, by: 1)) { context in
                        Text(Clock.format(session.elapsed(at: context.date)))
                            .font(theme.clockFont(17, weight: .medium))
                            .foregroundStyle(theme.palette.inkSoft)
                            .contentTransition(.numericText(countsDown: false))
                            .animation(.snappy, value: Int(session.elapsed(at: context.date)))
                    }
                    .accessibilityLabel("Time \(Clock.spoken(session.elapsed()))")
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
            .accessibilityLabel("More")
        }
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
        submitOnline(game, outcome.record)
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(reduceMotion ? 300 : 1150))
            withAnimation(.easeOut(duration: 0.3)) { result = outcome }
        }
    }

    /// Post a daily solved on its own day, and refresh the stats on your profile.
    private func submitOnline(_ game: SavedGame, _ record: SolveRecord) {
        let account = Account.shared
        guard account.isSignedIn else { return }
        let stats = store.remoteStats
        Task { await account.pushStats(stats) }
        guard let day = game.kind.day, record.countsForStreak, day >= Day(year: 2026, month: 1, day: 1) else { return }
        let score = ScoreSubmission(date: day.key, difficulty: game.difficulty.rawValue, seconds: Int(record.seconds),
                                    mistakes: record.mistakes, hints: record.hints,
                                    grid: Board.string(game.board), solvedOn: record.solvedOn.key)
        Task { @MainActor in
            rank = try? await account.submit(score)
        }
    }

    private func next() {
        let difficulty = session.game.difficulty
        switch session.game.kind {
        case .practice:
            Task { @MainActor in
                let game = await store.practice(difficulty, fresh: true)
                router.replace(with: game)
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
        if let digit = Int(press.characters), (1...9).contains(digit) {
            session.enter(digit)
            return .handled
        }
        switch press.key {
        case .upArrow: session.moveSelection(rows: -1, cols: 0)
        case .downArrow: session.moveSelection(rows: 1, cols: 0)
        case .leftArrow: session.moveSelection(rows: 0, cols: -1)
        case .rightArrow: session.moveSelection(rows: 0, cols: 1)
        case .delete, .deleteForward: session.erase()
        case .space: session.togglePause()
        default:
            switch press.characters.lowercased() {
            case "n": session.toggleMode()
            case "u", "z": session.undo()
            case "h": session.requestHint()
            default: return .ignored
            }
        }
        return .handled
    }
}
#endif

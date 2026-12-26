#if os(iOS)
import QuodCore
import SudokuEngine
import SwiftUI

/// Resolves a route to a game once, so the screen survives the store dropping a finished game.
struct PlayHost: View {
    @State private var game: SavedGame?

    init(route: PlayRoute, store: SudokuStore = .shared) {
        _game = State(initialValue: store.games[route.id])
    }

    var body: some View {
        if let game { PlayView(game: game) } else { Color.clear }
    }
}

/// Pushes the techniques from Today.
struct LearnRoute: Hashable {}

struct TodayView: View {
    @Environment(\.theme) private var theme
    @State private var router = SudokuRouter()
    @State private var selected: Difficulty = .easy
    /// The day `selected` was picked on.
    @State private var pickedOn: Day?
    @State private var preview: [Difficulty: Puzzle] = [:]
    @State private var showSettings = false
    /// How today's solved puzzles were filled in, for their pictures.
    @State private var stories: [Difficulty: SolveStory] = [:]
    @State private var reviewing: SolveRecord?
    @Namespace private var zoom
    private let store: SudokuStore = .shared

    var body: some View {
        let today = store.currentDay
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 28) {
                    header(today)
                    dailyCard(today)
                    if let open = store.latestInProgress(besides: today) {
                        continueCard(open)
                    }
                    practice
                    NavigationLink(value: LearnRoute()) { LearnCard(learn: .shared) }
                        .buttonStyle(.press(scale: 0.98))
                        .accessibilityIdentifier("learn")
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 32)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
            .scrollIndicators(.hidden)
            .background(ThemedBackground())
            .toolbar(.hidden, for: .navigationBar)
            .statusBarBacking()
            .navigationDestination(for: LearnRoute.self) { _ in LearnView(learn: .shared) }
            .fullScreenCover(item: $router.presented) { route in
                PlayCover(route: route, zoom: zoom, sourceID: router.sourceID)
                    .environment(router)
            }
            .sheet(isPresented: $showSettings) { SudokuSettingsView() }
            .sheet(item: $reviewing) { ReviewView(record: $0, store: store) }
            .overlay { if router.isLoading { LoadingVeil() } }
        }
        .environment(router)
        .task(id: today) {
            // This runs again whenever the tab comes back: only a new day picks a new level.
            if pickedOn != today {
                pickedOn = today
                selected = Difficulty.allCases.first { !store.dailiesSolved(on: today).contains($0) } ?? .medium
            }
            store.prefetch(today)
            for difficulty in Difficulty.allCases {
                preview[difficulty] = await PuzzleFactory.shared.puzzle(.daily(today), difficulty)
            }
        }
        .task(id: "\(today.key) \(store.records.count)") {
            stories = Dictionary(uniqueKeysWithValues: Difficulty.allCases.compactMap { level in
                store.solveLog(PuzzleSeed.id(.daily(today), level)).flatMap(SolveStory.init).map { (level, $0) }
            })
        }
        .onChange(of: DeepLinkRouter.shared.pendingDaily, initial: true) { _, target in
            guard let target else { return }
            DeepLinkRouter.shared.pendingDaily = nil
            selected = target
            pickedOn = store.currentDay
            // A solved daily is shown as solved, not reopened as a fresh grid to replay.
            if case .solved = store.status(.daily(store.currentDay), target) { return }
            router.open { await store.daily(store.currentDay, target) }
        }
    }

    // MARK: Header

    private func header(_ today: Day) -> some View {
        HStack(alignment: .firstTextBaseline) {
            VStack(alignment: .leading, spacing: 6) {
                QuodWordmark(height: 16)
                    .padding(.bottom, 4)
                Text(today.longTitle.uppercased())
                    .font(theme.uiFont(13, weight: .semibold))
                    .tracking(1)
                    .foregroundStyle(theme.palette.inkSoft)
                ThemedTitle("Today", size: 40)
            }
            Spacer()
            HStack(spacing: 8) {
                Button { DeepLinkRouter.shared.requestedTab = 3 } label: {
                    StreakBadge(count: store.currentStreak, doneToday: !store.dailiesSolved(on: today).isEmpty)
                }
                .buttonStyle(.press(scale: 0.94))
                Button { showSettings = true } label: {
                    Image(systemName: "gearshape")
                        .font(.system(size: 17, weight: .medium))
                        .foregroundStyle(theme.palette.ink)
                        .frame(width: 38, height: 38)
                        .background(Circle().fill(theme.palette.surface))
                        .overlay(Circle().strokeBorder(theme.palette.hairline, lineWidth: 0.5))
                }
                .buttonStyle(.press(scale: 0.9))
                .accessibilityLabel("Settings")
            }
        }
        .padding(.top, 12)
    }

    // MARK: Daily

    private func dailyCard(_ today: Day) -> some View {
        VStack(alignment: .leading, spacing: 18) {
            HStack {
                SectionLabel("Daily puzzles")
                Spacer()
                Text("Same grids for everyone")
                    .font(theme.uiFont(12))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            DifficultyPicker(selected: $selected) { difficulty in
                store.status(.daily(today), difficulty)
            }
            HStack(alignment: .center, spacing: 18) {
                Group {
                    if let story = stories[selected], isSolved(store.status(.daily(today), selected)) {
                        Fingerprint(givens: story.givens, order: story.order)
                    } else {
                        MiniGrid(givens: preview[selected]?.givens, game: store.games[PuzzleSeed.id(.daily(today), selected)],
                                 solved: isSolved(store.status(.daily(today), selected)))
                    }
                }
                    .frame(width: 128, height: 128)
                    .zoomSource("daily", in: zoom)
                    .id(selected)
                    .transition(.asymmetric(insertion: .scale(scale: 0.92).combined(with: .opacity), removal: .opacity))
                VStack(alignment: .leading, spacing: 6) {
                    Text(selected.title)
                        .font(theme.uiFont(22, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                    Text(selected.summary)
                        .font(theme.uiFont(14))
                        .foregroundStyle(theme.palette.inkSoft)
                    if let best = store.best(selected, dailyOnly: true) {
                        Text("Daily best \(Clock.format(best))")
                            .font(theme.clockFont(13, weight: .medium))
                            .foregroundStyle(theme.palette.inkSoft)
                    }
                    Spacer(minLength: 6)
                    PlayButton(status: store.status(.daily(today), selected),
                               review: { reviewing = store.record(.daily(today), selected) }) {
                        let difficulty = selected
                        router.open { await store.daily(today, difficulty) }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .animation(.spring(response: 0.4, dampingFraction: 0.85), value: selected)
        }
        .card()
    }

    private func isSolved(_ status: SudokuStore.Status) -> Bool {
        if case .solved = status { return true }
        return false
    }

    private func continueCard(_ game: SavedGame) -> some View {
        Button { router.sourceID = "continue"; router.open(game) } label: {
            HStack(spacing: 14) {
                ProgressRing(progress: game.progress)
                    .frame(width: 36, height: 36)
                VStack(alignment: .leading, spacing: 3) {
                    Text("Continue \(game.difficulty.title.lowercased())")
                        .font(theme.uiFont(16, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                    Text(continueDetail(game))
                        .font(theme.clockFont(13, weight: .regular))
                        .foregroundStyle(theme.palette.inkSoft)
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(theme.palette.inkFaint)
            }
            .card(padding: 16)
            .zoomSource("continue", in: zoom)
        }
        .buttonStyle(.press(scale: 0.98))
    }

    private func continueDetail(_ game: SavedGame) -> String {
        let place = switch game.kind {
        case let .daily(day): "Daily \(day.shortTitle)"
        case let .practice(n): "Practice #\(n)"
        }
        return "\(place) · \(Clock.format(game.elapsed))"
    }

    // MARK: Practice

    private var practice: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionLabel("Practice")
            VStack(spacing: 0) {
                ForEach(Difficulty.allCases) { difficulty in
                    PracticeRow(difficulty: difficulty, store: store) {
                        router.open(from: "practice-\(difficulty.rawValue)") { await store.practice(difficulty) }
                    }
                    .zoomSource("practice-\(difficulty.rawValue)", in: zoom)
                    if difficulty != .hard {
                        Rectangle().fill(theme.palette.hairline).frame(height: 0.5).padding(.leading, 16)
                    }
                }
            }
            .background(RoundedRectangle(cornerRadius: theme.isPixel ? 4 : theme.cornerRadius + 8, style: .continuous)
                .fill(theme.palette.surface))
            .overlay(RoundedRectangle(cornerRadius: theme.isPixel ? 4 : theme.cornerRadius + 8, style: .continuous)
                .strokeBorder(theme.palette.hairline, lineWidth: theme.isPixel ? 2 : 0.5))
            Text("Unlimited puzzles, graded by the techniques they need.")
                .font(theme.uiFont(12))
                .foregroundStyle(theme.palette.inkSoft)
                .padding(.leading, 4)
        }
    }
}

// MARK: - Pieces

struct StreakBadge: View {
    @Environment(\.theme) private var theme
    let count: Int
    let doneToday: Bool

    var body: some View {
        HStack(spacing: 5) {
            Image(systemName: doneToday ? "flame.fill" : "flame")
                .foregroundStyle(count > 0 ? theme.palette.accent : theme.palette.inkFaint)
                .symbolEffect(.bounce, value: count)
            Text("\(count)")
                .font(theme.clockFont(17, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
                .contentTransition(.numericText(value: Double(count)))
        }
        .font(.system(size: 17, weight: .semibold))
        .padding(.horizontal, 12)
        .padding(.vertical, 7)
        .background(Capsule().fill(theme.palette.surface))
        .overlay(Capsule().strokeBorder(theme.palette.hairline, lineWidth: 0.5))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(count)-day streak")
    }
}

/// Three levels with a small status mark each; the selection slides.
struct DifficultyPicker: View {
    @Environment(\.theme) private var theme
    @Namespace private var thumb
    @Binding var selected: Difficulty
    let status: (Difficulty) -> SudokuStore.Status

    var body: some View {
        HStack(spacing: 4) {
            ForEach(Difficulty.allCases) { difficulty in
                let isOn = difficulty == selected
                Button {
                    guard !isOn else { return }
                    Haptics.shared.play(.tick)
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.82)) { selected = difficulty }
                } label: {
                    HStack(spacing: 5) {
                        StatusMark(status: status(difficulty), onAccent: isOn)
                        Text(difficulty.title)
                            .font(theme.uiFont(14, weight: .semibold))
                    }
                    .foregroundStyle(isOn ? theme.palette.accentInk : theme.palette.ink)
                    .frame(maxWidth: .infinity, minHeight: 36)
                    .background {
                        if isOn {
                            Capsule().fill(theme.palette.accent)
                                .matchedGeometryEffect(id: "thumb", in: thumb)
                        }
                    }
                    .contentShape(Capsule())
                }
                .buttonStyle(.press(scale: 0.96, haptic: nil))
                // The status mark is a symbol VoiceOver would read as "selected" on a solved level.
                .accessibilityLabel(difficulty.title)
                .accessibilityValue(status(difficulty).spoken)
                .accessibilityAddTraits(isOn ? .isSelected : [])
            }
        }
        .padding(3)
        .background(Capsule().fill(theme.palette.background.opacity(theme.isDark ? 0.8 : 0.7)))
    }
}

private extension SudokuStore.Status {
    var spoken: String {
        switch self {
        case .fresh: ""
        case let .playing(progress, _): "\(Int((progress * 100).rounded())) percent done"
        case let .solved(seconds): "Solved in \(Clock.spoken(seconds))"
        }
    }
}

struct StatusMark: View {
    @Environment(\.theme) private var theme
    let status: SudokuStore.Status
    var onAccent = false

    var body: some View {
        let color = onAccent ? theme.palette.accentInk : theme.palette.accent
        switch status {
        case .solved:
            Image(systemName: "checkmark.circle.fill").font(.system(size: 13, weight: .bold)).foregroundStyle(color)
        case let .playing(progress, _):
            ProgressRing(progress: progress, lineWidth: 2, tint: color).frame(width: 12, height: 12)
        case .fresh:
            EmptyView()
        }
    }
}

struct ProgressRing: View {
    @Environment(\.theme) private var theme
    let progress: Double
    var lineWidth: CGFloat = 3
    var tint: Color?

    var body: some View {
        ZStack {
            Circle().stroke((tint ?? theme.palette.accent).opacity(0.22), lineWidth: lineWidth)
            Circle().trim(from: 0, to: max(0.02, progress))
                .stroke(tint ?? theme.palette.accent, style: StrokeStyle(lineWidth: lineWidth, lineCap: .round))
                .rotationEffect(.degrees(-90))
        }
        .animation(.easeOut(duration: 0.4), value: progress)
    }
}

struct PlayButton: View {
    @Environment(\.theme) private var theme
    let status: SudokuStore.Status
    /// Look back on a solved puzzle.
    let review: () -> Void
    let action: () -> Void

    var body: some View {
        switch status {
        case let .solved(seconds):
            Button(action: review) {
                HStack(spacing: 6) {
                    // Large text on a small screen has room for the time, which is what matters.
                    ViewThatFits(in: .horizontal) {
                        Label("Solved in \(Clock.format(seconds))", systemImage: "checkmark")
                        Label(Clock.format(seconds), systemImage: "checkmark")
                    }
                    .lineLimit(1)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 12, weight: .bold))
                        .opacity(0.6)
                }
                .font(theme.uiFont(15, weight: .semibold))
                .foregroundStyle(theme.palette.accent)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.press(scale: 0.97))
            .accessibilityLabel("Solved in \(Clock.spoken(seconds))")
            .accessibilityHint("Looks back on the solve")
        default:
            Button(action: action) {
                HStack(spacing: 6) {
                    Image(systemName: "play.fill").font(.system(size: 12, weight: .bold))
                    // "Resume · 12:34" is wider than the column beside the preview on most iPhones:
                    // keep it to one line and let it shrink a little rather than wrap.
                    Text(title)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
                .font(theme.uiFont(16, weight: .semibold))
                .foregroundStyle(theme.palette.accentInk)
                .padding(.horizontal, 18)
                .frame(minHeight: 44)
                .background(Capsule().fill(theme.palette.accent))
            }
            .buttonStyle(.press(scale: 0.94))
        }
    }

    private var title: String {
        if case let .playing(_, elapsed) = status { return "Resume · \(Clock.format(elapsed))" }
        return "Play"
    }
}

private struct PracticeRow: View {
    @Environment(\.theme) private var theme
    let difficulty: Difficulty
    let store: SudokuStore
    let action: () -> Void

    var body: some View {
        let open = store.practiceInProgress(difficulty)
        Button(action: action) {
            HStack(spacing: 14) {
                DifficultyDots(difficulty: difficulty)
                VStack(alignment: .leading, spacing: 3) {
                    Text(difficulty.title)
                        .font(theme.uiFont(17, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                    Text(open.map { "In progress · \(Clock.format($0.elapsed))" } ?? difficulty.summary)
                        .font(theme.uiFont(13))
                        .foregroundStyle(open == nil ? theme.palette.inkSoft : theme.palette.accent)
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 3) {
                    Text(store.best(difficulty).map(Clock.format) ?? "—")
                        .font(theme.clockFont(17, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                    Text("Best")
                        .font(theme.uiFont(11, weight: .medium))
                        .foregroundStyle(theme.palette.inkFaint)
                }
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(theme.palette.inkFaint)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 14)
            .contentShape(Rectangle())
        }
        .buttonStyle(.press(scale: 0.98))
        .accessibilityIdentifier("practice.\(difficulty.rawValue)")
    }
}

/// One, two or three filled dots for the level.
struct DifficultyDots: View {
    @Environment(\.theme) private var theme
    let difficulty: Difficulty

    var body: some View {
        let level = Difficulty.allCases.firstIndex(of: difficulty)! + 1
        HStack(spacing: 3) {
            ForEach(1...3, id: \.self) { i in
                RoundedRectangle(cornerRadius: theme.isPixel ? 0 : 2, style: .continuous)
                    .fill(i <= level ? theme.palette.accent : theme.palette.hairline)
                    .frame(width: 5, height: 6 + CGFloat(i) * 4)
            }
        }
        .frame(width: 24, height: 20, alignment: .bottom)
        .accessibilityHidden(true)
    }
}

/// A thumbnail of a puzzle in the pixel language of the wordmark: one small square per cell, clues
/// in soft ink, the player's progress in the accent, empty cells barely there. Boxes are set apart
/// by space, not lines.
struct MiniGrid: View {
    @Environment(\.theme) private var theme
    let givens: [Int]?
    let game: SavedGame?
    var solved = false

    var body: some View {
        Canvas { context, size in
            let p = theme.palette
            let boxGap = size.width * 0.035
            let cell = (size.width - 2 * boxGap) / 9
            let dot = cell * 0.74
            var ink = Path(), progress = Path(), empty = Path()
            for index in 0..<81 {
                let row = index / 9, col = index % 9
                let x = CGFloat(col) * cell + CGFloat(col / 3) * boxGap + (cell - dot) / 2
                let y = CGFloat(row) * cell + CGFloat(row / 3) * boxGap + (cell - dot) / 2
                let rect = CGRect(x: x, y: y, width: dot, height: dot)
                if (givens?[index] ?? 0) != 0 {
                    ink.addRect(rect)
                } else if solved || (game?.values[index] ?? 0) != 0 {
                    progress.addRect(rect)
                } else {
                    empty.addRect(rect)
                }
            }
            context.fill(empty, with: .color(p.ink.opacity(theme.isDark ? 0.07 : 0.06)))
            context.fill(ink, with: .color(p.ink.opacity(0.62)))
            context.fill(progress, with: .color(p.accent))
        }
        .opacity(givens == nil ? 0.3 : 1)
        .animation(.easeOut(duration: 0.3), value: givens == nil)
        .accessibilityHidden(true)
    }
}

/// A brief veil while a puzzle is composed. Usually too quick to notice.
struct LoadingVeil: View {
    @Environment(\.theme) private var theme
    @State private var visible = false

    var body: some View {
        ZStack {
            if visible {
                theme.palette.background.opacity(0.5).ignoresSafeArea()
                ProgressView().controlSize(.large).tint(theme.palette.accent)
            }
        }
        .task {
            try? await Task.sleep(for: .milliseconds(180))
            withAnimation { visible = true }
        }
    }
}
#endif

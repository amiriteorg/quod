#if os(iOS)
import QuodCore
import SudokuEngine
import SwiftUI

/// A solve as one picture, with no digits to spoil: clues in ink, and every other cell in the accent,
/// from faint for the first one filled to full for the last.
struct Fingerprint: View, Animatable {
    @Environment(\.theme) private var theme
    let givens: [Int]
    let order: [Double?]
    /// How much of the solve to show, 0...1. Animates.
    var progress: Double = 1

    nonisolated var animatableData: Double {
        get { progress }
        set { progress = newValue }
    }

    var body: some View {
        // Read here: a Canvas may draw off the main actor.
        let ink = theme.palette.ink, accent = theme.palette.accent, isDark = theme.isDark
        Canvas { [givens, order, progress] context, size in
            let gap = size.width * 0.035
            let cell = (size.width - 2 * gap) / 9
            let dot = cell * 0.78
            for index in 0..<81 {
                let row = index / 9, col = index % 9
                let rect = CGRect(x: CGFloat(col) * cell + CGFloat(col / 3) * gap + (cell - dot) / 2,
                                  y: CGFloat(row) * cell + CGFloat(row / 3) * gap + (cell - dot) / 2, width: dot, height: dot)
                let color: Color = if givens[index] != 0 {
                    ink.opacity(0.62)
                } else if let place = order[index], place <= progress {
                    accent.opacity(0.28 + 0.72 * place)
                } else {
                    ink.opacity(isDark ? 0.07 : 0.06)
                }
                context.fill(Path(rect), with: .color(color))
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .accessibilityHidden(true)
    }
}

/// The picture that is shared: the fingerprint, the time and what was good about it. No digits.
struct ShareCard: View {
    @Environment(\.theme) private var theme
    let record: SolveRecord
    let givens: [Int]
    let order: [Double?]
    let streak: Int?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                QuodWordmark(height: 18)
                Spacer()
                Text("quod.app")
                    .font(theme.uiFont(13, weight: .medium))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            Spacer(minLength: 0)
            Fingerprint(givens: givens, order: order)
            Spacer(minLength: 0)
            Text(SolveShare.title(record))
                .font(theme.uiFont(14, weight: .medium))
                .foregroundStyle(theme.palette.inkSoft)
            HStack(alignment: .firstTextBaseline) {
                Text(Clock.format(record.seconds))
                    .font(theme.clockFont(52, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                Spacer()
                if record.countsForStreak, let streak, streak > 1 {
                    HStack(spacing: 5) {
                        Image(systemName: "flame.fill").foregroundStyle(theme.palette.accent)
                        Text("\(streak)").foregroundStyle(theme.palette.ink)
                    }
                    .font(theme.clockFont(24, weight: .semibold))
                }
            }
            Text((SolveShare.merits(record) + ["filled faint to bold"]).joined(separator: " · "))
                .font(theme.uiFont(13))
                .foregroundStyle(theme.palette.inkSoft)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .padding(28)
        .frame(width: 360, height: 540)
        .background(theme.palette.background)
    }

    /// The card in the player's look, at three pixels a point.
    @MainActor
    static func image(_ record: SolveRecord, givens: [Int], order: [Double?], streak: Int?, theme: Theme) -> UIImage? {
        let renderer = ImageRenderer(content: ShareCard(record: record, givens: givens, order: order, streak: streak)
            .environment(\.theme, theme))
        renderer.scale = 3
        renderer.isOpaque = true
        return renderer.uiImage
    }
}

extension ShareSheet {
    /// Share a solve: its picture and its line of text.
    static func present(_ record: SolveRecord, givens: [Int]?, order: [Double?]?, streak: Int?, theme: Theme) {
        // Without a log there is no order to show: every cell counts as filled at the end.
        let image = givens.flatMap { givens in
            ShareCard.image(record, givens: givens, order: order ?? givens.map { $0 == 0 ? 1 : nil }, streak: streak, theme: theme)
        }
        let picture = image.map { SharedPicture(image: $0, title: SolveShare.title(record)) }
        present([picture, SolveShare.text(record, streak: streak)].compactMap { $0 as Any? })
    }
}

/// A finished puzzle, looked back on: the solve replayed, its pace, and where it slowed down.
struct ReviewView: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let record: SolveRecord
    let store: SudokuStore
    /// The solve to show, or nil for the one the store kept.
    var log: SolveLog?

    @State private var puzzle: Puzzle?
    @State private var story: SolveStory?
    @State private var pause: SolveStory.Pause?
    @State private var hardest: Technique?
    /// How many events are on the board.
    @State private var position = 0
    @State private var isPlaying = false
    @State private var lesson: Technique?
    @State private var loaded = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 18) {
                    board
                    if let story {
                        player(story)
                    } else if loaded {
                        Text("This one was solved on another device, or before Quod kept replays. The finished grid is all there is.")
                            .font(theme.uiFont(13))
                            .foregroundStyle(theme.palette.inkSoft)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 6)
                    }
                    numbers
                    if let pause, let story { slowest(pause, story) }
                }
                .padding(.horizontal, 14)
                .padding(.top, 6)
                .padding(.bottom, 28)
                .frame(maxWidth: 560)
                .frame(maxWidth: .infinity)
            }
            .scrollIndicators(.hidden)
            .background(ThemedBackground())
            .navigationTitle(SolveShare.title(record))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button { share() } label: { Image(systemName: "square.and.arrow.up") }
                        .disabled(puzzle == nil)
                        .accessibilityLabel("Share")
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }.keyboardShortcut(.cancelAction)
                }
            }
        }
        .presentationBackground(theme.palette.background)
        .sheet(item: $lesson) { LessonView(technique: $0) }
        .task { await load() }
        .task(id: isPlaying) { await play() }
    }

    private func load() async {
        if let log = log ?? store.solveLog(record.id), let told = SolveStory(log) {
            story = told
            position = told.events.count
            pause = told.longestPause.flatMap { $0.seconds >= 10 ? $0 : nil }
            puzzle = Puzzle(givens: log.givens, solution: log.solution, difficulty: record.difficulty, hardest: nil, seed: "")
        } else {
            puzzle = await PuzzleFactory.shared.puzzle(record.kind, record.difficulty)
        }
        hardest = puzzle.flatMap { Grader.grade($0.givens).hardest }
        loaded = true
    }

    /// The whole solve in about twelve seconds, one digit at a time, whatever it took.
    private func play() async {
        guard isPlaying, let story else { return }
        if position >= story.events.count { position = 0 }
        let beat = min(0.35, max(0.05, 12 / Double(story.events.count)))
        while position < story.events.count {
            try? await Task.sleep(for: .seconds(beat))
            if Task.isCancelled { return }
            position += 1
        }
        Haptics.shared.play(.unitComplete)
        isPlaying = false
    }

    // MARK: Board

    private var board: some View {
        let digits = story?.board(after: position) ?? puzzle?.solution ?? Array(repeating: 0, count: 81)
        let isRunning = story.map { position > 0 && position < $0.events.count } ?? false
        let current = isRunning ? story?.events[position - 1] : nil
        // Stopped at the longest pause, point at the cell it was waiting for.
        let waiting = !isPlaying && isRunning && position == pause?.after ? pause?.event.cell : nil
        let wrong = Set((0..<81).filter { digits[$0] != 0 && digits[$0] != puzzle?.solution[$0] })
        return BoardFigure(
            digits: digits,
            isGiven: { (puzzle?.givens[$0] ?? 0) != 0 },
            picks: Set([waiting ?? current?.cell].compactMap { $0 }),
            wrong: puzzle == nil ? [] : wrong,
            entries: current.map { [$0.cell: position] } ?? [:])
            .opacity(puzzle == nil ? 0.4 : 1)
    }

    private func player(_ story: SolveStory) -> some View {
        HStack(spacing: 12) {
            Button {
                Haptics.shared.play(.toggle)
                isPlaying.toggle()
            } label: {
                Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(theme.palette.accentInk)
                    .contentTransition(.symbolEffect(.replace))
                    .frame(width: 48, height: 48)
                    .background(Circle().fill(theme.palette.accent))
            }
            .buttonStyle(.press(scale: 0.92, haptic: nil))
            .accessibilityLabel(isPlaying ? "Pause the replay" : "Replay the solve")
            PaceTrack(story: story, total: max(record.seconds, 1), position: Binding(
                get: { position },
                set: { next in
                    isPlaying = false
                    position = next
                }))
                .frame(height: 48)
            Text(Clock.format(TimeInterval(position == 0 ? 0 : position == story.events.count ? Int(record.seconds) : story.events[position - 1].seconds)))
                .font(theme.clockFont(14, weight: .medium))
                .foregroundStyle(theme.palette.inkSoft)
                .frame(minWidth: 42, alignment: .trailing)
        }
        .padding(.horizontal, 4)
    }

    // MARK: Numbers

    private var numbers: some View {
        // The technique's name gets a row of its own when large text leaves it no room.
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 6) {
                counts
                hardestStep.fixedSize(horizontal: true, vertical: false)
            }
            VStack(spacing: 14) {
                HStack(spacing: 6) { counts }
                hardestStep
            }
        }
        .frame(maxWidth: .infinity)
        .card(padding: 14)
    }

    @ViewBuilder
    private var counts: some View {
        number(Clock.format(record.seconds), "Time")
        number("\(record.mistakes)", record.mistakes == 1 ? "Mistake" : "Mistakes")
        number("\(record.hints)", record.hints == 1 ? "Hint" : "Hints")
    }

    private var hardestStep: some View {
        Button { lesson = hardest } label: { number(hardest?.title ?? "—", "Hardest step", links: hardest != nil) }
            .buttonStyle(.press(scale: 0.96))
            .disabled(hardest == nil)
    }

    private func number(_ value: String, _ label: String, links: Bool = false) -> some View {
        VStack(spacing: 3) {
            Text(value)
                .font(theme.uiFont(16, weight: .semibold))
                .foregroundStyle(links ? theme.palette.accent : theme.palette.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            Text(label)
                .font(theme.uiFont(11))
                .foregroundStyle(theme.palette.inkSoft)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }

    private func slowest(_ pause: SolveStory.Pause, _ story: SolveStory) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            SectionLabel("Longest pause")
            Text(slowestText(pause))
                .font(theme.uiFont(15))
                .foregroundStyle(theme.palette.ink)
                .fixedSize(horizontal: false, vertical: true)
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 10) { pauseActions(pause) }
                VStack(alignment: .leading, spacing: 10) { pauseActions(pause) }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(padding: 16)
    }

    @ViewBuilder
    private func pauseActions(_ pause: SolveStory.Pause) -> some View {
        pill("See the board then") {
            isPlaying = false
            withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) { position = pause.after }
        }
        if let technique = pause.technique {
            pill(technique.title) { lesson = technique }
                .accessibilityLabel("Learn \(technique.title)")
        }
    }

    private func slowestText(_ pause: SolveStory.Pause) -> String {
        let place = "row \(Board.row(pause.event.cell) + 1), column \(Board.col(pause.event.cell) + 1)"
        var text = "\(Clock.format(TimeInterval(pause.seconds))) before the \(pause.event.digit) in \(place)\(pause.event.byHint ? ", with a hint" : "")."
        if let technique = pause.technique, technique > .hiddenSingle {
            text += " There was \(technique.inSentence) to find."
        } else if pause.technique != nil {
            text += " It was a single all along."
        }
        return text
    }

    private func pill(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(theme.uiFont(14, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
                .lineLimit(1)
                .padding(.horizontal, 14)
                .frame(minHeight: 36)
                .background(Capsule().fill(theme.palette.surfaceHigh))
        }
        .buttonStyle(.press(scale: 0.95))
    }

    private func share() {
        ShareSheet.present(record, givens: puzzle?.givens, order: story?.order, streak: nil, theme: theme)
    }
}

/// Digits placed over time, as a line to drag along: flat where the solve stood still.
private struct PaceTrack: View {
    @Environment(\.theme) private var theme
    let story: SolveStory
    let total: TimeInterval
    @Binding var position: Int

    var body: some View {
        GeometryReader { proxy in
            let size = proxy.size
            let points = line(in: size)
            let cursor = points[min(position, points.count - 1)]
            ZStack(alignment: .topLeading) {
                path(points, close: size).fill(theme.palette.accent.opacity(0.12))
                path(points).stroke(theme.palette.accent.opacity(0.4), style: StrokeStyle(lineWidth: 2, lineJoin: .round))
                path(Array(points.prefix(position + 1))).stroke(theme.palette.accent, style: StrokeStyle(lineWidth: 2.5, lineCap: .round, lineJoin: .round))
                RoundedRectangle(cornerRadius: theme.isPixel ? 0 : 5)
                    .fill(theme.palette.accent)
                    .frame(width: 10, height: 10)
                    .position(cursor)
            }
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { value in
                let next = index(at: value.location.x / max(1, size.width) * total)
                guard next != position else { return }
                position = next
                Haptics.shared.play(.tick)
            })
        }
        .accessibilityElement()
        .accessibilityLabel("Moment in the solve")
        .accessibilityValue("\(position) of \(story.events.count) moves")
        .accessibilityAdjustableAction { direction in
            let step = max(1, story.events.count / 10)
            position = min(story.events.count, max(0, position + (direction == .increment ? step : -step)))
        }
    }

    /// One point per event, plus the start: x is the clock, y the cells filled.
    private func line(in size: CGSize) -> [CGPoint] {
        let inset: CGFloat = 6
        let start = story.opening.filter { $0 != 0 }.count
        let span = CGFloat(max(1, 81 - start))
        var board = story.opening, filled = start
        var points = [CGPoint(x: 0, y: size.height - inset)]
        for event in story.events {
            filled += (event.digit != 0 ? 1 : 0) - (board[event.cell] != 0 ? 1 : 0)
            board[event.cell] = event.digit
            points.append(CGPoint(x: size.width * min(1, CGFloat(event.seconds) / total),
                                  y: size.height - inset - (size.height - inset * 2) * CGFloat(filled - start) / span))
        }
        return points
    }

    /// Steps, not slopes: nothing happens between two digits.
    private func path(_ points: [CGPoint], close size: CGSize? = nil) -> Path {
        Path { path in
            guard let first = points.first else { return }
            path.move(to: first)
            for (previous, next) in zip(points, points.dropFirst()) {
                path.addLine(to: CGPoint(x: next.x, y: previous.y))
                path.addLine(to: next)
            }
            if let size, let last = points.last {
                path.addLine(to: CGPoint(x: last.x, y: size.height))
                path.addLine(to: CGPoint(x: first.x, y: size.height))
                path.closeSubpath()
            }
        }
    }

    private func index(at seconds: TimeInterval) -> Int {
        story.events.lastIndex { TimeInterval($0.seconds) <= seconds }.map { $0 + 1 } ?? 0
    }
}
#endif

#if os(iOS)
import QuodCore
import QuodOnline
import SudokuEngine
import SwiftUI

/// The moment after the last digit: time, what it took, what it earned. Pieces arrive in sequence,
/// each with its own small tap.
struct SolvedView: View {
    @Environment(\.theme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let result: SudokuStore.Result
    let game: SavedGame
    let store: SudokuStore
    var rank: ScoreResult?
    let onNext: () -> Void
    let onDone: () -> Void

    @State private var stage = 0
    @State private var stickersShown = false
    @State private var shownStreak = 0
    @State private var hardest: Technique?

    var body: some View {
        ZStack(alignment: .bottom) {
            Rectangle()
                .fill(.ultraThinMaterial)
                .overlay(theme.palette.background.opacity(0.35))
                .ignoresSafeArea()
                .onTapGesture {}

            // Early solves bring stickers and trophies, and the card can outgrow a small screen:
            // then it scrolls instead of clipping its top.
            ViewThatFits(in: .vertical) {
                card
                ScrollView { card }
                    .scrollIndicators(.hidden)
                    .scrollBounceBehavior(.basedOnSize)
            }
            .padding(.horizontal, 12)
            .padding(.bottom, 8)
            .offset(y: stage >= 1 ? 0 : 500)
        }
        .task { await play() }
    }

    private var card: some View {
        VStack(spacing: 22) {
            header
            time
            stats
            if result.record.kind.isDaily { streak }
            if !result.stickers.isEmpty { stickerReveal }
            if !result.earned.isEmpty { trophies }
            buttons
        }
        .padding(.horizontal, 24)
        .padding(.top, 28)
        .padding(.bottom, 20)
        .frame(maxWidth: 520)
        .background(
            RoundedRectangle(cornerRadius: theme.isPixel ? 4 : 32, style: .continuous)
                .fill(theme.palette.surface)
                .shadow(color: .black.opacity(0.18), radius: 30, y: 10))
        .overlay(RoundedRectangle(cornerRadius: theme.isPixel ? 4 : 32, style: .continuous)
            .strokeBorder(theme.palette.hairline, lineWidth: theme.isPixel ? 2 : 0.5))
    }

    // MARK: Pieces

    private var header: some View {
        VStack(spacing: 6) {
            Text(kicker)
                .font(theme.uiFont(13, weight: .medium))
                .foregroundStyle(theme.palette.inkSoft)
            ThemedTitle("Solved", size: 34)
        }
    }

    private var kicker: String {
        switch game.kind {
        case let .daily(day): "Daily · \(day.shortTitle) · \(game.difficulty.title)"
        case let .practice(n): "Practice #\(n) · \(game.difficulty.title)"
        }
    }

    private var time: some View {
        VStack(spacing: 8) {
            Text(Clock.format(result.record.seconds))
                .font(theme.clockFont(64, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
                .scaleEffect(stage >= 2 ? 1 : 0.94)
                .opacity(stage >= 2 ? 1 : 0)
            Group {
                if result.isNewBest {
                    Label("New personal best", systemImage: "star.fill")
                        .foregroundStyle(theme.palette.accentInk)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 5)
                        .background(Capsule().fill(theme.palette.accent))
                } else if let best = store.best(game.difficulty), result.record.countsForBest {
                    Text("Best \(Clock.format(best))")
                        .foregroundStyle(theme.palette.inkSoft)
                } else if !result.record.countsForBest {
                    Text("Hinted solves don’t count toward bests")
                        .foregroundStyle(theme.palette.inkSoft)
                }
            }
            .font(theme.uiFont(13, weight: .semibold))
            .opacity(stage >= 3 ? 1 : 0)
            .scaleEffect(stage >= 3 ? 1 : 0.92)
            if let rank, rank.ranked, let place = rank.rank, let total = rank.total {
                Label("#\(place) of \(total) today", systemImage: "list.number")
                    .font(theme.uiFont(13, weight: .semibold))
                    .foregroundStyle(theme.palette.accent)
                    .transition(.opacity.combined(with: .scale(scale: 0.95)))
            }
        }
        .animation(.easeOut(duration: 0.25), value: rank)
    }

    /// New stickers slide in one after another, each with a small tap.
    private var stickerReveal: some View {
        VStack(spacing: 10) {
            Text(result.stickers.count == 1 ? "New sticker" : "New stickers")
                .font(theme.uiFont(12, weight: .bold))
                .tracking(1)
                .foregroundStyle(theme.palette.inkSoft)
            HStack(spacing: 14) {
                ForEach(Array(result.stickers.prefix(4).enumerated()), id: \.element.id) { index, sticker in
                    VStack(spacing: 6) {
                        StickerView(sticker, size: 62)
                        Text(sticker.name).font(theme.uiFont(11, weight: .medium)).foregroundStyle(theme.palette.ink).lineLimit(1)
                    }
                    .frame(maxWidth: 90)
                    .scaleEffect(stickersShown ? 1 : 0.6)
                    .rotationEffect(.degrees(stickersShown ? 0 : -14))
                    .opacity(stickersShown ? 1 : 0)
                    .animation(.spring(response: 0.42, dampingFraction: 0.78).delay(Double(index) * 0.12), value: stickersShown)
                }
            }
        }
    }

    private var stats: some View {
        HStack(spacing: 0) {
            stat("\(result.record.mistakes)", result.record.mistakes == 1 ? "Mistake" : "Mistakes")
            divider
            stat("\(result.record.hints)", result.record.hints == 1 ? "Hint" : "Hints")
            divider
            stat(hardest?.title ?? "—", "Hardest step")
        }
        .padding(.vertical, 12)
        .background(RoundedRectangle(cornerRadius: theme.isPixel ? 2 : 16, style: .continuous).fill(theme.palette.background.opacity(0.6)))
        .opacity(stage >= 3 ? 1 : 0)
    }

    private var divider: some View {
        Rectangle().fill(theme.palette.hairline).frame(width: 0.5, height: 30)
    }

    private func stat(_ value: String, _ label: String) -> some View {
        VStack(spacing: 3) {
            Text(value)
                .font(theme.uiFont(17, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            Text(label)
                .font(theme.uiFont(12))
                .foregroundStyle(theme.palette.inkSoft)
        }
        .padding(.horizontal, 6)
        .frame(minWidth: 0, maxWidth: .infinity)
    }

    private var streak: some View {
        HStack(spacing: 8) {
            Image(systemName: "flame.fill")
                .font(.system(size: 20))
                .foregroundStyle(theme.palette.accent)
                .symbolEffect(.bounce, value: shownStreak)
            Text("\(shownStreak)")
                .font(theme.clockFont(20, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
                .contentTransition(.numericText(value: Double(shownStreak)))
            Text(shownStreak == 1 ? "day streak" : "day streak")
                .font(theme.uiFont(15, weight: .medium))
                .foregroundStyle(theme.palette.inkSoft)
        }
        .opacity(stage >= 4 ? 1 : 0)
    }

    private var trophies: some View {
        VStack(spacing: 8) {
            ForEach(Array(result.earned.prefix(3).enumerated()), id: \.element.id) { index, trophy in
                HStack(spacing: 12) {
                    Image(systemName: trophy.symbol)
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(theme.palette.accentInk)
                        .frame(width: 34, height: 34)
                        .background(Circle().fill(theme.palette.accent))
                    VStack(alignment: .leading, spacing: 1) {
                        Text(trophy.name)
                            .font(theme.uiFont(15, weight: .semibold))
                            .foregroundStyle(theme.palette.ink)
                        Text(trophy.detail)
                            .font(theme.uiFont(12))
                            .foregroundStyle(theme.palette.inkSoft)
                    }
                    Spacer()
                }
                .opacity(stage >= 5 + index ? 1 : 0)
                .offset(y: stage >= 5 + index ? 0 : 10)
            }
        }
    }

    private var buttons: some View {
        HStack(spacing: 10) {
            ShareLink(item: shareText) {
                Image(systemName: "square.and.arrow.up")
                    .font(.system(size: 17, weight: .semibold))
                    .frame(width: 52, height: 52)
                    .background(Circle().fill(theme.palette.surfaceHigh))
                    .foregroundStyle(theme.palette.ink)
            }
            .buttonStyle(.press)
            .accessibilityLabel("Share")
            Button(action: onDone) {
                Text("Done")
                    .font(theme.uiFont(17, weight: .semibold))
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .background(Capsule().fill(theme.palette.surfaceHigh))
                    .foregroundStyle(theme.palette.ink)
            }
            .buttonStyle(.press)
            // From a keyboard: Return goes on, Escape is done.
            .keyboardShortcut(hasNext ? .cancelAction : .defaultAction)
            if hasNext {
                Button(action: onNext) {
                    Text(nextTitle)
                        .font(theme.uiFont(17, weight: .semibold))
                        .frame(maxWidth: .infinity, minHeight: 52)
                        .background(Capsule().fill(theme.palette.accent))
                        .foregroundStyle(theme.palette.accentInk)
                }
                .buttonStyle(.press)
                .keyboardShortcut(.defaultAction)
            }
        }
        .opacity(stage >= 2 ? 1 : 0)
    }

    private var hasNext: Bool {
        guard let day = game.kind.day else { return true }
        return store.dailiesSolved(on: day).count < 3
    }

    private var nextTitle: String { game.kind.isDaily ? "Next daily" : "New puzzle" }

    private var shareText: String {
        var lines = ["Quod · Sudoku", kicker, "⏱ \(Clock.format(result.record.seconds))"]
        var extras: [String] = []
        if result.record.mistakes == 0 { extras.append("no mistakes") }
        if result.record.hints == 0 { extras.append("no hints") }
        if !extras.isEmpty { lines[2] += " · " + extras.joined(separator: ", ") }
        if result.record.kind.isDaily && result.streak > 1 { lines.append("🔥 \(result.streak) day streak") }
        return lines.joined(separator: "\n")
    }

    // MARK: Sequence

    private func play() async {
        hardest = Grader.grade(game.givens).hardest
        shownStreak = result.streakGrew ? max(0, result.streak - 1) : result.streak
        let beat: Duration = reduceMotion ? .milliseconds(30) : .milliseconds(170)
        withAnimation(.spring(response: 0.5, dampingFraction: 0.82)) { stage = 1 }
        try? await Task.sleep(for: beat * 2)
        withAnimation(.spring(response: 0.4, dampingFraction: 0.86)) { stage = 2 }
        Haptics.shared.play(.place)
        try? await Task.sleep(for: beat * 2)
        withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) { stage = 3 }
        if result.isNewBest { Haptics.shared.play(.unitComplete) }
        try? await Task.sleep(for: beat * 2)
        withAnimation(.easeOut(duration: 0.3)) { stage = 4 }
        if result.streakGrew {
            try? await Task.sleep(for: beat)
            withAnimation(.spring(response: 0.36, dampingFraction: 0.85)) { shownStreak = result.streak }
            Haptics.shared.play(.digitComplete)
        }
        if !result.stickers.isEmpty {
            try? await Task.sleep(for: beat * 2)
            stickersShown = true
            for _ in result.stickers.prefix(4) {
                Haptics.shared.play(.tick)
                try? await Task.sleep(for: .milliseconds(120))
            }
        }
        for index in result.earned.prefix(3).indices {
            try? await Task.sleep(for: beat * 2)
            withAnimation(.spring(response: 0.36, dampingFraction: 0.86)) { stage = 5 + index }
            Haptics.shared.play(.tick)
        }
    }
}
#endif

#if os(iOS)
import QuodCore
import SudokuEngine
import SwiftUI

/// Streaks, personal bests and trophies.
struct StatsView: View {
    @Environment(\.theme) private var theme
    @State private var selectedTrophy: Trophy?
    private let store: SudokuStore = .shared

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 28) {
                    ThemedTitle("Progress", size: 40)
                        .padding(.top, 4)
                    streakCard
                    bests
                    trophies
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 32)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
            .scrollIndicators(.hidden)
            .background(ThemedBackground())
        }
    }

    // MARK: Streak

    private var streakCard: some View {
        let today = store.currentDay
        let days = store.streakDays
        return VStack(alignment: .leading, spacing: 18) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Image(systemName: "flame.fill")
                    .font(.system(size: 30))
                    .foregroundStyle(store.currentStreak > 0 ? theme.palette.accent : theme.palette.inkFaint)
                Text("\(store.currentStreak)")
                    .font(theme.clockFont(48, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                Text("day streak")
                    .font(theme.uiFont(17, weight: .medium))
                    .foregroundStyle(theme.palette.inkSoft)
                Spacer()
                VStack(alignment: .trailing, spacing: 2) {
                    Text("\(store.longestStreak)")
                        .font(theme.clockFont(20, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                    Text("Longest")
                        .font(theme.uiFont(12))
                        .foregroundStyle(theme.palette.inkSoft)
                }
            }
            // The last two weeks, oldest first.
            HStack(spacing: 5) {
                ForEach((0..<14).reversed(), id: \.self) { back in
                    let day = today.adding(days: -back)
                    let done = days.contains(day)
                    VStack(spacing: 5) {
                        RoundedRectangle(cornerRadius: theme.isPixel ? 0 : 4, style: .continuous)
                            .fill(done ? theme.palette.accent : theme.palette.hairline.opacity(0.7))
                            .frame(height: 26)
                            .overlay {
                                if day == today && !done {
                                    RoundedRectangle(cornerRadius: theme.isPixel ? 0 : 4, style: .continuous)
                                        .strokeBorder(theme.palette.accent, style: StrokeStyle(lineWidth: 1.5, dash: [3, 2]))
                                }
                            }
                        Text(day.date().formatted(.dateTime.weekday(.narrow)))
                            .font(theme.uiFont(10, weight: .medium))
                            .foregroundStyle(day == today ? theme.palette.ink : theme.palette.inkFaint)
                    }
                    .frame(maxWidth: .infinity)
                }
            }
            Text("Solve any daily on its own day to keep the flame lit.")
                .font(theme.uiFont(12))
                .foregroundStyle(theme.palette.inkFaint)
        }
        .card()
    }

    // MARK: Bests

    private var bests: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionLabel("Personal bests")
            HStack(spacing: 10) {
                ForEach(Difficulty.allCases) { difficulty in
                    VStack(alignment: .leading, spacing: 10) {
                        HStack(spacing: 6) {
                            DifficultyDots(difficulty: difficulty)
                            Text(difficulty.title)
                                .font(theme.uiFont(14, weight: .semibold))
                                .foregroundStyle(theme.palette.ink)
                        }
                        Text(store.best(difficulty).map(Clock.format) ?? "—")
                            .font(theme.clockFont(26, weight: .semibold))
                            .foregroundStyle(theme.palette.ink)
                            .lineLimit(1)
                            .minimumScaleFactor(0.6)
                        VStack(alignment: .leading, spacing: 3) {
                            row("Average", store.average(difficulty).map(Clock.format) ?? "—")
                            row("Solved", "\(store.solvedCount(difficulty))")
                        }
                    }
                    .card(padding: 14)
                }
            }
            Text("Solves with hints don’t set a best.")
                .font(theme.uiFont(12))
                .foregroundStyle(theme.palette.inkFaint)
                .padding(.leading, 4)
        }
    }

    private func row(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label).font(theme.uiFont(12)).foregroundStyle(theme.palette.inkSoft)
            Spacer(minLength: 4)
            Text(value).font(theme.clockFont(12, weight: .medium)).foregroundStyle(theme.palette.ink)
        }
    }

    // MARK: Trophies

    private var trophies: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                SectionLabel("Trophies")
                Spacer()
                Text("\(store.trophies.count) of \(Trophies.all.count)")
                    .font(theme.clockFont(13, weight: .medium))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
                ForEach(Trophies.all) { trophy in
                    TrophyTile(trophy: trophy, earned: store.trophies[trophy.id]) {
                        Haptics.shared.play(.tick)
                        selectedTrophy = trophy
                    }
                }
            }
        }
        .sheet(item: $selectedTrophy) { trophy in
            TrophyDetail(trophy: trophy, earned: store.trophies[trophy.id])
                .presentationDetents([.height(300)])
                .presentationCornerRadius(theme.isPixel ? 4 : 28)
        }
    }
}

private struct TrophyTile: View {
    @Environment(\.theme) private var theme
    let trophy: Trophy
    let earned: Date?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 10) {
                Medallion(symbol: trophy.symbol, earned: earned != nil, size: 52)
                Text(trophy.name)
                    .font(theme.uiFont(12, weight: .semibold))
                    .foregroundStyle(earned != nil ? theme.palette.ink : theme.palette.inkFaint)
                    .multilineTextAlignment(.center)
                    .lineLimit(2, reservesSpace: true)
            }
            .padding(.vertical, 14)
            .padding(.horizontal, 6)
            .frame(maxWidth: .infinity)
            .background(RoundedRectangle(cornerRadius: theme.isPixel ? 3 : 18, style: .continuous).fill(theme.palette.surface))
            .overlay(RoundedRectangle(cornerRadius: theme.isPixel ? 3 : 18, style: .continuous)
                .strokeBorder(theme.palette.hairline, lineWidth: theme.isPixel ? 2 : 0.5))
        }
        .buttonStyle(.press(scale: 0.95, haptic: nil))
        .accessibilityLabel("\(trophy.name), \(earned == nil ? "locked" : "earned")")
    }
}

/// A struck coin: accent rim and face when earned, a quiet outline when not.
struct Medallion: View {
    @Environment(\.theme) private var theme
    let symbol: String
    let earned: Bool
    let size: CGFloat

    var body: some View {
        ZStack {
            if theme.isPixel {
                Rectangle().fill(earned ? theme.palette.accent : theme.palette.background)
                Rectangle().strokeBorder(earned ? theme.palette.accentInk.opacity(0.3) : theme.palette.hairline, lineWidth: 3)
            } else {
                Circle().fill(earned
                    ? AnyShapeStyle(LinearGradient(colors: [theme.palette.accent.mix(with: .white, by: 0.25), theme.palette.accent],
                                                   startPoint: .topLeading, endPoint: .bottomTrailing))
                    : AnyShapeStyle(theme.palette.background))
                Circle().strokeBorder(earned ? Color.white.opacity(0.35) : theme.palette.hairline, lineWidth: earned ? 2 : 1)
                    .padding(earned ? 3 : 0)
            }
            Image(systemName: earned ? symbol : "lock.fill")
                .font(.system(size: size * (earned ? 0.38 : 0.28), weight: .semibold))
                .foregroundStyle(earned ? theme.palette.accentInk : theme.palette.inkFaint)
        }
        .frame(width: size, height: size)
        .shadow(color: earned ? theme.palette.accent.opacity(0.35) : .clear, radius: 8, y: 3)
    }
}

private struct TrophyDetail: View {
    @Environment(\.theme) private var theme
    let trophy: Trophy
    let earned: Date?

    var body: some View {
        VStack(spacing: 14) {
            Medallion(symbol: trophy.symbol, earned: earned != nil, size: 84)
                .padding(.top, 8)
            Text(trophy.name)
                .font(theme.uiFont(22, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
            Text(trophy.detail)
                .font(theme.uiFont(15))
                .foregroundStyle(theme.palette.inkSoft)
            if let earned {
                Text("Earned \(earned.formatted(date: .abbreviated, time: .omitted))")
                    .font(theme.uiFont(13, weight: .medium))
                    .foregroundStyle(theme.palette.accent)
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(ThemedBackground())
    }
}
#endif

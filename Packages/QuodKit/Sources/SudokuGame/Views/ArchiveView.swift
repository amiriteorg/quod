#if os(iOS)
import QuodCore
import SudokuEngine
import SwiftUI

/// Time travel: every earlier daily, by month.
struct ArchiveView: View {
    @Environment(\.theme) private var theme
    @State private var router = SudokuRouter()
    @State private var month = Month(SudokuStore.shared.currentDay)
    @State private var chosen: Day?
    /// Picked in the day sheet; opened once the sheet has gone, since a cover cannot present while
    /// a sheet is still animating away.
    @State private var pending: (day: Day, difficulty: Difficulty)?
    @State private var direction = 1
    @Namespace private var zoom
    private let store: SudokuStore = .shared

    static let start = Day(year: 2024, month: 1, day: 1)

    var body: some View {
        let today = store.currentDay
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    ThemedTitle("Archive", size: 40)
                        .padding(.top, 4)
                    calendar(today)
                    summary
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 32)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
            }
            .scrollIndicators(.hidden)
            .background(ThemedBackground())
            .fullScreenCover(item: $router.presented) { route in
                PlayCover(route: route, zoom: zoom, sourceID: router.sourceID)
                    .environment(router)
            }
            .sheet(item: $chosen, onDismiss: {
                guard let pending else { return }
                self.pending = nil
                router.open(from: "day-\(pending.day.key)") { await store.daily(pending.day, pending.difficulty) }
            }) { day in
                DaySheet(day: day, store: store) { difficulty in
                    pending = (day, difficulty)
                    chosen = nil
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .sheetCloseButton()
                .presentationDetents([.height(340)])
                .presentationCornerRadius(theme.isPixel ? 4 : 28)
            }
            .overlay { if router.isLoading { LoadingVeil() } }
        }
        .environment(router)
        // Open past midnight into a new month: if the calendar was on the current month, follow it.
        .onChange(of: store.currentDay) { old, new in
            if month == Month(old) { month = Month(new) }
        }
    }

    private func calendar(_ today: Day) -> some View {
        let first = Month(Self.start)
        let last = Month(today)
        return VStack(spacing: 14) {
            HStack {
                Text(month.title)
                    .font(theme.uiFont(20, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                    .contentTransition(.numericText())
                Spacer()
                monthButton("chevron.left", label: "Previous month", enabled: month > first) { step(-1) }
                monthButton("chevron.right", label: "Next month", enabled: month < last) { step(1) }
            }
            HStack(spacing: 0) {
                ForEach(Array(Month.weekdaySymbols().enumerated()), id: \.offset) { _, symbol in
                    Text(symbol)
                        .font(theme.uiFont(12, weight: .semibold))
                        .foregroundStyle(theme.palette.inkFaint)
                        .frame(maxWidth: .infinity)
                }
            }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: 7), spacing: 6) {
                ForEach(Array(month.weeks().flatMap { $0 }.enumerated()), id: \.offset) { _, day in
                    if let day {
                        DayCell(day: day, today: today,
                                solved: store.dailiesSolved(on: day),
                                started: store.dailiesStarted(on: day),
                                enabled: day <= today && day >= Self.start) {
                            Haptics.shared.play(.tick)
                            chosen = day
                        }
                        .zoomSource("day-\(day.key)", in: zoom)
                    } else {
                        Color.clear.frame(height: 52)
                    }
                }
            }
            .id(month)
            .transition(.asymmetric(
                insertion: .move(edge: direction > 0 ? .trailing : .leading).combined(with: .opacity),
                removal: .move(edge: direction > 0 ? .leading : .trailing).combined(with: .opacity)))
        }
        .card()
        .clipped()
        .gesture(DragGesture(minimumDistance: 30).onEnded { value in
            if value.translation.width < -40, month < last { step(1) }
            if value.translation.width > 40, month > first { step(-1) }
        })
    }

    private func step(_ delta: Int) {
        direction = delta
        Haptics.shared.play(.tick)
        withAnimation(.spring(response: 0.38, dampingFraction: 0.88)) { month = month.adding(months: delta) }
    }

    private func monthButton(_ symbol: String, label: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 15, weight: .semibold))
                .frame(width: 36, height: 36)
                .background(Circle().fill(theme.palette.background.opacity(0.7)))
                .foregroundStyle(enabled ? theme.palette.ink : theme.palette.inkFaint)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.press(haptic: nil))
        .disabled(!enabled)
        .accessibilityLabel(label)
    }

    private var summary: some View {
        let days = month.weeks().flatMap { $0 }.compactMap { $0 }.filter { $0 <= store.currentDay && $0 >= Self.start }
        let complete = days.filter { store.dailiesSolved(on: $0).count == 3 }.count
        let any = days.filter { !store.dailiesSolved(on: $0).isEmpty }.count
        return HStack(spacing: 0) {
            summaryStat("\(any)", "days played")
            summaryStat("\(complete)", "full sets")
            summaryStat("\(store.longestStreak)", "best ever streak")
        }
        .card(padding: 14)
    }

    private func summaryStat(_ value: String, _ label: String) -> some View {
        VStack(spacing: 2) {
            Text(value).font(theme.clockFont(22, weight: .semibold)).foregroundStyle(theme.palette.ink)
            Text(label).font(theme.uiFont(12)).foregroundStyle(theme.palette.inkSoft)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
        .frame(maxWidth: .infinity)
    }
}

private struct DayCell: View {
    @Environment(\.theme) private var theme
    let day: Day
    let today: Day
    let solved: Set<Difficulty>
    let started: Set<Difficulty>
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 5) {
                Text("\(day.day)")
                    .font(theme.clockFont(15, weight: day == today ? .semibold : .regular))
                    .foregroundStyle(solved.count == 3 ? theme.palette.accentInk : enabled ? theme.palette.ink : theme.palette.inkFaint)
                HStack(spacing: 2.5) {
                    ForEach(Difficulty.allCases) { difficulty in
                        Circle()
                            .fill(dotColor(difficulty))
                            .frame(width: 4.5, height: 4.5)
                    }
                }
                .opacity(enabled ? 1 : 0)
            }
            .frame(maxWidth: .infinity)
            .frame(height: 52)
            .background {
                let shape = RoundedRectangle(cornerRadius: theme.isPixel ? 1 : 10, style: .continuous)
                if solved.count == 3 {
                    shape.fill(theme.palette.accent)
                } else if day == today {
                    shape.strokeBorder(theme.palette.accent, lineWidth: 1.5)
                } else if !solved.isEmpty {
                    shape.fill(theme.palette.accent.opacity(0.14))
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.press(scale: 0.9, haptic: nil))
        .disabled(!enabled)
        .accessibilityLabel("\(day.longTitle), \(solved.count) of 3 solved")
    }

    private func dotColor(_ difficulty: Difficulty) -> Color {
        if solved.count == 3 { return theme.palette.accentInk.opacity(0.85) }
        if solved.contains(difficulty) { return theme.palette.accent }
        if started.contains(difficulty) { return theme.palette.accent.opacity(0.4) }
        return theme.palette.hairline
    }
}

/// The three dailies of one day.
private struct DaySheet: View {
    @Environment(\.theme) private var theme
    let day: Day
    let store: SudokuStore
    let play: (Difficulty) -> Void
    @State private var reviewing: SolveRecord?

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            VStack(alignment: .leading, spacing: 4) {
                Text(day.longTitle)
                    .font(theme.uiFont(22, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                Text(day == store.currentDay ? "Today’s dailies" : "Archive solves don’t extend your streak")
                    .font(theme.uiFont(13))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            VStack(spacing: 8) {
                ForEach(Difficulty.allCases) { difficulty in
                    let status = store.status(.daily(day), difficulty)
                    Button {
                        if let record = store.record(.daily(day), difficulty) { reviewing = record } else { play(difficulty) }
                    } label: {
                        HStack(spacing: 14) {
                            DifficultyDots(difficulty: difficulty)
                            Text(difficulty.title)
                                .font(theme.uiFont(17, weight: .semibold))
                                .foregroundStyle(theme.palette.ink)
                            Spacer()
                            switch status {
                            case let .solved(seconds):
                                HStack(spacing: 8) {
                                    Label(Clock.format(seconds), systemImage: "checkmark.circle.fill")
                                        .font(theme.clockFont(15, weight: .semibold))
                                        .foregroundStyle(theme.palette.accent)
                                    Image(systemName: "chevron.right")
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundStyle(theme.palette.inkFaint)
                                }
                            case let .playing(progress, elapsed):
                                HStack(spacing: 8) {
                                    Text(Clock.format(elapsed)).font(theme.clockFont(15)).foregroundStyle(theme.palette.inkSoft)
                                    ProgressRing(progress: progress, lineWidth: 2.5).frame(width: 18, height: 18)
                                }
                            case .fresh:
                                Text("Play").font(theme.uiFont(15, weight: .semibold)).foregroundStyle(theme.palette.accent)
                            }
                        }
                        .padding(.horizontal, 16)
                        .frame(height: 56)
                        .background(RoundedRectangle(cornerRadius: theme.isPixel ? 2 : 14, style: .continuous).fill(theme.palette.surface))
                    }
                    .buttonStyle(.press(scale: 0.97))
                }
            }
        }
        .padding(24)
        .frame(maxHeight: .infinity, alignment: .top)
        .background(ThemedBackground())
        .sheet(item: $reviewing) { ReviewView(record: $0, store: store) }
    }
}
#endif

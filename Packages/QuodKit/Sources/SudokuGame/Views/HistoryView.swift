#if os(iOS)
import Charts
import QuodCore
import SudokuEngine
import SwiftUI

/// Pushes the History screen from Me → Personal bests.
struct HistoryRoute: Hashable {}

/// Every finished puzzle of a level: the numbers, a small trend, then the list.
struct HistoryView: View {
    @Environment(\.theme) private var theme
    let store: SudokuStore

    @State private var level: Difficulty = .easy
    @State private var source: HistorySource = .all
    @State private var reviewing: SolveRecord?

    var body: some View {
        let solves = SolveHistory.solves(store.records, level: level, source: source)
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                DifficultyPicker(selected: $level) { _ in .fresh }

                Picker("Puzzles", selection: $source) {
                    ForEach(HistorySource.allCases) { Text($0.name).tag($0) }
                }
                .pickerStyle(.segmented)
                .onChange(of: source) { Haptics.shared.play(.toggle) }

                if solves.isEmpty {
                    empty
                } else {
                    numbers(solves)
                    trend
                    list(solves)
                }
            }
            .padding(20)
            .frame(maxWidth: 640)
            .frame(maxWidth: .infinity)
        }
        .scrollIndicators(.hidden)
        .background(ThemedBackground())
        .navigationTitle("History")
        .sheet(item: $reviewing) { ReviewView(record: $0, store: store) }
        .navigationBarTitleDisplayMode(.inline)
        .animation(.easeOut(duration: 0.2), value: level)
        .animation(.easeOut(duration: 0.2), value: source)
    }

    // MARK: Numbers

    private func numbers(_ solves: [SolveRecord]) -> some View {
        HStack(spacing: 10) {
            tile("Best", SolveHistory.best(store.records, level: level, source: source).map(Clock.format) ?? "—")
            tile("Average", SolveHistory.average(store.records, level: level, source: source).map(Clock.format) ?? "—")
            tile("Solved", "\(solves.count)")
        }
    }

    private func tile(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label.uppercased())
                .font(theme.uiFont(10, weight: .semibold))
                .tracking(1)
                .foregroundStyle(theme.palette.inkSoft)
            Text(value)
                .font(theme.clockFont(22, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
        }
        .card(padding: 14)
        .accessibilityElement(children: .combine)
    }

    // MARK: Trend

    @ViewBuilder
    private var trend: some View {
        let points = SolveHistory.trend(store.records, level: level, source: source)
        if points.count >= 2 {
            let average = SolveHistory.average(store.records, level: level, source: source)
            VStack(alignment: .leading, spacing: 12) {
                SectionLabel("Last \(points.count) solves")
                Chart {
                    if let average {
                        RuleMark(y: .value("Average", average))
                            .foregroundStyle(theme.palette.inkFaint)
                            .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 3]))
                    }
                    ForEach(points.filter { !$0.assisted }) { point in
                        LineMark(x: .value("Solve", Double(point.ordinal)), y: .value("Time", point.seconds))
                            .foregroundStyle(theme.palette.accent)
                            .interpolationMethod(.monotone)
                            .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round))
                    }
                    ForEach(points) { point in
                        PointMark(x: .value("Solve", Double(point.ordinal)), y: .value("Time", point.seconds))
                            .symbol {
                                if point.assisted {
                                    Circle().strokeBorder(theme.palette.inkSoft, lineWidth: 1.5).frame(width: 8, height: 8)
                                } else {
                                    Circle().fill(theme.palette.accent).frame(width: 7, height: 7)
                                }
                            }
                    }
                }
                .chartXAxis(.hidden)
                .chartXScale(domain: 0.5...(Double(points.count) + 0.5))
                .chartYScale(domain: .automatic(includesZero: false))
                .chartYAxis {
                    AxisMarks(position: .leading, values: .automatic(desiredCount: 3)) { value in
                        AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5))
                            .foregroundStyle(theme.palette.hairline)
                        AxisValueLabel {
                            if let seconds = value.as(Double.self) {
                                Text(Clock.format(seconds))
                                    .font(theme.clockFont(10, weight: .medium))
                                    .foregroundStyle(theme.palette.inkFaint)
                            }
                        }
                    }
                }
                .frame(height: 150)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(trendSummary(points, average: average))

                Text("Oldest on the left. Hollow points used hints and sit out the average, the dashed line.")
                    .font(theme.uiFont(12))
                    .foregroundStyle(theme.palette.inkFaint)
            }
            .card(padding: 16)
        }
    }

    private func trendSummary(_ points: [SolveHistory.TrendPoint], average: TimeInterval?) -> String {
        guard let first = points.first, let last = points.last else { return "No solves" }
        var text = "\(points.count) solves, from \(Clock.spoken(first.seconds)) to \(Clock.spoken(last.seconds))"
        if let average { text += ". Unassisted average \(Clock.spoken(average))" }
        return text
    }

    // MARK: List

    private func list(_ solves: [SolveRecord]) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionLabel("Solves")
                .padding(.leading, 4)
            LazyVStack(spacing: 0) {
                ForEach(solves, id: \.id) { record in
                    Button { reviewing = record } label: { HistoryRow(record: record) }
                        .buttonStyle(.press(scale: 0.99))
                    if record.id != solves.last?.id {
                        Rectangle().fill(theme.palette.hairline).frame(height: 0.5).padding(.leading, 16)
                    }
                }
            }
            .card(padding: 4)
        }
    }

    private var empty: some View {
        VStack(spacing: 10) {
            Image(systemName: "clock.arrow.circlepath")
                .font(theme.uiFont(28, weight: .regular))
                .foregroundStyle(theme.palette.inkFaint)
            Text(source == .all ? "No \(level.title) solves yet." : "No \(source.name.lowercased()) \(level.title) solves yet.")
                .font(theme.uiFont(15, weight: .semibold))
                .foregroundStyle(theme.palette.ink)
            Text("Each finished puzzle lands here with its time, mistakes and hints.")
                .font(theme.uiFont(13))
                .foregroundStyle(theme.palette.inkSoft)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity, minHeight: 180)
        .card(padding: 20)
    }
}

/// One finished puzzle: what it was and when, then the time and how it went.
private struct HistoryRow: View {
    @Environment(\.theme) private var theme
    let record: SolveRecord

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Image(systemName: record.kind.isDaily ? "sun.horizon" : "square.grid.3x3")
                        .font(theme.uiFont(12, weight: .semibold))
                        .foregroundStyle(record.kind.isDaily ? theme.palette.accent : theme.palette.inkSoft)
                        .accessibilityHidden(true)
                    Text(title)
                        .font(theme.uiFont(15, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                        .lineLimit(1)
                }
                Text(record.finishedAt.formatted(date: .abbreviated, time: .shortened))
                    .font(theme.uiFont(12))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            Spacer(minLength: 8)
            VStack(alignment: .trailing, spacing: 3) {
                Text(Clock.format(record.seconds))
                    .font(theme.clockFont(16, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                Text(detail)
                    .font(theme.uiFont(11, weight: .medium))
                    .foregroundStyle(record.hints > 0 ? theme.palette.inkSoft : theme.palette.inkFaint)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 11)
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(title), \(record.finishedAt.formatted(date: .long, time: .shortened)), \(Clock.spoken(record.seconds)), \(detail)")
    }

    private var title: String {
        switch record.kind {
        case let .daily(day): "Daily · \(day.shortTitle)"
        case let .practice(n): "Practice #\(n)"
        }
    }

    private var detail: String {
        var parts: [String] = []
        if record.mistakes > 0 { parts.append("\(record.mistakes) \(record.mistakes == 1 ? "mistake" : "mistakes")") }
        if record.hints > 0 { parts.append("\(record.hints) \(record.hints == 1 ? "hint" : "hints")") }
        return parts.isEmpty ? "clean" : parts.joined(separator: " · ")
    }
}
#endif

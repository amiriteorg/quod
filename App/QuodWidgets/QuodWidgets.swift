import QuodCore
import SwiftUI
import WidgetKit

// MARK: - Timeline

struct QuodEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot
    let isEveningNudge: Bool
    let isFreshDay: Bool

    /// Effective streak accounting for midnight rollover before the app is opened again.
    var effectiveStreak: Int {
        if isFreshDay {
            return snapshot.doneToday ? snapshot.currentStreak : 0
        }
        return snapshot.currentStreak
    }

    var effectiveDoneToday: Bool {
        isFreshDay ? false : snapshot.doneToday
    }

    var effectiveDailies: [WidgetSnapshot.DailyItem] {
        guard isFreshDay else { return snapshot.dailies }
        return [
            .init(id: "easy", title: "Easy", state: .fresh),
            .init(id: "medium", title: "Medium", state: .fresh),
            .init(id: "hard", title: "Hard", state: .fresh),
        ]
    }

    var effectiveSolvedToday: Int {
        effectiveDailies.filter { $0.state == .solved }.count
    }

    var effectiveWeekDone: [Bool] {
        guard isFreshDay else { return snapshot.weekDone }
        let shifted = Array(snapshot.weekDone.dropFirst()) + [false]
        return shifted.count == 7 ? shifted : Array(repeating: false, count: 7)
    }

    var nextDailyID: String {
        effectiveDailies.first(where: { $0.state == .playing })?.id
            ?? effectiveDailies.first(where: { $0.state == .fresh })?.id
            ?? "easy"
    }

    var tapURL: URL {
        if !effectiveDoneToday || effectiveSolvedToday < 3 {
            return URL(string: "quod://daily/\(nextDailyID)")!
        }
        return URL(string: "quod://streak")!
    }
}

struct QuodProvider: TimelineProvider {
    func placeholder(in context: Context) -> QuodEntry {
        QuodEntry(date: Date(), snapshot: .placeholder, isEveningNudge: false, isFreshDay: false)
    }

    func getSnapshot(in context: Context, completion: @escaping (QuodEntry) -> Void) {
        let snap = WidgetSnapshot.load() ?? .placeholder
        let today = Day.today()
        completion(QuodEntry(date: Date(), snapshot: snap, isEveningNudge: false, isFreshDay: snap.dayKey != today.key))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<QuodEntry>) -> Void) {
        let now = Date()
        let cal = Calendar.current
        let today = Day(now)
        let snap = WidgetSnapshot.load() ?? WidgetSnapshot(
            dayKey: today.key,
            currentStreak: 0,
            longestStreak: 0,
            doneToday: false,
            weekDone: Array(repeating: false, count: 7),
            dailies: [
                .init(id: "easy", title: "Easy", state: .fresh),
                .init(id: "medium", title: "Medium", state: .fresh),
                .init(id: "hard", title: "Hard", state: .fresh),
            ],
            totalSolved: 0,
            tint: .tangerine,
            style: .clean
        )
        let isFresh = snap.dayKey != today.key
        let hour = cal.component(.hour, from: now)
        var entries: [QuodEntry] = [
            QuodEntry(date: now, snapshot: snap, isEveningNudge: !snap.doneToday && hour >= 18, isFreshDay: isFresh),
        ]

        // Smart 6 PM nudge when today's streak isn't safe yet.
        if !snap.doneToday && !isFresh && hour < 18,
           let evening = cal.date(bySettingHour: 18, minute: 0, second: 0, of: now),
           evening > now {
            entries.append(QuodEntry(date: evening, snapshot: snap, isEveningNudge: true, isFreshDay: false))
        }

        // Midnight rollover entry so the widget automatically flips to the new day.
        let tomorrow = cal.startOfDay(for: cal.date(byAdding: .day, value: 1, to: now) ?? now.addingTimeInterval(86_400))
        entries.append(QuodEntry(date: tomorrow, snapshot: snap, isEveningNudge: false, isFreshDay: true))

        completion(Timeline(entries: entries, policy: .atEnd))
    }
}

// MARK: - Widgets

struct StreakWidget: Widget {
    let kind = "QuodStreakWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: QuodProvider()) { entry in
            StreakWidgetView(entry: entry)
        }
        .configurationDisplayName("Quod Streak")
        .description("Track your daily streak and keep the flame lit.")
        .supportedFamilies([.systemSmall, .accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}

struct DailySmartWidget: Widget {
    let kind = "QuodDailyWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: QuodProvider()) { entry in
            DailySmartWidgetView(entry: entry)
        }
        .configurationDisplayName("Daily Puzzles & Streak")
        .description("Today’s Easy, Medium and Hard Sudoku alongside your streak.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

@main
struct QuodWidgetBundle: WidgetBundle {
    var body: some Widget {
        StreakWidget()
        DailySmartWidget()
    }
}

// MARK: - Streak Views

private struct StreakWidgetView: View {
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var scheme
    let entry: QuodEntry

    private var theme: Theme {
        Theme(style: entry.snapshot.style, tone: scheme == .dark ? .dark : .light, tint: entry.snapshot.tint)
    }

    var body: some View {
        Group {
            switch family {
            case .accessoryCircular:
                circularAccessory
            case .accessoryRectangular:
                rectangularAccessory
            case .accessoryInline:
                inlineAccessory
            default:
                smallHome
            }
        }
        .widgetURL(entry.tapURL)
    }

    private var smallHome: some View {
        let streak = entry.effectiveStreak
        let done = entry.effectiveDoneToday
        let accent = theme.palette.accent
        return VStack(alignment: .leading, spacing: 0) {
            HStack {
                VoxelQ(size: 16, onDark: scheme == .dark, tint: entry.snapshot.tint)
                Spacer()
                HStack(spacing: 4) {
                    Image(systemName: done ? "checkmark.circle.fill" : (entry.isEveningNudge ? "exclamationmark.circle.fill" : "clock"))
                        .font(.system(size: 10, weight: .bold))
                    Text(done ? "Safe" : (entry.isEveningNudge ? "Tonight" : "Today"))
                        .font(.system(size: 10, weight: .bold))
                }
                .foregroundStyle(done ? accent : (entry.isEveningNudge ? theme.palette.accentInk : theme.palette.inkSoft))
                .padding(.horizontal, 7)
                .padding(.vertical, 3)
                .background(Capsule().fill(done ? accent.opacity(0.14) : (entry.isEveningNudge ? accent : theme.palette.surfaceHigh)))
            }

            Spacer(minLength: 6)

            HStack(alignment: .firstTextBaseline, spacing: 5) {
                Image(systemName: done ? "flame.fill" : "flame")
                    .font(.system(size: 24, weight: .semibold))
                    .foregroundStyle(streak > 0 || done ? accent : theme.palette.inkFaint)
                Text("\(streak)")
                    .font(.system(size: 40, weight: .bold, design: .rounded).monospacedDigit())
                    .foregroundStyle(theme.palette.ink)
                    .minimumScaleFactor(0.6)
            }
            Text(streak == 1 ? "day streak" : "day streak")
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(theme.palette.inkSoft)

            Spacer(minLength: 8)

            WeekPips(done: entry.effectiveWeekDone, accent: accent, track: theme.palette.hairline, todayLit: done)
        }
        .padding(14)
        .containerBackground(for: .widget) {
            LinearGradient(
                colors: [
                    accent.opacity(scheme == .dark ? (done ? 0.16 : 0.1) : (done ? 0.1 : 0.05)),
                    theme.palette.surface,
                ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        }
    }

    private var circularAccessory: some View {
        let progress = Double(entry.effectiveSolvedToday) / 3.0
        return Gauge(value: progress) {
            Image(systemName: entry.effectiveDoneToday ? "flame.fill" : "flame")
        } currentValueLabel: {
            Text("\(entry.effectiveStreak)")
                .font(.system(size: 16, weight: .bold, design: .rounded).monospacedDigit())
        }
        .gaugeStyle(.accessoryCircular)
        .containerBackground(.fill.tertiary, for: .widget)
    }

    private var rectangularAccessory: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 4) {
                Image(systemName: entry.effectiveDoneToday ? "flame.fill" : "flame")
                    .font(.system(size: 13, weight: .bold))
                Text("\(entry.effectiveStreak) day streak")
                    .font(.system(size: 14, weight: .bold))
            }
            Text(entry.effectiveDoneToday
                 ? "\(entry.effectiveSolvedToday) of 3 dailies solved"
                 : (entry.isEveningNudge ? "Solve a daily tonight to keep it" : "Daily Sudoku ready"))
                .font(.system(size: 12))
                .foregroundStyle(.secondary)
                .lineLimit(1)
            HStack(spacing: 4) {
                ForEach(Array(entry.effectiveWeekDone.enumerated()), id: \.offset) { idx, lit in
                    RoundedRectangle(cornerRadius: 2, style: .continuous)
                        .fill(lit ? Color.primary : Color.primary.opacity(idx == 6 ? 0.35 : 0.18))
                        .frame(height: 5)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .containerBackground(.fill.tertiary, for: .widget)
    }

    private var inlineAccessory: some View {
        let solved = entry.effectiveSolvedToday
        return Label {
            if entry.effectiveDoneToday {
                Text("\(entry.effectiveStreak)d streak · \(solved)/3 today")
            } else {
                Text("\(entry.effectiveStreak)d streak · Daily ready")
            }
        } icon: {
            Image(systemName: entry.effectiveDoneToday ? "flame.fill" : "flame")
        }
    }
}

// MARK: - Daily Smart Views

private struct DailySmartWidgetView: View {
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var scheme
    let entry: QuodEntry

    private var theme: Theme {
        Theme(style: entry.snapshot.style, tone: scheme == .dark ? .dark : .light, tint: entry.snapshot.tint)
    }

    var body: some View {
        Group {
            if family == .systemMedium {
                mediumHome
            } else {
                smallHome
            }
        }
        .widgetURL(entry.tapURL)
    }

    private var smallHome: some View {
        let accent = theme.palette.accent
        let solved = entry.effectiveSolvedToday
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                VoxelQ(size: 16, onDark: scheme == .dark, tint: entry.snapshot.tint)
                Text("Daily")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(theme.palette.ink)
                Spacer()
                HStack(spacing: 3) {
                    Image(systemName: entry.effectiveDoneToday ? "flame.fill" : "flame")
                        .font(.system(size: 11, weight: .bold))
                    Text("\(entry.effectiveStreak)")
                        .font(.system(size: 12, weight: .bold, design: .rounded).monospacedDigit())
                }
                .foregroundStyle(entry.effectiveDoneToday ? accent : theme.palette.inkSoft)
            }

            VStack(spacing: 6) {
                ForEach(entry.effectiveDailies) { item in
                    HStack(spacing: 6) {
                        statusIcon(item, accent: accent)
                        Text(item.title)
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(theme.palette.ink)
                        Spacer()
                        Text(trailingLabel(item))
                            .font(.system(size: 11, weight: .medium, design: .rounded).monospacedDigit())
                            .foregroundStyle(item.state == .solved ? accent : theme.palette.inkSoft)
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 5)
                    .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(theme.palette.background.opacity(0.7)))
                }
            }

            Spacer(minLength: 0)

            Text(solved == 3 ? "All 3 solved today" : "\(solved) of 3 solved")
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(solved == 3 ? accent : theme.palette.inkFaint)
        }
        .padding(14)
        .containerBackground(for: .widget) {
            theme.palette.surface
        }
    }

    private var mediumHome: some View {
        let accent = theme.palette.accent
        let done = entry.effectiveDoneToday
        let solved = entry.effectiveSolvedToday
        return HStack(spacing: 14) {
            // Left: Streak + 7-day bar
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 6) {
                    VoxelQ(size: 15, onDark: scheme == .dark, tint: entry.snapshot.tint)
                    Text(Day(entry.date).shortTitle.uppercased())
                        .font(.system(size: 10, weight: .bold))
                        .tracking(0.8)
                        .foregroundStyle(theme.palette.inkSoft)
                }

                Spacer(minLength: 6)

                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Image(systemName: done ? "flame.fill" : "flame")
                        .font(.system(size: 22, weight: .semibold))
                        .foregroundStyle(entry.effectiveStreak > 0 || done ? accent : theme.palette.inkFaint)
                    Text("\(entry.effectiveStreak)")
                        .font(.system(size: 36, weight: .bold, design: .rounded).monospacedDigit())
                        .foregroundStyle(theme.palette.ink)
                }
                Text(done
                     ? (solved == 3 ? "Full set today!" : "\(solved) of 3 solved")
                     : (entry.isEveningNudge ? "Keep your streak lit" : "Solve a daily today"))
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(entry.isEveningNudge && !done ? accent : theme.palette.inkSoft)
                    .lineLimit(1)

                Spacer(minLength: 8)

                WeekPips(done: entry.effectiveWeekDone, accent: accent, track: theme.palette.hairline, todayLit: done)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Rectangle()
                .fill(theme.palette.hairline)
                .frame(width: 0.5)
                .padding(.vertical, 4)

            // Right: Direct launch links for Easy, Medium, Hard
            VStack(spacing: 7) {
                ForEach(entry.effectiveDailies) { item in
                    Link(destination: URL(string: "quod://daily/\(item.id)")!) {
                        HStack(spacing: 8) {
                            statusIcon(item, accent: accent)
                            Text(item.title)
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(theme.palette.ink)
                            Spacer()
                            Text(trailingLabel(item))
                                .font(.system(size: 12, weight: .semibold, design: .rounded).monospacedDigit())
                                .foregroundStyle(item.state == .solved ? accent : (item.state == .playing ? theme.palette.ink : theme.palette.inkSoft))
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 8)
                        .background(RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(item.state == .solved ? accent.opacity(0.12) : theme.palette.background.opacity(0.75)))
                    }
                }
            }
            .frame(maxWidth: .infinity)
        }
        .padding(14)
        .containerBackground(for: .widget) {
            LinearGradient(
                colors: [
                    accent.opacity(scheme == .dark ? 0.12 : 0.07),
                    theme.palette.surface,
                ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        }
    }

    @ViewBuilder
    private func statusIcon(_ item: WidgetSnapshot.DailyItem, accent: Color) -> some View {
        switch item.state {
        case .solved:
            Image(systemName: "checkmark.circle.fill")
                .font(.system(size: 13, weight: .bold))
                .foregroundStyle(accent)
        case .playing:
            Image(systemName: "circle.lefthalf.filled")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(accent)
        case .fresh:
            Image(systemName: "play.circle")
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(theme.palette.inkFaint)
        }
    }

    private func trailingLabel(_ item: WidgetSnapshot.DailyItem) -> String {
        switch item.state {
        case .solved:
            return item.seconds.map { Clock.format(TimeInterval($0)) } ?? "Done"
        case .playing:
            return "\(Int((item.progress * 100).rounded()))%"
        case .fresh:
            return "Play"
        }
    }
}

private struct WeekPips: View {
    let done: [Bool]
    let accent: Color
    let track: Color
    let todayLit: Bool

    var body: some View {
        HStack(spacing: 4) {
            ForEach(Array(done.prefix(7).enumerated()), id: \.offset) { idx, lit in
                let isToday = idx == done.count - 1
                RoundedRectangle(cornerRadius: 3, style: .continuous)
                    .fill(lit ? accent : track.opacity(0.7))
                    .frame(height: 8)
                    .overlay {
                        if isToday && !todayLit {
                            RoundedRectangle(cornerRadius: 3, style: .continuous)
                                .strokeBorder(accent, lineWidth: 1.2)
                        }
                    }
            }
        }
    }
}

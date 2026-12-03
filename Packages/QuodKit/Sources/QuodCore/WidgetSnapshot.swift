import Foundation

/// Lightweight snapshot written to the shared App Group so Home & Lock Screen widgets stay current.
public struct WidgetSnapshot: Codable, Equatable, Sendable {
    public struct DailyItem: Codable, Equatable, Sendable, Identifiable {
        public enum State: String, Codable, Sendable { case fresh, playing, solved }
        public var id: String // easy, medium, hard
        public var title: String
        public var state: State
        public var seconds: Int?
        public var progress: Double

        public init(id: String, title: String, state: State, seconds: Int? = nil, progress: Double = 0) {
            self.id = id
            self.title = title
            self.state = state
            self.seconds = seconds
            self.progress = progress
        }
    }

    public static let appGroupID = "group.app.quod.games"
    private static let fileName = "widget-snapshot.json"

    public var dayKey: String
    public var currentStreak: Int
    public var longestStreak: Int
    public var doneToday: Bool
    /// Last 7 days (oldest first, ending with `dayKey`): true when any daily was solved on that day.
    public var weekDone: [Bool]
    public var dailies: [DailyItem]
    public var totalSolved: Int
    public var tint: Tint
    public var style: BoardStyle
    public var updatedAt: Date

    public init(
        dayKey: String,
        currentStreak: Int,
        longestStreak: Int,
        doneToday: Bool,
        weekDone: [Bool],
        dailies: [DailyItem],
        totalSolved: Int,
        tint: Tint,
        style: BoardStyle,
        updatedAt: Date = Date()
    ) {
        self.dayKey = dayKey
        self.currentStreak = currentStreak
        self.longestStreak = longestStreak
        self.doneToday = doneToday
        self.weekDone = weekDone
        self.dailies = dailies
        self.totalSolved = totalSolved
        self.tint = tint
        self.style = style
        self.updatedAt = updatedAt
    }

    public static var placeholder: WidgetSnapshot {
        WidgetSnapshot(
            dayKey: Day.today().key,
            currentStreak: 7,
            longestStreak: 14,
            doneToday: true,
            weekDone: [true, true, true, true, true, true, true],
            dailies: [
                .init(id: "easy", title: "Easy", state: .solved, seconds: 142, progress: 1),
                .init(id: "medium", title: "Medium", state: .playing, seconds: 215, progress: 0.55),
                .init(id: "hard", title: "Hard", state: .fresh, seconds: nil, progress: 0),
            ],
            totalSolved: 42,
            tint: .tangerine,
            style: .clean
        )
    }

    /// State projected onto a specific wall-clock `date`, accounting for single- and multi-day
    /// midnight rollovers before the app is opened again.
    public struct Resolved: Equatable, Sendable {
        public let day: Day
        public let daysElapsed: Int
        public let effectiveStreak: Int
        public let effectiveDoneToday: Bool
        public let effectiveWeekDone: [Bool]
        public let effectiveDailies: [DailyItem]
        public let isEveningNudge: Bool

        public var effectiveSolvedToday: Int {
            effectiveDailies.filter { $0.state == .solved }.count
        }

        public var nextDailyID: String {
            effectiveDailies.first(where: { $0.state == .playing })?.id
                ?? effectiveDailies.first(where: { $0.state == .fresh })?.id
                ?? "easy"
        }

        public var tapURL: URL {
            if !effectiveDoneToday || effectiveSolvedToday < 3 {
                return URL(string: "quod://daily/\(nextDailyID)")!
            }
            return URL(string: "quod://streak")!
        }
    }

    public func resolved(for date: Date, calendar: Calendar = .current) -> Resolved {
        let targetDay = Day(date, calendar: calendar)
        let hour = calendar.component(.hour, from: date)
        let snapDay = Day(dayKey) ?? targetDay
        let elapsed = max(0, snapDay.days(until: targetDay, calendar: calendar))

        if elapsed == 0 {
            return Resolved(
                day: targetDay,
                daysElapsed: 0,
                effectiveStreak: currentStreak,
                effectiveDoneToday: doneToday,
                effectiveWeekDone: normalizedWeek(weekDone),
                effectiveDailies: dailies,
                isEveningNudge: !doneToday && hour >= 18
            )
        }

        // One day later: streak survives if yesterday (snapshot day) was completed; 2+ days later: missed a full day.
        let streak = (elapsed == 1 && doneToday) ? currentStreak : 0
        let normalized = normalizedWeek(weekDone)
        let shift = min(7, elapsed)
        let shiftedWeek = Array(normalized.dropFirst(shift)) + Array(repeating: false, count: shift)
        let freshDailies: [DailyItem] = [
            .init(id: "easy", title: "Easy", state: .fresh),
            .init(id: "medium", title: "Medium", state: .fresh),
            .init(id: "hard", title: "Hard", state: .fresh),
        ]

        return Resolved(
            day: targetDay,
            daysElapsed: elapsed,
            effectiveStreak: streak,
            effectiveDoneToday: false,
            effectiveWeekDone: shiftedWeek,
            effectiveDailies: freshDailies,
            isEveningNudge: hour >= 18
        )
    }

    private func normalizedWeek(_ raw: [Bool]) -> [Bool] {
        if raw.count == 7 { return raw }
        if raw.count > 7 { return Array(raw.suffix(7)) }
        return Array(repeating: false, count: 7 - raw.count) + raw
    }

    public var solvedTodayCount: Int { dailies.filter { $0.state == .solved }.count }

    /// The next daily difficulty to suggest when tapping the widget.
    public var nextDailyID: String {
        dailies.first(where: { $0.state == .playing })?.id
            ?? dailies.first(where: { $0.state == .fresh })?.id
            ?? "easy"
    }

    /// Nil on the Mac: it has no widgets and no app group, and touching another app's group
    /// container there asks the user for permission.
    private static var containerURL: URL? {
        #if targetEnvironment(macCatalyst)
        nil
        #else
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroupID)?
            .appendingPathComponent(fileName)
        #endif
    }

    public static func save(_ snapshot: WidgetSnapshot) {
        guard let url = containerURL else { return }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        if let data = try? encoder.encode(snapshot) {
            try? data.write(to: url, options: [.atomic])
        }
    }

    public static func load() -> WidgetSnapshot? {
        guard let url = containerURL, let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(WidgetSnapshot.self, from: data)
    }
}

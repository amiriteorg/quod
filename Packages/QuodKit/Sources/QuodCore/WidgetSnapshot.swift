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

    public var solvedTodayCount: Int { dailies.filter { $0.state == .solved }.count }

    /// The next daily difficulty to suggest when tapping the widget.
    public var nextDailyID: String {
        dailies.first(where: { $0.state == .playing })?.id
            ?? dailies.first(where: { $0.state == .fresh })?.id
            ?? "easy"
    }

    private static var containerURL: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroupID)?
            .appendingPathComponent(fileName)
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

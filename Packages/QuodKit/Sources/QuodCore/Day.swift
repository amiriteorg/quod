import Foundation

extension Calendar {
    /// This calendar's time zone, locale and first weekday, counting in Gregorian years and months.
    /// Every day key is a Gregorian date, so a phone set to the Buddhist or Japanese calendar gets
    /// the same dailies as everyone else (its own year would be 2569, or 8).
    var gregorian: Calendar {
        guard identifier != .gregorian else { return self }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        calendar.locale = locale
        calendar.firstWeekday = firstWeekday
        return calendar
    }
}

/// A Gregorian calendar day in the player's local time, stored as `YYYY-MM-DD`, whatever calendar the
/// device shows.
///
/// Dailies, streaks and the archive all key off this, so a puzzle "belongs" to the day the player
/// sees on their own clock.
public struct Day: Hashable, Comparable, Codable, Sendable, CustomStringConvertible, Identifiable {
    public let year: Int
    public let month: Int
    public let day: Int

    public init(year: Int, month: Int, day: Int) {
        self.year = year
        self.month = month
        self.day = day
    }

    public init(_ date: Date, calendar: Calendar = .current) {
        let parts = calendar.gregorian.dateComponents([.year, .month, .day], from: date)
        self.init(year: parts.year ?? 1970, month: parts.month ?? 1, day: parts.day ?? 1)
    }

    public init?(_ key: String) {
        let parts = key.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return nil }
        self.init(year: parts[0], month: parts[1], day: parts[2])
    }

    public static func today(calendar: Calendar = .current) -> Day { Day(Date(), calendar: calendar) }

    public var key: String { String(format: "%04d-%02d-%02d", year, month, day) }
    public var description: String { key }
    public var id: String { key }

    public func date(calendar: Calendar = .current) -> Date {
        calendar.gregorian.date(from: DateComponents(year: year, month: month, day: day, hour: 12)) ?? Date()
    }

    public func adding(days: Int, calendar: Calendar = .current) -> Day {
        Day(calendar.date(byAdding: .day, value: days, to: date(calendar: calendar)) ?? Date(), calendar: calendar)
    }

    /// Signed whole calendar days from `self` to `other` (e.g. yesterday.days(until: today) == 1).
    public func days(until other: Day, calendar: Calendar = .current) -> Int {
        let from = calendar.startOfDay(for: date(calendar: calendar))
        let to = calendar.startOfDay(for: other.date(calendar: calendar))
        return calendar.dateComponents([.day], from: from, to: to).day ?? 0
    }

    public static func < (lhs: Day, rhs: Day) -> Bool { lhs.key < rhs.key }

    // Codable as the plain string key, which keeps saved files readable.
    public init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        let key = try container.decode(String.self)
        guard let day = Day(key) else {
            throw DecodingError.dataCorruptedError(in: container, debugDescription: "Bad day \(key)")
        }
        self = day
    }

    public func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        try container.encode(key)
    }
}

public extension Day {
    /// "Tuesday 1 December", localized.
    var longTitle: String {
        date().formatted(Date.FormatStyle(calendar: Calendar.current.gregorian).weekday(.wide).day().month(.wide))
    }

    /// "1 Dec", localized.
    var shortTitle: String {
        date().formatted(Date.FormatStyle(calendar: Calendar.current.gregorian).day().month(.abbreviated))
    }

    /// "Dec", localized.
    var monthTitle: String {
        date().formatted(Date.FormatStyle(calendar: Calendar.current.gregorian).month(.abbreviated))
    }
}

/// A month page for the archive calendar.
public struct Month: Hashable, Sendable, Comparable {
    public let year: Int
    public let month: Int

    public init(year: Int, month: Int) {
        self.year = year
        self.month = month
    }

    public init(_ day: Day) { self.init(year: day.year, month: day.month) }

    public var first: Day { Day(year: year, month: month, day: 1) }

    public func adding(months: Int) -> Month {
        let index = year * 12 + (month - 1) + months
        return Month(year: index / 12, month: index % 12 + 1)
    }

    public var title: String { first.date().formatted(Date.FormatStyle(calendar: Calendar.current.gregorian).month(.wide).year()) }

    /// Weeks of optional days, padded so the first column is the locale's first weekday.
    public func weeks(calendar: Calendar = .current) -> [[Day?]] {
        let calendar = calendar.gregorian
        let start = first.date(calendar: calendar)
        let weekday = calendar.component(.weekday, from: start)
        let offset = (weekday - calendar.firstWeekday + 7) % 7
        let count = calendar.range(of: .day, in: .month, for: start)?.count ?? 30
        var cells: [Day?] = Array(repeating: nil, count: offset)
        cells += (1...count).map { Day(year: year, month: month, day: $0) }
        while cells.count % 7 != 0 { cells.append(nil) }
        return stride(from: 0, to: cells.count, by: 7).map { Array(cells[$0..<$0 + 7]) }
    }

    /// Short weekday symbols in display order.
    public static func weekdaySymbols(calendar: Calendar = .current) -> [String] {
        let symbols = calendar.veryShortStandaloneWeekdaySymbols
        let shift = calendar.firstWeekday - 1
        return Array(symbols[shift...] + symbols[..<shift])
    }

    public static func < (lhs: Month, rhs: Month) -> Bool { (lhs.year, lhs.month) < (rhs.year, rhs.month) }
}

/// Streak arithmetic shared by every game with a daily.
public enum Streak {
    /// Consecutive days ending today, or ending yesterday if today is not done yet.
    public static func current(_ days: Set<Day>, today: Day) -> Int {
        var cursor = days.contains(today) ? today : today.adding(days: -1)
        var count = 0
        while days.contains(cursor) {
            count += 1
            cursor = cursor.adding(days: -1)
        }
        return count
    }

    public static func longest(_ days: Set<Day>) -> Int {
        var best = 0
        var run = 0
        var previous: Day?
        for day in days.sorted() {
            run = previous.map { $0.adding(days: 1) == day } == true ? run + 1 : 1
            previous = day
            best = max(best, run)
        }
        return best
    }
}

public enum Clock {
    /// `8:24` or `1:02:09`.
    public static func format(_ seconds: TimeInterval) -> String {
        let total = max(0, Int(seconds))
        let h = total / 3600, m = (total % 3600) / 60, s = total % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%d:%02d", m, s)
    }

    /// "8 minutes, 24 seconds" for VoiceOver.
    public static func spoken(_ seconds: TimeInterval) -> String {
        Duration.seconds(Int(seconds)).formatted(.units(allowed: [.hours, .minutes, .seconds], width: .wide))
    }

    /// "14h 20m", for a total too long for seconds to matter.
    public static func hours(_ seconds: TimeInterval) -> String {
        Duration.seconds(Int(seconds)).formatted(.units(allowed: [.hours, .minutes], width: .narrow, fractionalPart: .hide(rounded: .down)))
    }
}

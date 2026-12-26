import Foundation
import Testing
@testable import QuodCore

private func gregorian(_ zone: String, firstWeekday: Int = 1) -> Calendar {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: zone)!
    calendar.locale = Locale(identifier: "en_US_POSIX")
    calendar.firstWeekday = firstWeekday
    return calendar
}

@Suite struct DayEdgeTests {
    @Test(arguments: ["America/New_York", "Europe/London", "Australia/Sydney", "America/Santiago", "UTC"])
    func addingWalksAcrossDaylightSaving(_ zone: String) {
        let calendar = gregorian(zone)
        // Spring and autumn changes for both hemispheres fall inside these ranges.
        for start in [Day(year: 2026, month: 3, day: 1), Day(year: 2026, month: 3, day: 25),
                      Day(year: 2026, month: 4, day: 1), Day(year: 2026, month: 9, day: 1),
                      Day(year: 2026, month: 10, day: 1), Day(year: 2026, month: 10, day: 25)] {
            var day = start
            for _ in 0..<14 {
                let next = day.adding(days: 1, calendar: calendar)
                #expect(next.adding(days: -1, calendar: calendar) == day, "\(zone): \(next) back one is not \(day)")
                #expect(next > day)
                day = next
            }
            #expect(day == start.adding(days: 14, calendar: calendar), "\(zone): 14 single steps differ from one jump")
        }
    }

    @Test func knownDaylightSavingDates() {
        let newYork = gregorian("America/New_York")
        // Clocks go forward on 8 March 2026 and back on 1 November 2026 in New York.
        #expect(Day(year: 2026, month: 3, day: 7).adding(days: 1, calendar: newYork).key == "2026-03-08")
        #expect(Day(year: 2026, month: 3, day: 7).adding(days: 2, calendar: newYork).key == "2026-03-09")
        #expect(Day(year: 2026, month: 10, day: 31).adding(days: 1, calendar: newYork).key == "2026-11-01")
        #expect(Day(year: 2026, month: 11, day: 2).adding(days: -2, calendar: newYork).key == "2026-10-31")
        // Santiago moves its clocks at midnight, so the day itself starts at 01:00.
        let santiago = gregorian("America/Santiago")
        #expect(Day(year: 2026, month: 9, day: 5).adding(days: 1, calendar: santiago).key == "2026-09-06")
        #expect(Day(year: 2026, month: 9, day: 7).adding(days: -1, calendar: santiago).key == "2026-09-06")
    }

    @Test func monthAndYearEdges() {
        #expect(Day(year: 2024, month: 12, day: 31).adding(days: 1).key == "2025-01-01")
        #expect(Day(year: 2025, month: 1, day: 1).adding(days: -1).key == "2024-12-31")
        #expect(Day(year: 2026, month: 3, day: 1).adding(days: -1).key == "2026-02-28")
        #expect(Day(year: 2024, month: 3, day: 1).adding(days: -1).key == "2024-02-29")
        #expect(Day(year: 2000, month: 2, day: 28).adding(days: 1).key == "2000-02-29")
        #expect(Day(year: 2100, month: 2, day: 28).adding(days: 1).key == "2100-03-01")
        #expect(Day(year: 2024, month: 1, day: 1).adding(days: 365).key == "2024-12-31")
        #expect(Day(year: 2026, month: 1, day: 31).adding(days: 1).key == "2026-02-01")
    }

    @Test func aDateBelongsToTheLocalDay() throws {
        // 04:30 UTC on 1 January 2027 is still New Year's Eve in New York.
        let instant = try #require(ISO8601DateFormatter().date(from: "2027-01-01T04:30:00Z"))
        #expect(Day(instant, calendar: gregorian("America/New_York")).key == "2026-12-31")
        #expect(Day(instant, calendar: gregorian("UTC")).key == "2027-01-01")
        #expect(Day(instant, calendar: gregorian("Asia/Tokyo")).key == "2027-01-01")
    }

    @Test func keysParseOrderAndEncode() throws {
        #expect(Day("2026-12-02") == Day(year: 2026, month: 12, day: 2))
        #expect(Day("2026-12") == nil)
        #expect(Day("yesterday") == nil)
        #expect(Day(year: 2026, month: 9, day: 30) < Day(year: 2026, month: 10, day: 1))
        #expect(Day(year: 2025, month: 12, day: 31) < Day(year: 2026, month: 1, day: 1))
        #expect(Day(year: 7, month: 1, day: 2).key == "0007-01-02")

        let day = Day(year: 2026, month: 12, day: 2)
        let data = try JSONEncoder().encode(day)
        #expect(String(decoding: data, as: UTF8.self) == "\"2026-12-02\"")
        #expect(try JSONDecoder().decode(Day.self, from: data) == day)
        #expect(throws: DecodingError.self) { try JSONDecoder().decode(Day.self, from: Data("\"soon\"".utf8)) }
    }
}

@Suite struct MonthTests {
    /// (year, month, days in month, weekday of the 1st with Sunday = 1).
    static let months: [(Int, Int, Int, Int)] = [
        (2026, 12, 31, 3), // Tuesday
        (2026, 2, 28, 1),  // Sunday: four exact weeks with Sunday first
        (2024, 2, 29, 5),  // Thursday, leap year
        (2026, 8, 31, 7),  // Saturday: six rows with Sunday first
        (2027, 1, 31, 6),  // Friday
    ]

    @Test(arguments: [1, 2])
    func weeksArePaddedToTheFirstWeekday(_ firstWeekday: Int) {
        let calendar = gregorian("UTC", firstWeekday: firstWeekday)
        for (year, month, count, weekdayOfFirst) in Self.months {
            let weeks = Month(year: year, month: month).weeks(calendar: calendar)
            let cells = weeks.flatMap { $0 }
            let label = "\(year)-\(month), first weekday \(firstWeekday)"
            #expect(weeks.allSatisfy { $0.count == 7 }, "\(label)")
            #expect(cells.compactMap { $0 } == (1...count).map { Day(year: year, month: month, day: $0) }, "\(label)")
            let offset = (weekdayOfFirst - firstWeekday + 7) % 7
            #expect(cells.firstIndex { $0 != nil } == offset, "\(label)")
            // Only the last row may end in blanks, and never a whole row of them.
            #expect(cells.count - (offset + count) < 7, "\(label)")
            // Every day sits in its own weekday's column.
            for (index, day) in cells.enumerated() {
                guard let day else { continue }
                let weekday = calendar.component(.weekday, from: day.date(calendar: calendar))
                #expect(weekday == (index % 7 + firstWeekday - 1) % 7 + 1, "\(label): \(day)")
            }
        }
    }

    @Test func exactFitsHaveNoBlankRow() {
        let sundayFirst = gregorian("UTC", firstWeekday: 1)
        #expect(Month(year: 2026, month: 2).weeks(calendar: sundayFirst).count == 4)
        #expect(Month(year: 2026, month: 8).weeks(calendar: sundayFirst).count == 6)
        let mondayFirst = gregorian("UTC", firstWeekday: 2)
        #expect(Month(year: 2026, month: 2).weeks(calendar: mondayFirst).count == 5)
    }

    @Test func weekdaySymbolsFollowTheFirstWeekday() {
        var calendar = gregorian("UTC", firstWeekday: 2)
        calendar.locale = Locale(identifier: "en_US")
        #expect(Month.weekdaySymbols(calendar: calendar) == ["M", "T", "W", "T", "F", "S", "S"])
        calendar.firstWeekday = 1
        #expect(Month.weekdaySymbols(calendar: calendar) == ["S", "M", "T", "W", "T", "F", "S"])
    }

    @Test func addingMonthsCrossesYears() {
        #expect(Month(year: 2026, month: 12).adding(months: 1) == Month(year: 2027, month: 1))
        #expect(Month(year: 2026, month: 1).adding(months: -1) == Month(year: 2025, month: 12))
        #expect(Month(year: 2026, month: 3).adding(months: -15) == Month(year: 2024, month: 12))
        #expect(Month(year: 2026, month: 6).adding(months: 0) == Month(year: 2026, month: 6))
        #expect(Month(year: 2025, month: 12) < Month(year: 2026, month: 1))
        #expect(Month(Day(year: 2026, month: 12, day: 2)).first == Day(year: 2026, month: 12, day: 1))
    }
}

@Suite struct StreakEdgeTests {
    let today = Day(year: 2026, month: 12, day: 2)

    @Test func emptyHistory() {
        #expect(Streak.current([], today: today) == 0)
        #expect(Streak.longest([]) == 0)
    }

    @Test func todayOnly() {
        #expect(Streak.current([today], today: today) == 1)
        #expect(Streak.longest([today]) == 1)
    }

    @Test func yesterdayStillCountsUntilTodayEnds() {
        #expect(Streak.current([today.adding(days: -1)], today: today) == 1)
    }

    @Test func aGapEndsTheRun() {
        let days: Set<Day> = [today, today.adding(days: -1), today.adding(days: -3), today.adding(days: -4), today.adding(days: -5)]
        #expect(Streak.current(days, today: today) == 2)
        #expect(Streak.longest(days) == 3)
    }

    @Test func runsCrossMonthAndYearEnds() {
        let days: Set<Day> = [
            Day(year: 2026, month: 12, day: 30), Day(year: 2026, month: 12, day: 31),
            Day(year: 2027, month: 1, day: 1), Day(year: 2027, month: 1, day: 2),
            Day(year: 2027, month: 2, day: 28), Day(year: 2027, month: 3, day: 1),
        ]
        #expect(Streak.longest(days) == 4)
        #expect(Streak.current(days, today: Day(year: 2027, month: 1, day: 3)) == 4)
        #expect(Streak.current(days, today: Day(year: 2027, month: 3, day: 1)) == 2)
    }
}

@Suite struct ClockTests {
    @Test func format() {
        #expect(Clock.format(0) == "0:00")
        #expect(Clock.format(59.9) == "0:59")
        #expect(Clock.format(60) == "1:00")
        #expect(Clock.format(3599) == "59:59")
        #expect(Clock.format(3600) == "1:00:00")
        #expect(Clock.format(36_000 + 61) == "10:01:01")
        #expect(Clock.format(-5) == "0:00")
    }

    @Test func spokenNamesEveryUnit() {
        // The words are localized; the numbers are not.
        let spoken = Clock.spoken(3729)
        for part in ["1", "2", "9"] { #expect(spoken.contains(part)) }
        if Locale.current.language.languageCode == .english {
            #expect(Clock.spoken(504) == "8 minutes, 24 seconds")
            #expect(Clock.spoken(3729) == "1 hour, 2 minutes, 9 seconds")
        }
    }

    @Test func hoursLeaveOutSeconds() {
        #expect(!Clock.hours(51_659).contains("59"))
        if Locale.current.language.languageCode == .english {
            #expect(Clock.hours(51_659) == "14h 20m")
            #expect(Clock.hours(59) == "0m")
        }
    }
}

/// A phone set to the Buddhist, Japanese or Hebrew calendar still plays the same Gregorian dailies.
@Suite struct OtherCalendarTests {
    private func calendar(_ identifier: Calendar.Identifier, firstWeekday: Int = 1) -> Calendar {
        var calendar = Calendar(identifier: identifier)
        calendar.timeZone = TimeZone(identifier: "Asia/Bangkok")!
        calendar.firstWeekday = firstWeekday
        return calendar
    }

    @Test(arguments: [Calendar.Identifier.buddhist, .japanese, .hebrew, .islamicUmmAlQura, .persian])
    func theDayIsGregorianWhateverTheDeviceShows(_ identifier: Calendar.Identifier) throws {
        let device = calendar(identifier)
        let instant = try Date("2026-12-26T05:00:00Z", strategy: .iso8601)
        let day = Day(instant, calendar: device)
        #expect(day.key == "2026-12-26", "the daily's seed is its date, so this must match every other phone")
        #expect(day.adding(days: 6, calendar: device).key == "2027-01-01")
        #expect(day.days(until: Day(year: 2027, month: 1, day: 1), calendar: device) == 6)
        #expect(Day(day.date(calendar: device), calendar: device) == day)
    }

    @Test func theArchiveMonthIsGregorianToo() {
        let weeks = Month(year: 2026, month: 2).weeks(calendar: calendar(.buddhist, firstWeekday: 2))
        #expect(weeks.count == 5)
        #expect(weeks.flatMap { $0 }.compactMap { $0 }.count == 28)
        #expect(weeks[0].last! == Day(year: 2026, month: 2, day: 1), "1 February 2026 is a Sunday")
    }
}

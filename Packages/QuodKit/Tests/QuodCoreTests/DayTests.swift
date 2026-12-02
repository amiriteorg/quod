import CoreText
import Foundation
import Testing
@testable import QuodCore

@Suite struct DayTests {
    @Test func roundTripsAndAdds() {
        let day = Day(year: 2024, month: 2, day: 28)
        #expect(day.key == "2024-02-28")
        #expect(Day("2024-02-28") == day)
        #expect(day.adding(days: 1).key == "2024-02-29")
        #expect(day.adding(days: 2).key == "2024-03-01")
        #expect(Day(year: 2026, month: 12, day: 31).adding(days: 1).key == "2027-01-01")
    }

    @Test func streaks() {
        let today = Day(year: 2026, month: 12, day: 2)
        let days: Set<Day> = [today.adding(days: -1), today.adding(days: -2), today.adding(days: -5)]
        // Today not done yet: the run through yesterday still stands.
        #expect(Streak.current(days, today: today) == 2)
        #expect(Streak.current(days.union([today]), today: today) == 3)
        #expect(Streak.current([today.adding(days: -2)], today: today) == 0)
        #expect(Streak.longest(days) == 2)
    }

    @Test func monthGridIsPadded() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.firstWeekday = 2
        let weeks = Month(year: 2026, month: 12).weeks(calendar: calendar)
        // 1 December 2026 is a Tuesday: one blank before it with Monday first.
        #expect(weeks[0][0] == nil)
        #expect(weeks[0][1] == Day(year: 2026, month: 12, day: 1))
        #expect(weeks.allSatisfy { $0.count == 7 })
    }

    @Test func clock() {
        #expect(Clock.format(504) == "8:24")
        #expect(Clock.format(3729) == "1:02:09")
    }

    @Test func bundledFontsLoad() {
        DigitFace.register()
        let font = DigitFace.font("InterDisplay-SemiBold", size: 20)
        #expect((CTFontCopyPostScriptName(font) as String) == "InterDisplay-SemiBold")
        let serif = DigitFace.font("LibreBaskerville-Regular", size: 20, weight: 700)
        #expect((CTFontCopyFamilyName(serif) as String) == "Libre Baskerville")
    }
}

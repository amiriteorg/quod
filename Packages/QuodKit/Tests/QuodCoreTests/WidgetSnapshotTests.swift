import Foundation
import QuodCore
import Testing

@Suite struct WidgetSnapshotTests {
    private var utcCalendar: Calendar {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        return cal
    }

    private func date(_ year: Int, _ month: Int, _ day: Int, hour: Int = 12) -> Date {
        utcCalendar.date(from: DateComponents(year: year, month: month, day: day, hour: hour))!
    }

    private func sampleSnapshot(dayKey: String = "2026-12-02", streak: Int = 5, doneToday: Bool = true) -> WidgetSnapshot {
        WidgetSnapshot(
            dayKey: dayKey,
            currentStreak: streak,
            longestStreak: max(streak, 7),
            doneToday: doneToday,
            weekDone: [true, false, true, true, true, true, doneToday],
            dailies: [
                .init(id: "easy", title: "Easy", state: doneToday ? .solved : .fresh, seconds: doneToday ? 140 : nil, progress: doneToday ? 1 : 0),
                .init(id: "medium", title: "Medium", state: .playing, seconds: 90, progress: 0.4),
                .init(id: "hard", title: "Hard", state: .fresh),
            ],
            totalSolved: 18,
            tint: .rose,
            style: .clean
        )
    }

    @Test func dayDistanceCalculatesSignedCalendarDays() {
        let dec1 = Day(year: 2026, month: 12, day: 1)
        let dec2 = Day(year: 2026, month: 12, day: 2)
        let dec5 = Day(year: 2026, month: 12, day: 5)
        #expect(dec1.days(until: dec1, calendar: utcCalendar) == 0)
        #expect(dec1.days(until: dec2, calendar: utcCalendar) == 1)
        #expect(dec1.days(until: dec5, calendar: utcCalendar) == 4)
        #expect(dec5.days(until: dec2, calendar: utcCalendar) == -3)
    }

    @Test func snapshotCodableRoundTrip() throws {
        let original = sampleSnapshot()
        let data = try JSONEncoder().encode(original)
        let decoded = try JSONDecoder().decode(WidgetSnapshot.self, from: data)
        #expect(decoded == original)
        #expect(decoded.solvedTodayCount == 1)
        #expect(decoded.nextDailyID == "medium")
    }

    @Test func sameDayPreservesStateAndTriggersEveningNudgeOnlyWhenUndone() {
        let undone = sampleSnapshot(streak: 3, doneToday: false)
        let morning = undone.resolved(for: date(2026, 12, 2, hour: 10), calendar: utcCalendar)
        #expect(morning.daysElapsed == 0)
        #expect(morning.effectiveStreak == 3)
        #expect(!morning.effectiveDoneToday)
        #expect(!morning.isEveningNudge)
        #expect(morning.nextDailyID == "medium")
        #expect(morning.tapURL.absoluteString == "quod://daily/medium")

        let evening = undone.resolved(for: date(2026, 12, 2, hour: 19), calendar: utcCalendar)
        #expect(evening.isEveningNudge)

        let done = sampleSnapshot(streak: 4, doneToday: true)
        let doneEvening = done.resolved(for: date(2026, 12, 2, hour: 21), calendar: utcCalendar)
        #expect(!doneEvening.isEveningNudge)
        #expect(doneEvening.effectiveDoneToday)
        #expect(doneEvening.effectiveStreak == 4)
    }

    @Test func nextDayRolloverKeepsStreakOnlyIfYesterdayWasDoneAndShiftsWeek() {
        let doneYesterday = sampleSnapshot(dayKey: "2026-12-02", streak: 5, doneToday: true)
        let dec3Morning = doneYesterday.resolved(for: date(2026, 12, 3, hour: 8), calendar: utcCalendar)
        #expect(dec3Morning.daysElapsed == 1)
        #expect(dec3Morning.effectiveStreak == 5)
        #expect(!dec3Morning.effectiveDoneToday)
        #expect(!dec3Morning.isEveningNudge)
        #expect(dec3Morning.effectiveSolvedToday == 0)
        #expect(dec3Morning.effectiveWeekDone == [false, true, true, true, true, true, false])
        #expect(dec3Morning.tapURL.absoluteString == "quod://daily/easy")

        let dec3Evening = doneYesterday.resolved(for: date(2026, 12, 3, hour: 18), calendar: utcCalendar)
        #expect(dec3Evening.isEveningNudge)

        let missedYesterday = sampleSnapshot(dayKey: "2026-12-02", streak: 5, doneToday: false)
        let dec3AfterMiss = missedYesterday.resolved(for: date(2026, 12, 3, hour: 9), calendar: utcCalendar)
        #expect(dec3AfterMiss.effectiveStreak == 0)
        #expect(dec3AfterMiss.effectiveWeekDone == [false, true, true, true, true, false, false])
    }

    @Test func multiDayGapDropsStreakToZeroAndShiftsWeekCompletely() {
        let snap = sampleSnapshot(dayKey: "2026-12-02", streak: 5, doneToday: true)

        // 2 days later (Dec 4): missed Dec 3 completely -> streak must be 0!
        let dec4 = snap.resolved(for: date(2026, 12, 4, hour: 7), calendar: utcCalendar)
        #expect(dec4.daysElapsed == 2)
        #expect(dec4.effectiveStreak == 0)
        #expect(!dec4.effectiveDoneToday)
        #expect(dec4.effectiveWeekDone == [true, true, true, true, true, false, false])

        // 8 days later: entire 7-day strip is false
        let dec10 = snap.resolved(for: date(2026, 12, 10, hour: 12), calendar: utcCalendar)
        #expect(dec10.effectiveStreak == 0)
        #expect(dec10.effectiveWeekDone == Array(repeating: false, count: 7))
    }

    @Test func tapURLOpensStreakWhenAllThreeDailiesAreSolved() {
        let allDone = WidgetSnapshot(
            dayKey: "2026-12-02",
            currentStreak: 3,
            longestStreak: 3,
            doneToday: true,
            weekDone: Array(repeating: true, count: 7),
            dailies: [
                .init(id: "easy", title: "Easy", state: .solved, seconds: 100, progress: 1),
                .init(id: "medium", title: "Medium", state: .solved, seconds: 200, progress: 1),
                .init(id: "hard", title: "Hard", state: .solved, seconds: 300, progress: 1),
            ],
            totalSolved: 9,
            tint: .tangerine,
            style: .clean
        )
        let resolved = allDone.resolved(for: date(2026, 12, 2, hour: 14), calendar: utcCalendar)
        #expect(resolved.tapURL.absoluteString == "quod://streak")
    }
}

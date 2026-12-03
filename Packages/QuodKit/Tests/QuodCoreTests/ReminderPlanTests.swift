import Foundation
import Testing
@testable import QuodCore

/// When the opt-in daily reminder fires: the decisions, apart from iOS.
@Suite struct ReminderPlanTests {
    private let calendar: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "Europe/Copenhagen")!
        return c
    }()

    private func at(_ y: Int, _ m: Int, _ d: Int, _ h: Int, _ min: Int = 0) -> Date {
        calendar.date(from: DateComponents(year: y, month: m, day: d, hour: h, minute: min))!
    }

    private func plan(on: Bool = true, hour: Int = 18, minute: Int = 0, now: Date, solved: Bool = false) -> [ReminderPlan.Reminder] {
        ReminderPlan.reminders(enabled: on, hour: hour, minute: minute, now: now, solvedToday: solved, calendar: calendar)
    }

    @Test func offMeansNothing() {
        #expect(plan(on: false, now: at(2026, 12, 3, 9)).isEmpty)
    }

    @Test func aWeekAtSixFromToday() {
        let reminders = plan(now: at(2026, 12, 3, 9))
        #expect(reminders.count == 7)
        #expect(reminders.first?.fireDate == at(2026, 12, 3, 18))
        #expect(reminders.last?.fireDate == at(2026, 12, 9, 18))
        #expect(reminders.first?.id == "quod.reminder.2026-12-03")
        #expect(Set(reminders.map(\.id)).count == 7, "One per day")
    }

    @Test func solvingADailyTodaySkipsToday() {
        let reminders = plan(now: at(2026, 12, 3, 9), solved: true)
        #expect(reminders.first?.fireDate == at(2026, 12, 4, 18))
        #expect(reminders.count == 6)
        #expect(!reminders.map(\.id).contains("quod.reminder.2026-12-03"))
    }

    @Test func aTimeAlreadyPassedStartsTomorrow() {
        #expect(plan(now: at(2026, 12, 3, 18, 0)).first?.fireDate == at(2026, 12, 4, 18), "Exactly on time is too late")
        #expect(plan(now: at(2026, 12, 3, 23)).first?.fireDate == at(2026, 12, 4, 18))
        #expect(plan(now: at(2026, 12, 3, 17, 59)).first?.fireDate == at(2026, 12, 3, 18))
    }

    @Test func thePlayersTime() {
        let reminders = plan(hour: 7, minute: 30, now: at(2026, 12, 3, 6))
        #expect(reminders.first?.fireDate == at(2026, 12, 3, 7, 30))
        #expect(reminders.allSatisfy { calendar.component(.minute, from: $0.fireDate) == 30 })
    }

    @Test func keepsTheLocalTimeAcrossADaylightSavingChange() {
        // Clocks go forward in Copenhagen on 29 March 2026.
        let reminders = plan(now: at(2026, 3, 27, 9))
        #expect(reminders.map { calendar.component(.hour, from: $0.fireDate) }.allSatisfy { $0 == 18 })
        #expect(reminders.map(\.id).contains("quod.reminder.2026-03-29"))
    }

    @Test func wordsWithoutGuiltOrStreaks() {
        let banned = ["streak", "lose", "losing", "miss", "don’t", "don't", "last chance", "!", "hurry up"]
        for line in ReminderPlan.messages {
            for word in banned {
                #expect(!line.lowercased().contains(word), "\"\(line)\" says \"\(word)\"")
            }
        }
        let bodies = plan(now: at(2026, 12, 3, 9)).map(\.body)
        #expect(Set(bodies).count > 1, "It varies from day to day")
    }
}

/// The stored switch and time.
@MainActor
@Suite struct DailyReminderSettingsTests {
    @Test func offAtSixByDefaultAndTheTimePersists() {
        let defaults = UserDefaults(suiteName: "test-\(UUID())")!
        let reminder = DailyReminder(defaults: defaults)
        #expect(!reminder.isOn, "Opt-in: never on until the player says so")
        #expect(reminder.hour == 18 && reminder.minute == 0)

        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        reminder.setTime(calendar.date(from: DateComponents(year: 2026, month: 12, day: 3, hour: 21, minute: 15))!, calendar: calendar)
        #expect(reminder.hour == 21 && reminder.minute == 15)
        #expect(calendar.component(.hour, from: reminder.time(calendar: calendar)) == 21)

        let reopened = DailyReminder(defaults: defaults)
        #expect(reopened.hour == 21 && reopened.minute == 15)
        #expect(!reopened.isOn)
        // Off and never booked: a sync is a no-op that never touches the notification center.
        reopened.sync(solvedToday: false)
        reopened.turnOff()
        #expect(!reopened.isOn)
    }
}

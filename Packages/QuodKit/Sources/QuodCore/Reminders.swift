import Foundation
import Observation
#if canImport(UserNotifications)
import UserNotifications
#endif

/// When the daily reminder fires, and what it says. Pure, so the rules are tested apart from iOS.
///
/// The rules: nothing unless the player turned it on; one notification a day at their time; none
/// today once a daily is solved or the time has passed; and only a week booked ahead, so a player
/// who stops opening Quod stops hearing from it.
public enum ReminderPlan {
    /// Days booked ahead, today included.
    public static let horizon = 7

    /// The default time, 6 PM.
    public static let defaultHour = 18
    public static let defaultMinute = 0

    public struct Reminder: Equatable, Sendable {
        /// `quod.reminder.YYYY-MM-DD`, one per day.
        public var id: String
        public var fireDate: Date
        public var body: String
    }

    public static let idPrefix = "quod.reminder."

    public static func reminders(enabled: Bool, hour: Int, minute: Int, now: Date, solvedToday: Bool,
                                 calendar: Calendar = .current, horizon: Int = horizon) -> [Reminder] {
        guard enabled, horizon > 0 else { return [] }
        let startOfToday = calendar.startOfDay(for: now)
        return (0..<horizon).compactMap { offset in
            guard let day = calendar.date(byAdding: .day, value: offset, to: startOfToday),
                  let fire = calendar.date(bySettingHour: hour, minute: minute, second: 0, of: day),
                  fire > now
            else { return nil }
            if offset == 0 && solvedToday { return nil }
            let key = Day(day, calendar: calendar).key
            return Reminder(id: idPrefix + key, fireDate: fire, body: message(for: day, calendar: calendar))
        }
    }

    /// A few lines in turn, so it never reads as a script. No streaks, no guilt, no exclamation marks.
    public static let messages = [
        "Today’s three grids are set. No hurry.",
        "A small, orderly problem is waiting, if you have a minute.",
        "Today’s puzzles are ready when you are.",
        "Nine rows, nine columns, one quiet moment.",
        "Today’s grids await their proof.",
    ]

    static func message(for day: Date, calendar: Calendar) -> String {
        let ordinal = calendar.ordinality(of: .day, in: .era, for: day) ?? 0
        return messages[ordinal % messages.count]
    }
}

/// The opt-in daily reminder: one quiet local notification at the player's time. Off by default; it asks
/// for permission only when switched on, and sends nothing anywhere.
@MainActor
@Observable
public final class DailyReminder {
    public static let shared = DailyReminder()

    public enum Permission: Sendable { case unknown, allowed, denied }

    public private(set) var isOn: Bool
    public var hour: Int { didSet { defaults.set(hour, forKey: Keys.hour) } }
    public var minute: Int { didSet { defaults.set(minute, forKey: Keys.minute) } }
    /// What iOS last said about notifications for Quod.
    public private(set) var permission: Permission = .unknown

    @ObservationIgnored private let defaults: UserDefaults
    /// What was last handed to iOS, so repeated syncs with nothing new cost nothing.
    @ObservationIgnored private var lastPlan: [ReminderPlan.Reminder]?
    /// The latest hand-over to iOS; each waits for the one before, so plans never interleave.
    @ObservationIgnored private var booking: Task<Void, Never>?

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        isOn = defaults.bool(forKey: Keys.isOn)
        hour = defaults.object(forKey: Keys.hour) as? Int ?? ReminderPlan.defaultHour
        minute = defaults.object(forKey: Keys.minute) as? Int ?? ReminderPlan.defaultMinute
    }

    /// The chosen time on a given day, for a time picker.
    public func time(on day: Date = Date(), calendar: Calendar = .current) -> Date {
        calendar.date(bySettingHour: hour, minute: minute, second: 0, of: day) ?? day
    }

    public func setTime(_ date: Date, calendar: Calendar = .current) {
        let parts = calendar.dateComponents([.hour, .minute], from: date)
        hour = parts.hour ?? ReminderPlan.defaultHour
        minute = parts.minute ?? ReminderPlan.defaultMinute
    }

    /// Switch on, asking iOS for permission the first time. Returns whether it is on.
    @discardableResult
    public func turnOn(solvedToday: Bool) async -> Bool {
        isOn = true
        let granted = await requestPermission()
        isOn = granted
        defaults.set(granted, forKey: Keys.isOn)
        sync(solvedToday: solvedToday)
        return granted
    }

    public func turnOff() {
        isOn = false
        defaults.set(false, forKey: Keys.isOn)
        sync(solvedToday: false)
    }

    /// Book the coming week's reminders, or clear them. Call on launch, on returning to the app, when a
    /// day changes and after a solve; it only talks to iOS when the plan changed.
    public func sync(solvedToday: Bool, now: Date = Date()) {
        let plan = ReminderPlan.reminders(enabled: isOn, hour: hour, minute: minute, now: now, solvedToday: solvedToday)
        guard plan != lastPlan else { return }
        // Never switched on and nothing booked: leave the notification center alone.
        if plan.isEmpty, lastPlan == nil, !defaults.bool(forKey: Keys.booked) {
            lastPlan = plan
            return
        }
        lastPlan = plan
        defaults.set(!plan.isEmpty, forKey: Keys.booked)
        book(plan)
    }

    /// Ask iOS what it currently allows, for the settings screen.
    public func refreshPermission() async {
        #if canImport(UserNotifications)
        guard Self.canUseNotifications else { return }
        let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        permission = switch status {
        case .authorized, .provisional, .ephemeral: .allowed
        case .denied: .denied
        default: .unknown
        }
        #endif
    }

    private func requestPermission() async -> Bool {
        #if canImport(UserNotifications)
        guard Self.canUseNotifications else { return false }
        let granted = (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert])) ?? false
        permission = granted ? .allowed : .denied
        return granted
        #else
        return false
        #endif
    }

    /// Only an app has a notification center; a test runner asking for one crashes.
    private static var canUseNotifications: Bool { Bundle.main.bundleURL.pathExtension == "app" }

    private func book(_ plan: [ReminderPlan.Reminder]) {
        #if canImport(UserNotifications)
        guard Self.canUseNotifications else { return }
        let center = UNUserNotificationCenter.current()
        booking = Task { [previous = booking] in
            await previous?.value
            let pending = await center.pendingNotificationRequests()
            let stale = pending.map(\.identifier).filter { $0.hasPrefix(ReminderPlan.idPrefix) }
            center.removePendingNotificationRequests(withIdentifiers: stale)
            for reminder in plan {
                let content = UNMutableNotificationContent()
                content.body = reminder.body
                content.threadIdentifier = "quod.reminder"
                // Quiet: no sound and no badge.
                content.sound = nil
                let when = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: reminder.fireDate)
                let trigger = UNCalendarNotificationTrigger(dateMatching: when, repeats: false)
                try? await center.add(UNNotificationRequest(identifier: reminder.id, content: content, trigger: trigger))
            }
        }
        #endif
    }

    private enum Keys {
        static let isOn = "quod.reminder.on"
        static let hour = "quod.reminder.hour"
        static let minute = "quod.reminder.minute"
        static let booked = "quod.reminder.booked"
    }
}

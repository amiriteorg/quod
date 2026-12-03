#if os(iOS)
import QuodCore
import SwiftUI
import UIKit

/// Settings → Reminder: the opt-in daily notification and its time.
struct ReminderSettingsSection: View {
    @Environment(\.theme) private var theme
    @Environment(\.openURL) private var openURL
    private let reminder: DailyReminder = .shared
    private let store: SudokuStore = .shared

    var body: some View {
        Section {
            SettingToggle("Daily reminder", detail: "One quiet notification at a time you pick", isOn: Binding(
                get: { reminder.isOn },
                set: { on in
                    if on {
                        Task { await reminder.turnOn(solvedToday: store.solvedADailyToday) }
                    } else {
                        reminder.turnOff()
                    }
                }))
                .accessibilityIdentifier("reminder.toggle")
            if reminder.isOn {
                DatePicker(selection: Binding(
                    get: { reminder.time() },
                    set: { date in
                        reminder.setTime(date)
                        reminder.sync(solvedToday: store.solvedADailyToday)
                    }), displayedComponents: .hourAndMinute) {
                    Text("Time")
                        .font(theme.uiFont(16, weight: .regular))
                        .foregroundStyle(theme.palette.ink)
                }
                .accessibilityIdentifier("reminder.time")
            }
            if reminder.permission == .denied {
                HStack(spacing: 12) {
                    Text("Notifications for Quod are off in iOS Settings.")
                        .font(theme.uiFont(13, weight: .regular))
                        .foregroundStyle(theme.palette.inkSoft)
                    Spacer(minLength: 4)
                    Button("Open Settings") {
                        if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) }
                    }
                    .font(theme.uiFont(14, weight: .semibold))
                }
            }
        } header: {
            Text("Reminder")
        } footer: {
            Text("Only on days you haven’t solved a daily yet. If you’re away for a week it goes quiet by itself. Nothing leaves this phone.")
        }
        .listRowBackground(theme.palette.surface)
        .task { await reminder.refreshPermission() }
        .animation(.easeOut(duration: 0.2), value: reminder.isOn)
    }
}
#endif

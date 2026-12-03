#if os(iOS)
import QuodCore
import SwiftUI
import UIKit

/// Keeps app-wide background chores in step with what the player does. Attached once, at the root.
struct Housekeeping: ViewModifier {
    @Environment(\.scenePhase) private var scenePhase
    let store: SudokuStore

    func body(content: Content) -> some View {
        content
            .onAppear(perform: syncReminder)
            .onChange(of: scenePhase) { _, phase in if phase == .active { syncReminder() } }
            .onChange(of: store.records.count) { syncReminder() }
            .onChange(of: store.dayRevision) { syncReminder() }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in
                syncReminder()
            }
    }

    private func syncReminder() {
        DailyReminder.shared.sync(solvedToday: store.solvedADailyToday)
    }
}

extension View {
    /// Reminders (and other chores) that follow solves, days and app launches.
    func housekeeping(store: SudokuStore) -> some View { modifier(Housekeeping(store: store)) }
}
#endif

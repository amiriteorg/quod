#if os(iOS)
import QuodCore
import StoreKit
import SwiftUI
import UIKit

/// Keeps app-wide background chores in step with what the player does. Attached once, at the root.
struct Housekeeping: ViewModifier {
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.requestReview) private var requestReview
    let store: SudokuStore

    /// Clean full daily sets as of the last look, so a solve can tell whether it finished a new one.
    @State private var cleanSets: Int?

    func body(content: Content) -> some View {
        content
            .onAppear {
                syncReminder()
                cleanSets = ReviewMilestone.cleanFullSets(store.records)
            }
            .onChange(of: scenePhase) { _, phase in if phase == .active { syncReminder() } }
            .onChange(of: store.records.count) {
                syncReminder()
                considerAskingForAReview()
            }
            .onChange(of: store.dayRevision) { syncReminder() }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in
                syncReminder()
            }
    }

    private func syncReminder() {
        DailyReminder.shared.sync(solvedToday: store.solvedADailyToday)
    }

    /// After the solve that completes a clean full daily set (the third or later), once per version.
    private func considerAskingForAReview() {
        let after = ReviewMilestone.cleanFullSets(store.records)
        let before = cleanSets ?? after
        cleanSets = after
        guard !LaunchOptions.isUITest else { return }
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0"
        let defaults = UserDefaults.standard
        guard ReviewMilestone.shouldAsk(setsBefore: before, setsAfter: after,
                                        askedVersion: defaults.string(forKey: Self.askedVersionKey),
                                        currentVersion: version)
        else { return }
        defaults.set(version, forKey: Self.askedVersionKey)
        Task { @MainActor in
            // Let the solved screen land and its celebration play out first.
            try? await Task.sleep(for: .seconds(2))
            requestReview()
        }
    }

    private static let askedVersionKey = "quod.review.askedVersion"
}

extension View {
    /// Reminders and the rare rating request, which follow solves, days and app launches.
    func housekeeping(store: SudokuStore) -> some View { modifier(Housekeeping(store: store)) }
}
#endif

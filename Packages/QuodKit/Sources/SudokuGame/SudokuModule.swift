#if os(iOS)
import QuodCore
import QuodOnline
import SudokuEngine
import SwiftUI
import UIKit

/// Deep-link target from Home/Lock Screen widgets (e.g. `quod://daily/medium`, `quod://streak`).
@MainActor
@Observable
public final class DeepLinkRouter {
    public static let shared = DeepLinkRouter()
    public var pendingDaily: Difficulty?
    public var requestedTab: Int?
}

/// Sudoku as a Quod game.
public struct SudokuModule: QuodGame {
    public init() {}

    public let id = "sudoku"
    public let name = "Sudoku"
    public let summary = "Daily grids and unlimited practice, graded by real technique."
    public let symbol = "square.grid.3x3"

    public func makeRootView() -> AnyView { AnyView(SudokuRootView()) }
}

/// Today, Archive, Friends and Me.
public struct SudokuRootView: View {
    @Environment(\.theme) private var theme
    @Environment(\.scenePhase) private var scenePhase
    @State private var tab = 0
    @State private var showSettings = false
    private let account: Account = .shared
    private let store: SudokuStore = .shared

    public init() {}

    public var body: some View {
        TabView(selection: $tab) {
            TodayView()
                .tabItem { Label("Today", systemImage: "sun.horizon") }
                .tag(0)
            ArchiveView()
                .tabItem { Label("Archive", systemImage: "calendar") }
                .tag(1)
            SocialView()
                .tabItem { Label("Friends", systemImage: "person.2") }
                .badge(account.incomingRequests)
                .tag(2)
            MeView()
                .tabItem { Label("Me", systemImage: "person.crop.circle") }
                .badge(ProfileStore.shared.unseen.count)
                .tag(3)
        }
        .onChange(of: tab) { Haptics.shared.play(.tick) }
        .onChange(of: DeepLinkRouter.shared.requestedTab) { _, next in
            guard let next else { return }
            DeepLinkRouter.shared.requestedTab = nil
            tab = next
        }
        .onAppear {
            DigitFace.register()
            store.refreshDay()
            store.publishWidgetSnapshot()
        }
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .active:
                store.refreshDay()
                store.publishWidgetSnapshot()
                Task { await syncAccountState() }
            case .background:
                pushInBackground()
            default:
                break
            }
        }
        // Signing in pulls the account's games and solves (and sends this device's); signing out
        // keeps everything here and stops syncing.
        .onChange(of: account.username) { _, name in
            if name == nil {
                store.stopSyncing()
            } else {
                Task { await syncAccountState() }
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in
            store.refreshDay()
            store.publishWidgetSnapshot()
            Task { await syncAccountState() }
        }
        .onOpenURL { url in
            guard url.scheme == "quod" else { return }
            follow(url)
        }
        .task {
            await syncAccountState()
        }
        .settingsCommand($showSettings)
        .housekeeping(store: store)
    }

    /// Go where a widget points, whatever is open. A puzzle or sheet left up would hide the tab
    /// behind it, and a second puzzle cannot open over it, so those close first.
    private func follow(_ url: URL) {
        let level = url.host == "daily"
            ? Difficulty(rawValue: url.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))) : nil
        // The puzzle it asks for is already up: leave it, and its paused clock, alone.
        if let level, Presentations.isOpen, store.openGameIDs.contains(PuzzleSeed.id(.daily(store.currentDay), level)) { return }
        Presentations.closeAll {
            switch url.host {
            case "streak": tab = 3
            case "friends", "leaderboard": tab = 2
            default: tab = 0
            }
            DeepLinkRouter.shared.pendingDaily = level
        }
    }

    private func syncAccountState() async {
        await account.refresh()
        guard account.isSignedIn else { return }
        await store.syncProgress()
        await store.syncOnline(using: account)
        if let remote = account.profile {
            store.profile.update { $0.avatarImageVersion = remote.avatar.imageVersion }
        }
    }

    /// Leaving the app: send what changed now, in the time iOS gives an app going to the background.
    /// Runs after the play screen's own handler has paused and saved the game.
    private func pushInBackground() {
        guard account.isSignedIn else { return }
        let grant = BackgroundGrant()
        grant.id = UIApplication.shared.beginBackgroundTask(withName: "quod.sync") { grant.end() }
        Task { @MainActor in
            await store.pushProgress()
            grant.end()
        }
    }
}

/// Puzzles, sheets and dialogs over the tabs.
@MainActor
private enum Presentations {
    static var isOpen: Bool { root?.presentedViewController != nil }

    /// Close them all, then go on. SwiftUI hears of it as if the player had closed them.
    static func closeAll(then next: @escaping @MainActor () -> Void) {
        guard isOpen, let root else { return next() }
        root.dismiss(animated: false) { next() }
    }

    private static var root: UIViewController? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        return (scenes.first { $0.activationState != .background } ?? scenes.first)?.keyWindow?.rootViewController
    }
}

/// A background task's identifier, ended exactly once: by the work finishing or by time running out.
@MainActor
private final class BackgroundGrant {
    var id: UIBackgroundTaskIdentifier = .invalid

    func end() {
        guard id != .invalid else { return }
        UIApplication.shared.endBackgroundTask(id)
        id = .invalid
    }
}
#endif

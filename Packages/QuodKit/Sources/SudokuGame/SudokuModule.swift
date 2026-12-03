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
            guard phase == .active else { return }
            store.refreshDay()
            store.publishWidgetSnapshot()
            Task { await syncAccountState() }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in
            store.refreshDay()
            store.publishWidgetSnapshot()
            Task { await syncAccountState() }
        }
        .onOpenURL { url in
            guard url.scheme == "quod" else { return }
            switch url.host {
            case "daily":
                tab = 0
                if let diff = Difficulty(rawValue: url.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))) {
                    DeepLinkRouter.shared.pendingDaily = diff
                }
            case "streak":
                tab = 3
            case "friends", "leaderboard":
                tab = 2
            default:
                tab = 0
            }
        }
        .task {
            await syncAccountState()
        }
        .settingsCommand($showSettings)
        .housekeeping(store: store)
    }

    private func syncAccountState() async {
        await account.refresh()
        guard account.isSignedIn else { return }
        await store.syncOnline(using: account)
        if let remote = account.profile {
            store.profile.update { $0.avatarImageVersion = remote.avatar.imageVersion }
        }
    }
}
#endif

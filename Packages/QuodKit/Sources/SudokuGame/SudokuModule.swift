#if os(iOS)
import QuodCore
import QuodOnline
import SwiftUI

/// Sudoku as a Quod game.
public struct SudokuModule: QuodGame {
    public init() {}

    public let id = "sudoku"
    public let name = "Sudoku"
    public let summary = "Daily grids and unlimited practice, graded by real technique."
    public let symbol = "square.grid.3x3"

    public func makeRootView() -> AnyView { AnyView(SudokuRootView()) }
}

/// Today, Archive and Progress.
public struct SudokuRootView: View {
    @Environment(\.theme) private var theme
    @State private var tab = 0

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
                .tag(2)
            MeView()
                .tabItem { Label("Me", systemImage: "person.crop.circle") }
                .badge(ProfileStore.shared.unseen.count)
                .tag(3)
        }
        .onChange(of: tab) { Haptics.shared.play(.tick) }
        .onAppear { DigitFace.register() }
        .task { await Account.shared.refresh() }
    }
}
#endif

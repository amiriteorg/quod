import QuodCore
import SudokuGame
import SwiftUI

@main
struct QuodApp: App {
    #if targetEnvironment(macCatalyst)
    @UIApplicationDelegateAdaptor(MacAppDelegate.self) private var macDelegate
    #endif

    init() {
        DigitFace.register()
    }

    var body: some Scene {
        WindowGroup {
            ThemeHost {
                QuodRoot()
            }
            #if targetEnvironment(macCatalyst)
            // Small enough for a 13-inch screen beside other windows; large enough for the
            // board and keypad side by side.
            .frame(minWidth: 880, minHeight: 620)
            .firstLaunchWindowSize(CGSize(width: 1180, height: 840))
            #endif
        }
        #if targetEnvironment(macCatalyst)
        .windowResizability(.contentMinSize)
        .commands { SudokuCommands() }
        #endif
    }
}

/// Every game Quod ships. Add a module here to put it in the library.
@MainActor
let games: [any QuodGame] = [SudokuModule()]

/// With one game, open straight into it. With more, show the library.
struct QuodRoot: View {
    var body: some View {
        if games.count == 1, let only = games.first {
            only.makeRootView()
        } else {
            LibraryView(games: games)
        }
    }
}

struct LibraryView: View {
    @Environment(\.theme) private var theme
    let games: [any QuodGame]
    @State private var open: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    ThemedTitle("Quod", size: 40)
                    ForEach(games, id: \.id) { game in
                        Button { open = game.id } label: {
                            HStack(spacing: 16) {
                                Image(systemName: game.symbol)
                                    .font(.system(size: 26, weight: .medium))
                                    .foregroundStyle(theme.palette.accent)
                                    .frame(width: 52, height: 52)
                                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.palette.background))
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(game.name).font(theme.uiFont(18, weight: .semibold)).foregroundStyle(theme.palette.ink)
                                    Text(game.summary).font(theme.uiFont(13)).foregroundStyle(theme.palette.inkSoft)
                                }
                                Spacer()
                            }
                            .card(padding: 14)
                        }
                        .buttonStyle(.press(scale: 0.98))
                    }
                }
                .padding(20)
            }
            .background(ThemedBackground())
            .fullScreenCover(item: Binding(get: { open.map(GameID.init) }, set: { open = $0?.id })) { id in
                games.first { $0.id == id.id }?.makeRootView()
            }
        }
    }

    private struct GameID: Identifiable { let id: String }
}

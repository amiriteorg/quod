import SwiftUI
import UIKit

extension View {
    /// Sizes the window the first time the Mac app opens, so the board and keypad sit side by side
    /// at a comfortable size. After that macOS restores whatever frame the player left it at.
    /// (Catalyst ignores the scene's `defaultSize`.)
    func firstLaunchWindowSize(_ size: CGSize) -> some View {
        onAppear {
            let key = "quod.mac.windowSized"
            guard !UserDefaults.standard.bool(forKey: key),
                  let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first
            else { return }
            UserDefaults.standard.set(true, forKey: key)
            let screen = scene.screen.bounds
            let width = min(size.width, screen.width - 80), height = min(size.height, screen.height - 120)
            let frame = CGRect(x: screen.midX - width / 2, y: screen.midY - height / 2, width: width, height: height)
            // The window is placed just after it appears, and a request made before then is lost.
            Task { @MainActor in
                for _ in 0..<40 where scene.effectiveGeometry.systemFrame.isEmpty {
                    try? await Task.sleep(for: .milliseconds(50))
                }
                scene.requestGeometryUpdate(.Mac(systemFrame: frame))
            }
        }
    }
}

/// Finishes the menu bar UIKit builds for a Catalyst app; it runs after SwiftUI's commands are in.
/// It drops File's document items (Duplicate, Move, Rename, Export As), which an empty SwiftUI
/// `CommandGroup(replacing:)` does not remove on Catalyst. And it moves the board's Undo and Redo
/// (SwiftUI's replacement for Edit's) into the Game menu: a Game menu declaring its own ⌘Z would
/// clash with Edit's, and UIKit drops a menu with a clashing shortcut. If the Game menu is not
/// found they stay in Edit, and still work.
final class MacAppDelegate: UIResponder, UIApplicationDelegate {
    override func buildMenu(with builder: any UIMenuBuilder) {
        super.buildMenu(with: builder)
        guard builder.system == .main else { return }
        builder.remove(menu: .document)
        guard let undo = builder.menu(for: .undoRedo),
              let game = builder.menu(for: .root)?.children.compactMap({ $0 as? UIMenu }).first(where: { $0.title == "Game" })
        else { return }
        builder.remove(menu: .undoRedo)
        // Undo and Redo sit just before the last group (Restart and New Puzzle).
        var children = game.children
        children.insert(undo, at: max(0, children.count - 1))
        builder.replace(menu: game.identifier, with: game.replacingChildren(children))
    }
}

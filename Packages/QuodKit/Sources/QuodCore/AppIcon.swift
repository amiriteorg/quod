#if os(iOS)
import UIKit
#endif

/// The home-screen icon: the voxel Q with its tail in the accent.
@MainActor
public enum AppIcon {
    /// Switch the home-screen icon to the one for `tint`. iOS confirms the change with its own alert,
    /// so this runs only when the icon actually differs, and never under UI tests.
    public static func match(_ tint: Tint) {
        #if os(iOS)
        guard !LaunchOptions.isUITest else { return }
        let app = UIApplication.shared
        guard app.supportsAlternateIcons, app.alternateIconName != tint.appIconName else { return }
        let name = tint.appIconName
        Task { try? await app.setAlternateIconName(name) }
        #endif
    }
}

import Observation
import SwiftUI
#if os(iOS) && canImport(WidgetKit) && !targetEnvironment(macCatalyst)
import WidgetKit
#endif

/// App-wide preferences shared by every game: look and feel.
@MainActor
@Observable
public final class QuodSettings {
    public static let shared = QuodSettings()

    @ObservationIgnored private let defaults: UserDefaults

    public var style: BoardStyle {
        didSet {
            defaults.set(style.rawValue, forKey: Keys.style)
            syncWidgetLook()
        }
    }
    public var appearance: Appearance { didSet { defaults.set(appearance.rawValue, forKey: Keys.appearance) } }
    /// The accent. The home-screen icon follows it, so the whole app changes color as one.
    public var tint: Tint {
        didSet {
            defaults.set(tint.rawValue, forKey: Keys.tint)
            AppIcon.match(tint)
            syncWidgetLook()
        }
    }
    public var haptics: Bool {
        didSet {
            defaults.set(haptics, forKey: Keys.haptics)
            Haptics.shared.isEnabled = haptics
        }
    }

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        style = defaults.string(forKey: Keys.style).flatMap(BoardStyle.init) ?? .clean
        appearance = defaults.string(forKey: Keys.appearance).flatMap(Appearance.init) ?? .system
        tint = defaults.string(forKey: Keys.tint).flatMap(Tint.init) ?? .tangerine
        haptics = defaults.object(forKey: Keys.haptics) as? Bool ?? true
        Haptics.shared.isEnabled = haptics
    }

    /// The look for the current system appearance.
    public func theme(system: ColorScheme) -> Theme {
        let tone: Theme.Tone = switch appearance {
        case .system: system == .dark ? .dark : .light
        case .light: .light
        case .dark: .dark
        case .night: .night
        }
        return Theme(style: style, tone: tone, tint: tint)
    }

    /// Nil follows iOS.
    public var preferredScheme: ColorScheme? {
        switch appearance {
        case .system: nil
        case .light: .light
        case .dark, .night: .dark
        }
    }

    private func syncWidgetLook() {
        guard var snap = WidgetSnapshot.load() else { return }
        snap.tint = tint
        snap.style = style
        WidgetSnapshot.save(snap)
        #if os(iOS) && canImport(WidgetKit) && !targetEnvironment(macCatalyst)
        WidgetCenter.shared.reloadAllTimelines()
        #endif
    }

    private enum Keys {
        static let style = "quod.style"
        static let appearance = "quod.appearance"
        static let tint = "quod.tint"
        static let haptics = "quod.haptics"
    }
}

/// A game Quod can host. Sudoku is the first; more can register beside it.
@MainActor
public protocol QuodGame {
    var id: String { get }
    var name: String { get }
    var summary: String { get }
    /// An SF Symbol for the library.
    var symbol: String { get }
    func makeRootView() -> AnyView
}

/// Applies the resolved theme to a subtree and keeps it in step with the system appearance.
public struct ThemeHost<Content: View>: View {
    @Environment(\.colorScheme) private var systemScheme
    @Environment(\.dynamicTypeSize) private var typeSize
    private let settings: QuodSettings
    private let content: Content

    public init(settings: QuodSettings = .shared, @ViewBuilder content: () -> Content) {
        self.settings = settings
        self.content = content()
    }

    public var body: some View {
        let theme = settings.theme(system: systemScheme).scaled(for: typeSize)
        content
            .environment(\.theme, theme)
            .tint(theme.palette.accent)
            .preferredColorScheme(settings.preferredScheme)
            .animation(.easeInOut(duration: 0.35), value: settings.style)
            .animation(.easeInOut(duration: 0.35), value: settings.appearance)
            .animation(.easeInOut(duration: 0.35), value: settings.tint)
    }
}

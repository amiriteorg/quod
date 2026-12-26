import SwiftUI

// MARK: - Press feel

/// The shared touch feel: a quick spring-down on press with a light tap, a softer spring back.
public struct PressStyle: ButtonStyle {
    var scale: CGFloat
    var haptic: Haptics.Event?

    public init(scale: CGFloat = 0.95, haptic: Haptics.Event? = .press) {
        self.scale = scale
        self.haptic = haptic
    }

    public func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? scale : 1)
            .brightness(configuration.isPressed ? -0.03 : 0)
            .animation(configuration.isPressed
                ? .spring(response: 0.16, dampingFraction: 0.9)
                : .spring(response: 0.28, dampingFraction: 0.72), value: configuration.isPressed)
            .onChange(of: configuration.isPressed) { _, pressed in
                if pressed, let haptic { Haptics.shared.play(haptic) }
            }
    }
}

public extension ButtonStyle where Self == PressStyle {
    static var press: PressStyle { PressStyle() }
    static func press(scale: CGFloat = 0.95, haptic: Haptics.Event? = .press) -> PressStyle {
        PressStyle(scale: scale, haptic: haptic)
    }
}

// MARK: - Surfaces

/// A quiet card: surface fill, hairline edge, continuous corners.
public struct CardModifier: ViewModifier {
    @Environment(\.theme) private var theme
    var padding: CGFloat

    public func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: theme.isPixel ? 4 : theme.cornerRadius + 8, style: .continuous)
        content
            .padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(shape.fill(theme.palette.surface))
            .overlay(shape.strokeBorder(theme.palette.hairline, lineWidth: theme.isPixel ? 2 : 0.5))
            .shadow(color: .black.opacity(theme.isDark || theme.isPixel ? 0 : 0.04), radius: 12, y: 4)
    }
}

public extension View {
    func card(padding: CGFloat = 18) -> some View { modifier(CardModifier(padding: padding)) }
}

/// Small caps label above a section.
public struct SectionLabel: View {
    @Environment(\.theme) private var theme
    let text: String

    public init(_ text: String) { self.text = text }

    public var body: some View {
        Group {
            if theme.isPixel {
                PixelText(text.uppercased(), pixel: 1.6, color: theme.palette.inkSoft)
            } else {
                Text(text.uppercased())
                    .font(theme.uiFont(12, weight: .semibold))
                    .tracking(1.2)
                    .foregroundStyle(theme.palette.inkSoft)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityAddTraits(.isHeader)
    }
}

/// A large editorial title that turns to bitmap type in the pixel style.
public struct ThemedTitle: View {
    @Environment(\.theme) private var theme
    let text: String
    let size: CGFloat

    public init(_ text: String, size: CGFloat = 34) {
        self.text = text
        self.size = size
    }

    public var body: some View {
        if theme.isPixel {
            PixelText(text.uppercased(), pixel: (size / 9).rounded(), color: theme.palette.ink)
                .accessibilityAddTraits(.isHeader)
        } else {
            Text(text)
                .font(theme.titleFont(size))
                .foregroundStyle(theme.palette.ink)
                .accessibilityAddTraits(.isHeader)
        }
    }
}

// MARK: - Backgrounds

/// Page background with the style's texture: paper tooth for Book, graph paper for Pixel.
public struct ThemedBackground: View {
    @Environment(\.theme) private var theme

    public init() {}

    public var body: some View {
        ZStack {
            theme.palette.background
            switch theme.texture {
            case .none: EmptyView()
            case .paper: PaperGrain(dark: theme.isDark)
            case .graph: GraphPaper(color: theme.palette.hairline.opacity(0.45))
            }
        }
        .ignoresSafeArea()
    }
}

/// Fine speckle and fibre, seeded so it never shimmers between frames.
struct PaperGrain: View {
    var dark: Bool

    var body: some View {
        Canvas { context, size in
            var seed: UInt64 = 0x9E37_79B9_7F4A_7C15
            func next() -> Double {
                seed = seed &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407
                return Double(seed >> 11) / Double(1 << 53)
            }
            let count = Int(size.width * size.height / 90)
            let ink = dark ? Color.white : Color(hex: 0x5A4A32)
            for _ in 0..<count {
                let x = next() * size.width, y = next() * size.height
                let r = 0.35 + next() * 0.9
                let alpha = (dark ? 0.025 : 0.05) * (0.4 + next())
                context.fill(Path(ellipseIn: CGRect(x: x, y: y, width: r, height: r)), with: .color(ink.opacity(alpha)))
            }
            // Long faint fibres.
            for _ in 0..<(count / 60) {
                let x = next() * size.width, y = next() * size.height
                let angle = next() * .pi
                let length = 6 + next() * 18
                var path = Path()
                path.move(to: CGPoint(x: x, y: y))
                path.addLine(to: CGPoint(x: x + cos(angle) * length, y: y + sin(angle) * length))
                context.stroke(path, with: .color(ink.opacity(dark ? 0.02 : 0.035)), lineWidth: 0.5)
            }
        }
        .allowsHitTesting(false)
        .drawingGroup()
    }
}

struct GraphPaper: View {
    var color: Color

    var body: some View {
        Canvas { context, size in
            var path = Path()
            let step: CGFloat = 8
            var x: CGFloat = 0
            while x <= size.width { path.move(to: CGPoint(x: x, y: 0)); path.addLine(to: CGPoint(x: x, y: size.height)); x += step }
            var y: CGFloat = 0
            while y <= size.height { path.move(to: CGPoint(x: 0, y: y)); path.addLine(to: CGPoint(x: size.width, y: y)); y += step }
            context.stroke(path, with: .color(color), lineWidth: 0.5)
        }
        .allowsHitTesting(false)
    }
}

// MARK: - Toggle row

/// A settings row with a native switch and a tick on change.
public struct SettingToggle: View {
    @Environment(\.theme) private var theme
    let title: String
    let detail: String?
    @Binding var isOn: Bool

    public init(_ title: String, detail: String? = nil, isOn: Binding<Bool>) {
        self.title = title
        self.detail = detail
        _isOn = isOn
    }

    public var body: some View {
        Toggle(isOn: $isOn) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(theme.uiFont(16, weight: .regular)).foregroundStyle(theme.palette.ink)
                if let detail {
                    Text(detail).font(theme.uiFont(13, weight: .regular)).foregroundStyle(theme.palette.inkSoft)
                }
            }
        }
        .onChange(of: isOn) { Haptics.shared.play(.toggle) }
    }
}

/// A close button for sheets that have no navigation bar. The Mac has no swipe-to-dismiss, so every
/// sheet needs a way out you can see; Escape presses it too.
public struct SheetCloseButton: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.theme) private var theme

    public init() {}

    public var body: some View {
        Button { dismiss() } label: {
            Image(systemName: "xmark")
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(theme.palette.inkSoft)
                .frame(width: 30, height: 30)
                .background(Circle().fill(theme.palette.surfaceHigh))
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .keyboardShortcut(.cancelAction)
        .accessibilityLabel("Close")
    }
}

public extension View {
    /// For a scrolling screen without a navigation bar: what scrolls up under the clock fades behind the
    /// background instead of colliding with it.
    func statusBarBacking() -> some View { modifier(StatusBarBacking()) }

    /// Puts a `SheetCloseButton` in the top-trailing corner of a sheet's content.
    func sheetCloseButton() -> some View {
        overlay(alignment: .topTrailing) { SheetCloseButton().padding(6) }
    }
}

private struct StatusBarBacking: ViewModifier {
    @Environment(\.theme) private var theme

    func body(content: Content) -> some View {
        content.overlay(alignment: .top) {
            Color.clear.frame(height: 0)
                .background(theme.palette.background.opacity(0.94), ignoresSafeAreaEdges: .top)
                .allowsHitTesting(false)
        }
    }
}

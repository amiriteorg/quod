import SwiftUI

/// How the board and its numerals are drawn.
public enum BoardStyle: String, CaseIterable, Codable, Sendable, Identifiable {
    /// Crisp, native, the default.
    case clean
    /// A printed puzzle book: warm paper, serif numerals, fountain-pen entries.
    case book
    /// Block numerals on graph paper.
    case pixel

    public var id: String { rawValue }

    public var name: String {
        switch self {
        case .clean: "Clean"
        case .book: "Book"
        case .pixel: "Pixel"
        }
    }
}

/// Light, dark, or night. Night is a low-luminance warm dark for playing in bed.
public enum Appearance: String, CaseIterable, Codable, Sendable, Identifiable {
    case system, light, dark, night

    public var id: String { rawValue }

    public var name: String {
        switch self {
        case .system: "Auto"
        case .light: "Light"
        case .dark: "Dark"
        case .night: "Night"
        }
    }

    public var symbol: String {
        switch self {
        case .system: "circle.lefthalf.filled"
        case .light: "sun.max"
        case .dark: "moon"
        case .night: "moon.zzz"
        }
    }
}

/// The accent: selection, highlights, the streak flame.
public enum Tint: String, CaseIterable, Codable, Sendable, Identifiable {
    case tangerine, amber, coral, rose, iris, ocean, mint, graphite

    public var id: String { rawValue }

    public var name: String { rawValue.capitalized }

    /// The accents offered in app-look pickers (each has its own home-screen icon).
    public static let selectable: [Tint] = [.tangerine, .ocean, .iris, .rose, .graphite]

    /// Richer palette for profile avatars and banners.
    public static let profileColors: [Tint] = [.tangerine, .amber, .coral, .rose, .iris, .ocean, .mint, .graphite]

    /// Accent and pen colors for light and dark.
    var swatch: (accentLight: UInt32, accentDark: UInt32, penLight: UInt32, penDark: UInt32) {
        switch self {
        case .tangerine: (0xF0782A, 0xFF9B48, 0x2465C9, 0x76AEFF)
        case .amber: (0xD99400, 0xF5BE38, 0x2465C9, 0x76AEFF)
        case .coral: (0xE04F3E, 0xFF7B6B, 0x9C2F3A, 0xFFA29A)
        case .ocean: (0x1F7AE0, 0x4AA3FF, 0x1A56A8, 0x8CC4FF)
        case .iris: (0x6A55D6, 0x9D8BFF, 0x4E3BB0, 0xB9ACFF)
        case .rose: (0xE0457B, 0xFF6F9F, 0x9C2F66, 0xFF9FC4)
        case .mint: (0x0E9C78, 0x33D3A5, 0x0B6F78, 0x6FE0D0)
        case .graphite: (0x55555C, 0xB4B4BC, 0x2465C9, 0x76AEFF)
        }
    }

    /// The tint as cubes: front, top and side faces. The app icon's tail, the wordmark's tail and
    /// the voxel Q all take these. Keep in step with scripts/make-icon.swift.
    public var voxel: (front: Color, top: Color, side: Color) {
        let hex: (UInt32, UInt32, UInt32) = switch self {
        case .tangerine: (0xF58A35, 0xFFC089, 0xB8520F)
        case .amber: (0xE8A817, 0xFFE082, 0x9E6B00)
        case .coral: (0xEA5B4A, 0xFFA397, 0xA62D21)
        case .ocean: (0x3B8EF0, 0x9CCBFF, 0x1A56A8)
        case .iris: (0x7F6AF0, 0xC2B7FF, 0x4A37A8)
        case .rose: (0xF0588C, 0xFFB0CB, 0x9C2F66)
        case .mint: (0x1DB88E, 0x8FEBD0, 0x0B6F5A)
        case .graphite: (0x8E8E96, 0xD0D0D6, 0x4A4A52)
        }
        return (Color(hex: hex.0), Color(hex: hex.1), Color(hex: hex.2))
    }

    /// The home-screen icon in this tint, as named in the asset catalog. Nil is the primary icon,
    /// tangerine; colors without their own icon keep the primary.
    public var appIconName: String? {
        switch self {
        case .tangerine, .amber, .coral, .mint: nil
        case .ocean, .iris, .rose, .graphite: "AppIcon-\(name)"
        }
    }
}

public enum Texture: Sendable { case none, paper, graph }

/// Every color a screen needs, by role.
public struct Palette: Sendable {
    public var background: Color
    public var surface: Color
    public var surfaceHigh: Color
    public var ink: Color
    public var inkSoft: Color
    public var inkFaint: Color
    public var hairline: Color
    /// Thin lines between cells.
    public var rule: Color
    /// Heavy lines around the 3×3 boxes and the board.
    public var boxRule: Color
    public var accent: Color
    /// Text on an accent fill.
    public var accentInk: Color
    public var givenInk: Color
    /// Digits the player wrote.
    public var userInk: Color
    public var noteInk: Color
    /// Cells that hold a printed clue.
    public var givenFill: Color
    /// Open cells.
    public var cellFill: Color
    /// Row, column and box of the selection.
    public var houseWash: Color
    /// Cells holding the selected digit.
    public var sameWash: Color
    public var error: Color
    public var errorWash: Color
    /// Text on a filled error colour.
    public var errorInk: Color = .white
}

/// A resolved look: palette plus type and texture.
public struct Theme: Sendable {
    public enum Tone: Sendable { case light, dark, night }

    public var style: BoardStyle
    public var tone: Tone
    public var tint: Tint
    public var palette: Palette
    public var texture: Texture
    public var cornerRadius: CGFloat
    public var ruleWidth: CGFloat
    public var boxRuleWidth: CGFloat

    public var isDark: Bool { tone != .light }
    public var isPixel: Bool { style == .pixel }
    public var colorScheme: ColorScheme { isDark ? .dark : .light }

    public init(style: BoardStyle, tone: Tone, tint: Tint) {
        self.style = style
        self.tone = tone
        self.tint = tint
        let neutrals = Neutrals.for(style, tone)
        let s = tint.swatch
        var accent = Color(hex: tone == .light ? s.accentLight : s.accentDark)
        var pen = Color(hex: tone == .light ? s.penLight : s.penDark)
        if style == .book {
            // A book is written in with a fountain pen, whatever the accent.
            pen = Color(hex: tone == .light ? 0x24468A : 0x93AEDB)
        }
        if tone == .night {
            accent = accent.mix(with: .black, by: 0.32)
            pen = pen.mix(with: .black, by: 0.38)
        }
        let darkInk = Color(hex: 0x0B0B0C)
        let error = Color(hex: tone == .light ? 0xD63C35 : 0xFF6A5C).mix(with: .black, by: tone == .night ? 0.35 : 0)
        palette = Palette(
            background: neutrals.background, surface: neutrals.surface, surfaceHigh: neutrals.surfaceHigh,
            ink: neutrals.ink, inkSoft: neutrals.inkSoft, inkFaint: neutrals.inkFaint,
            hairline: neutrals.hairline, rule: neutrals.rule, boxRule: neutrals.boxRule,
            accent: accent,
            accentInk: accent.legibleInk(darkInk),
            givenInk: neutrals.ink, userInk: pen, noteInk: neutrals.inkSoft,
            givenFill: neutrals.givenFill, cellFill: neutrals.cellFill,
            houseWash: accent.opacity(tone == .light ? 0.075 : 0.10),
            sameWash: accent.opacity(tone == .light ? 0.20 : 0.26),
            error: error,
            errorWash: Color(hex: tone == .light ? 0xD63C35 : 0xFF6A5C).opacity(tone == .light ? 0.12 : 0.18),
            errorInk: error.legibleInk(darkInk))
        switch style {
        case .clean:
            texture = .none
            cornerRadius = 12
            ruleWidth = 0.75
            boxRuleWidth = 2
        case .book:
            texture = .paper
            cornerRadius = 8
            ruleWidth = 0.75
            boxRuleWidth = 2
        case .pixel:
            texture = .graph
            cornerRadius = 2
            ruleWidth = 1
            boxRuleWidth = 3
        }
    }

    // MARK: Type

    /// Editorial titles such as "Today".
    public func titleFont(_ size: CGFloat) -> Font {
        let size = size * displayScale
        return switch style {
        case .clean: .system(size: size, weight: .bold)
        case .book: .system(size: size, weight: .semibold, design: .serif)
        case .pixel: .system(size: size * 0.82, weight: .heavy, design: .monospaced)
        }
    }

    /// Interface labels.
    public func uiFont(_ size: CGFloat, weight: Font.Weight = .medium) -> Font {
        let size = size * textScale
        return switch style {
        case .pixel: .system(size: size * 0.92, weight: weight, design: .monospaced)
        default: .system(size: size, weight: weight)
        }
    }

    /// Timers and records, with tabular figures.
    public func clockFont(_ size: CGFloat, weight: Font.Weight = .semibold) -> Font {
        DigitFace.clock(for: style, size: size * displayScale, weight: weight)
    }

    // MARK: Dynamic Type

    /// How far interface text follows the reader's text size. Labels follow it fully; titles and
    /// clocks by half; digits on the board and keypad not at all, because they are sized to their
    /// cells. Capped at 1.4, so screens built for one-handed play still hold.
    public var textScale: CGFloat = 1

    /// Titles and clocks are large already, so they grow by half as much.
    var displayScale: CGFloat { 1 + (textScale - 1) / 2 }

    /// This look at the reader's text size.
    public func scaled(for size: DynamicTypeSize) -> Theme {
        var copy = self
        copy.textScale = Self.textScale(for: size)
        return copy
    }

    public static func textScale(for size: DynamicTypeSize) -> CGFloat {
        switch size {
        case .xSmall: 0.88
        case .small: 0.94
        case .medium: 0.97
        case .large: 1
        case .xLarge: 1.08
        case .xxLarge: 1.16
        case .xxxLarge: 1.24
        case .accessibility1: 1.32
        default: 1.4
        }
    }
}

public extension EnvironmentValues {
    @Entry var theme = Theme(style: .clean, tone: .dark, tint: .tangerine)
}

public extension Color {
    init(hex: UInt32, opacity: Double = 1) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255,
            opacity: opacity)
    }
}

// MARK: - Neutrals

private struct Neutrals {
    var background: Color, surface: Color, surfaceHigh: Color
    var ink: Color, inkSoft: Color, inkFaint: Color
    var hairline: Color, rule: Color, boxRule: Color
    var givenFill: Color, cellFill: Color

    init(_ bg: UInt32, _ surface: UInt32, _ high: UInt32, _ ink: UInt32, _ soft: UInt32, _ faint: UInt32,
         _ hairline: UInt32, _ rule: UInt32, _ box: UInt32, _ given: UInt32, _ cell: UInt32) {
        background = Color(hex: bg); self.surface = Color(hex: surface); surfaceHigh = Color(hex: high)
        self.ink = Color(hex: ink); inkSoft = Color(hex: soft); inkFaint = Color(hex: faint)
        self.hairline = Color(hex: hairline); self.rule = Color(hex: rule); boxRule = Color(hex: box)
        givenFill = Color(hex: given); cellFill = Color(hex: cell)
    }

    static func `for`(_ style: BoardStyle, _ tone: Theme.Tone) -> Neutrals {
        switch (style, tone) {
        // Clean and Book give givens no fill of their own: weight and ink tell them apart, and the
        // board stays one calm surface. Pixel keeps a graph-paper fill.
        //                     bg        surface   high      ink       soft      faint     hair      rule      box       given     cell
        case (.clean, .light): Neutrals(0xF2F2F6, 0xFFFFFF, 0xE8E8ED, 0x111114, 0x6C6C72, 0xAEAEB4, 0xDDDDE2, 0xD6D6DC, 0x2A2A2E, 0xFFFFFF, 0xFFFFFF)
        case (.clean, .dark): Neutrals(0x000000, 0x161618, 0x232326, 0xF4F4F6, 0x97979E, 0x56565C, 0x2A2A2E, 0x262629, 0xC9C9CF, 0x0C0C0D, 0x0C0C0D)
        case (.clean, .night): Neutrals(0x000000, 0x0C0C0B, 0x141413, 0x9E978D, 0x5F5A54, 0x3A3734, 0x191817, 0x161514, 0x56524D, 0x050505, 0x050505)
        case (.book, .light): Neutrals(0xEDE6D9, 0xF7F2E8, 0xE4DBCB, 0x26221E, 0x786F64, 0xB1A797, 0xDAD1C2, 0xCEC4B4, 0x26221E, 0xF6F1E6, 0xF6F1E6)
        case (.book, .dark): Neutrals(0x15120E, 0x201B16, 0x2A241D, 0xE2D7C3, 0x938774, 0x5C5446, 0x342D25, 0x302A22, 0xC7BAA2, 0x1C1813, 0x1C1813)
        case (.book, .night): Neutrals(0x0B0906, 0x12100C, 0x1A1712, 0x9C9282, 0x5E574C, 0x3B362F, 0x1D1A15, 0x1B1813, 0x5E574C, 0x100E0B, 0x100E0B)
        case (.pixel, .light): Neutrals(0xE9E6F1, 0xF6F4FA, 0xDCD8E8, 0x1F1B2E, 0x6A6480, 0xA9A3BC, 0xCFCADD, 0xC9C3DA, 0x1F1B2E, 0xE4E0EE, 0xF6F4FA)
        case (.pixel, .dark): Neutrals(0x15131E, 0x1F1C2D, 0x2A2640, 0xEDE6F2, 0x9B93AB, 0x5D5771, 0x363149, 0x2D2940, 0xC9BED8, 0x231F35, 0x181628)
        case (.pixel, .night): Neutrals(0x08070C, 0x100E17, 0x17141F, 0x9A93A6, 0x5C566B, 0x38334A, 0x1C1928, 0x1A1725, 0x5C566B, 0x110F1A, 0x0B0A12)
        }
    }
}

public extension Color {
    /// Linear blend toward `other`.
    /// WCAG relative luminance, from the colour resolved without an environment.
    var relativeLuminance: Double {
        let c = resolve(in: EnvironmentValues())
        return 0.2126 * Double(c.linearRed) + 0.7152 * Double(c.linearGreen) + 0.0722 * Double(c.linearBlue)
    }

    /// WCAG contrast ratio between two colours, from 1 to 21.
    func contrast(with other: Color) -> Double {
        let a = relativeLuminance, b = other.relativeLuminance
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    /// Text to set on this colour: white when it reads at AA (4.5:1), otherwise whichever of white
    /// and `dark` reads better. White on light tangerine is 2.8:1, so it gets dark ink.
    func legibleInk(_ dark: Color) -> Color {
        contrast(with: .white) >= 4.5 || contrast(with: .white) >= contrast(with: dark) ? .white : dark
    }

    func mix(with other: Color, by amount: Double) -> Color {
        guard amount > 0 else { return self }
        let a = resolve(in: EnvironmentValues())
        let b = other.resolve(in: EnvironmentValues())
        let t = Float(amount)
        return Color(.sRGB,
                     red: Double(a.red + (b.red - a.red) * t),
                     green: Double(a.green + (b.green - a.green) * t),
                     blue: Double(a.blue + (b.blue - a.blue) * t),
                     opacity: Double(a.opacity + (b.opacity - a.opacity) * t))
    }
}

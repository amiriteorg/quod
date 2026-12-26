import SwiftUI

/// A collectible sticker. Stickers are rewards: a few to start, the rest earned through
/// accomplishments and trophies. Any unlocked sticker can be your avatar or sit in your showcase.
public struct Sticker: Identifiable, Hashable, Sendable {
    public enum Shape: Sendable { case circle, squircle, hexagon, seal }
    public enum Rarity: Int, Sendable, Comparable {
        case common, rare, holo
        public static func < (a: Rarity, b: Rarity) -> Bool { a.rawValue < b.rawValue }
    }

    public var id: String
    public var name: String
    public var symbol: String
    public var colors: [UInt32]
    public var shape: Shape
    public var rarity: Rarity
    /// How to earn it, in a few words.
    public var hint: String
}

public enum StickerCatalog {
    /// Everyone starts with these, so there is always something to pick.
    public static let starters: Set<String> = ["pencil", "grid", "spark"]

    public static let all: [Sticker] = [
        // Starters
        .init(id: "pencil", name: "Pencil", symbol: "pencil", colors: [0xFFB45E, 0xF0782A], shape: .circle, rarity: .common, hint: "A starter"),
        .init(id: "grid", name: "Grid", symbol: "square.grid.3x3.fill", colors: [0x6CB8FF, 0x1F7AE0], shape: .squircle, rarity: .common, hint: "A starter"),
        .init(id: "spark", name: "Spark", symbol: "sparkle", colors: [0xB7A8FF, 0x6A55D6], shape: .hexagon, rarity: .common, hint: "A starter"),

        // Accomplishments: the first tier gives the sticker, the third its holo edition.
        .init(id: "solver", name: "Solver", symbol: "checkmark.seal.fill", colors: [0x5BE3B5, 0x0E9C78], shape: .seal, rarity: .common, hint: "Solve 10 puzzles"),
        .init(id: "solver-holo", name: "Solver, holo", symbol: "checkmark.seal.fill", colors: [0x5BE3B5, 0x0E9C78], shape: .seal, rarity: .holo, hint: "Solve 250 puzzles"),
        .init(id: "habit", name: "Flame", symbol: "flame.fill", colors: [0xFFB347, 0xE8461F], shape: .circle, rarity: .common, hint: "Reach a 3-day streak"),
        .init(id: "habit-holo", name: "Flame, holo", symbol: "flame.fill", colors: [0xFFB347, 0xE8461F], shape: .circle, rarity: .holo, hint: "Reach a 30-day streak"),
        .init(id: "purist", name: "Unlit", symbol: "lightbulb.slash.fill", colors: [0xFFE27A, 0xD9A400], shape: .squircle, rarity: .common, hint: "5 solves with no hints"),
        .init(id: "purist-holo", name: "Unlit, holo", symbol: "lightbulb.slash.fill", colors: [0xFFE27A, 0xD9A400], shape: .squircle, rarity: .holo, hint: "100 solves with no hints"),
        .init(id: "clean", name: "Clean Hands", symbol: "sparkles", colors: [0x9FE8FF, 0x2BA8D9], shape: .hexagon, rarity: .common, hint: "5 perfect solves"),
        .init(id: "clean-holo", name: "Clean Hands, holo", symbol: "sparkles", colors: [0x9FE8FF, 0x2BA8D9], shape: .hexagon, rarity: .holo, hint: "100 perfect solves"),
        .init(id: "deep", name: "Swordfish", symbol: "fish.fill", colors: [0x6FA8FF, 0x2B3FA8], shape: .circle, rarity: .common, hint: "Solve a hard puzzle"),
        .init(id: "deep-holo", name: "Swordfish, holo", symbol: "fish.fill", colors: [0x6FA8FF, 0x2B3FA8], shape: .circle, rarity: .holo, hint: "Solve 50 hard puzzles"),
        .init(id: "quick", name: "Hare", symbol: "hare.fill", colors: [0xFFD1A8, 0xE88A4F], shape: .seal, rarity: .common, hint: "Easy under 5 minutes"),
        .init(id: "quick-holo", name: "Hare, holo", symbol: "hare.fill", colors: [0xFFD1A8, 0xE88A4F], shape: .seal, rarity: .holo, hint: "Easy under 90 seconds"),
        .init(id: "traveller", name: "Time Traveller", symbol: "clock.arrow.circlepath", colors: [0xC9A8FF, 0x7B4FD9], shape: .squircle, rarity: .common, hint: "Solve an archive daily"),
        .init(id: "traveller-holo", name: "Time Traveller, holo", symbol: "clock.arrow.circlepath", colors: [0xC9A8FF, 0x7B4FD9], shape: .squircle, rarity: .holo, hint: "Solve 50 archive dailies"),
        .init(id: "completionist", name: "Full Set", symbol: "square.stack.3d.up.fill", colors: [0xFF9EC4, 0xE0457B], shape: .hexagon, rarity: .common, hint: "All three dailies of one day"),
        .init(id: "completionist-holo", name: "Full Set, holo", symbol: "square.stack.3d.up.fill", colors: [0xFF9EC4, 0xE0457B], shape: .hexagon, rarity: .holo, hint: "30 full days"),
        .init(id: "owl", name: "Night Owl", symbol: "moon.stars.fill", colors: [0x8A8FFF, 0x2A2F7A], shape: .circle, rarity: .common, hint: "Solve in Night mode"),
        .init(id: "owl-holo", name: "Night Owl, holo", symbol: "moon.stars.fill", colors: [0x8A8FFF, 0x2A2F7A], shape: .circle, rarity: .holo, hint: "50 solves in Night mode"),
        .init(id: "ink", name: "Inkslinger", symbol: "signature", colors: [0x8FB3E0, 0x24468A], shape: .squircle, rarity: .common, hint: "Medium or hard, no notes"),
        .init(id: "ink-holo", name: "Inkslinger, holo", symbol: "signature", colors: [0x8FB3E0, 0x24468A], shape: .squircle, rarity: .holo, hint: "25 solves with no notes"),

        // Trophies
        .init(id: "star", name: "Gold Star", symbol: "star.fill", colors: [0xFFE07A, 0xF0A500], shape: .seal, rarity: .common, hint: "Finish your first puzzle"),
        .init(id: "crown", name: "Crown", symbol: "crown.fill", colors: [0xFFD27A, 0xD98A00], shape: .circle, rarity: .rare, hint: "Beat a personal best"),
        .init(id: "calendar", name: "A Full Week", symbol: "calendar", colors: [0xFF8A7A, 0xD63C35], shape: .squircle, rarity: .rare, hint: "A 7-day streak"),
        .init(id: "sun", name: "Morning Sun", symbol: "sun.max.fill", colors: [0xFFE27A, 0xFF9B48], shape: .seal, rarity: .rare, hint: "A 30-day streak"),
        .init(id: "trophy-holo", name: "Hundred", symbol: "trophy.fill", colors: [0xFFE07A, 0xC98A00], shape: .hexagon, rarity: .holo, hint: "A 100-day streak"),
        .init(id: "rosette", name: "Rosette", symbol: "rosette", colors: [0xFF9EC4, 0xB0306A], shape: .circle, rarity: .rare, hint: "All three dailies of one day"),
        .init(id: "bolt", name: "Lightning", symbol: "bolt.fill", colors: [0xFFF07A, 0xF0B800], shape: .hexagon, rarity: .rare, hint: "Hard in under 10 minutes, no hints"),
        .init(id: "controller", name: "Sprite", symbol: "gamecontroller.fill", colors: [0xE6A4B8, 0x7B4F8A], shape: .squircle, rarity: .common, hint: "Finish in the Pixel style"),
        .init(id: "book", name: "Margins", symbol: "book.closed.fill", colors: [0xE8D2A8, 0xA8783C], shape: .squircle, rarity: .common, hint: "Finish in the Book style"),
    ]

    public static func sticker(_ id: String) -> Sticker? { byID[id] }

    private static let byID: [String: Sticker] = Dictionary(uniqueKeysWithValues: all.map { ($0.id, $0) })

    /// Stickers granted by one-off trophies.
    public static let trophyStickers: [String: String] = [
        "first": "star", "best": "crown", "streak7": "calendar", "streak30": "sun",
        "streak100": "trophy-holo", "trio": "rosette", "lightning": "bolt", "pixel": "controller", "book": "book",
    ]
}

/// Titles shown under a name. Earned at an accomplishment's second tier.
public enum TitleCatalog {
    public static let all: [(id: String, name: String)] = [
        ("solver", "Solver"), ("habit", "Regular"), ("purist", "Purist"), ("clean", "Clean Hands"),
        ("deep", "Deep Diver"), ("quick", "Quickdraw"), ("traveller", "Time Traveller"),
        ("completionist", "Completionist"), ("owl", "Night Owl"), ("ink", "Inkslinger"),
    ]

    public static func name(_ id: String?) -> String? {
        guard let id else { return nil }
        return all.first { $0.id == id }?.name
    }
}

// MARK: - Rendering

/// A die-cut sticker: white edge, gradient face, glyph, a soft gloss, and a slight tilt.
/// Holo stickers carry a rainbow film that moves when you tilt the phone.
public struct StickerView: View {
    let sticker: Sticker
    let size: CGFloat
    var locked = false
    var tilted = true

    public init(_ sticker: Sticker, size: CGFloat, locked: Bool = false, tilted: Bool = true) {
        self.sticker = sticker
        self.size = size
        self.locked = locked
        self.tilted = tilted
    }

    public var body: some View {
        let edge = size * 0.07
        ZStack {
            StickerShape(kind: sticker.shape)
                .fill(locked ? Color.gray.opacity(0.18) : .white)
            StickerShape(kind: sticker.shape)
                .inset(by: edge)
                .fill(face)
            if sticker.rarity == .holo && !locked {
                HoloFilm(shape: sticker.shape, inset: edge)
            }
            StickerShape(kind: sticker.shape)
                .inset(by: edge)
                .fill(LinearGradient(colors: [.white.opacity(locked ? 0 : 0.35), .clear], startPoint: .top, endPoint: .center))
            Image(systemName: locked ? "lock.fill" : sticker.symbol)
                .font(.system(size: size * (locked ? 0.26 : 0.4), weight: .bold))
                .foregroundStyle(locked ? Color.gray.opacity(0.55) : .white)
                .shadow(color: .black.opacity(locked ? 0 : 0.18), radius: size * 0.02, y: size * 0.015)
        }
        .frame(width: size, height: size)
        .compositingGroup()
        .shadow(color: .black.opacity(locked ? 0 : 0.18), radius: size * 0.06, y: size * 0.04)
        .rotationEffect(.degrees(tilted ? angle : 0))
        .accessibilityElement()
        .accessibilityLabel(locked ? "Locked sticker" : "\(sticker.name) sticker")
    }

    private var face: AnyShapeStyle {
        if locked { return AnyShapeStyle(Color.gray.opacity(0.28)) }
        let colors = sticker.colors.map { Color(hex: $0) }
        return AnyShapeStyle(LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing))
    }

    /// A stable, small tilt from the id, so a sticker always sits the same way.
    private var angle: Double {
        let hash = sticker.id.unicodeScalars.reduce(0) { ($0 &* 31 &+ Int($1.value)) & 0xFFFF }
        return Double(hash % 13) - 6
    }
}

struct StickerShape: InsettableShape {
    var kind: Sticker.Shape
    var insetAmount: CGFloat = 0

    func inset(by amount: CGFloat) -> StickerShape {
        var copy = self
        copy.insetAmount += amount
        return copy
    }

    func path(in rect: CGRect) -> Path {
        let r = rect.insetBy(dx: insetAmount, dy: insetAmount)
        switch kind {
        case .circle:
            return Path(ellipseIn: r)
        case .squircle:
            return Path(roundedRect: r, cornerRadius: r.width * 0.3, style: .continuous)
        case .hexagon:
            var p = Path()
            let c = CGPoint(x: r.midX, y: r.midY), radius = r.width / 2
            for i in 0..<6 {
                let a = Double(i) * .pi / 3 - .pi / 2
                let pt = CGPoint(x: c.x + radius * cos(a), y: c.y + radius * sin(a))
                if i == 0 { p.move(to: pt) } else { p.addLine(to: pt) }
            }
            p.closeSubpath()
            return p
        case .seal:
            // A scalloped badge: a circle whose radius ripples twelve times.
            var p = Path()
            let c = CGPoint(x: r.midX, y: r.midY), radius = r.width / 2
            let steps = 144
            for i in 0...steps {
                let a = Double(i) / Double(steps) * 2 * .pi
                let rr = radius * (0.93 + 0.07 * cos(a * 12))
                let pt = CGPoint(x: c.x + rr * cos(a), y: c.y + rr * sin(a))
                if i == 0 { p.move(to: pt) } else { p.addLine(to: pt) }
            }
            p.closeSubpath()
            return p
        }
    }
}

/// Rainbow foil that follows the device's tilt (or drifts slowly where there is no motion data).
struct HoloFilm: View {
    let shape: Sticker.Shape
    let inset: CGFloat
    @State private var tilt = TiltSource.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let foil: [Color] = [Color.red, .orange, .yellow, .green, .cyan, .blue, .purple, .red].map { $0.opacity(0.55) }

    var body: some View {
        if reduceMotion {
            // A still foil: no drift, no tilt.
            StickerShape(kind: shape)
                .inset(by: inset)
                .fill(AngularGradient(colors: Self.foil, center: .center, angle: .degrees(35)))
                .blendMode(.overlay)
        } else {
            TimelineView(.animation(minimumInterval: 1 / 30)) { (context: TimelineViewDefaultContext) in
                film(at: context.date)
            }
            .onAppear { tilt.retain() }
            .onDisappear { tilt.release() }
        }
    }

    private func film(at date: Date) -> some View {
        let drift = date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 8) / 8
        let angle = tilt.isAvailable ? tilt.roll * 120 : drift * 360
        let center = UnitPoint(x: 0.5 + tilt.roll * 0.3, y: 0.5 + tilt.pitch * 0.3)
        return StickerShape(kind: shape)
            .inset(by: inset)
            .fill(AngularGradient(colors: Self.foil, center: center, angle: .degrees(angle)))
            .blendMode(.overlay)
    }
}

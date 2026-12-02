import SwiftUI

/// The Quod mark, drawn natively: the pixel Q from Quod's 5×7 face built from voxel cubes, seen
/// straight on, with its diagonal tail in the accent. Same geometry as the app icon
/// (scripts/make-icon.swift) and the website's hero.
public struct VoxelQ: View {
    @Environment(\.theme) private var theme
    var size: CGFloat
    /// Ivory cubes for dark grounds; ink cubes for light ones.
    var onDark: Bool
    /// The tail's color; nil follows the theme's accent.
    var tint: Tint?

    public init(size: CGFloat = 64, onDark: Bool = true, tint: Tint? = nil) {
        self.size = size
        self.onDark = onDark
        self.tint = tint
    }

    private static let glyph = [".###.", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"].map(Array.init)
    private static let tail: Set<[Int]> = [[3, 2], [4, 3], [5, 4]]

    public var body: some View {
        let tail = (tint ?? theme.tint).voxel
        Canvas { ctx, canvas in
            let rows = Self.glyph.count, cols = Self.glyph[0].count
            let depth: CGFloat = 0.42 * 0.75
            let s = min(canvas.width / (CGFloat(cols) + depth), canvas.height / (CGFloat(rows) + depth))
            let dx = depth * s, dy = -depth * s
            let ox = (canvas.width - (CGFloat(cols) * s + dx)) / 2
            let oy = (canvas.height - (CGFloat(rows) * s - dy)) / 2 - dy
            func filled(_ r: Int, _ c: Int) -> Bool { r >= 0 && r < rows && c >= 0 && c < cols && Self.glyph[r][c] == "#" }
            func faces(_ r: Int, _ c: Int) -> (front: Color, top: Color, right: Color) {
                if Self.tail.contains([r, c]) { return (tail.front, tail.top, tail.side) }
                return onDark ? (Color(hex: 0xF7F1E6), .white, Color(hex: 0xCFC3AE))
                              : (Color(hex: 0x26262B), Color(hex: 0x4A4A52), Color(hex: 0x0E0E10))
            }
            for r in 0..<rows { for c in 0..<cols where filled(r, c) {
                let x = ox + CGFloat(c) * s, y = oy + CGFloat(r) * s, f = faces(r, c)
                if !filled(r - 1, c) {
                    var p = Path(); p.addLines([CGPoint(x: x, y: y), CGPoint(x: x + s, y: y), CGPoint(x: x + s + dx, y: y + dy), CGPoint(x: x + dx, y: y + dy)]); p.closeSubpath()
                    ctx.fill(p, with: .color(f.top))
                }
                if !filled(r, c + 1) {
                    var p = Path(); p.addLines([CGPoint(x: x + s, y: y), CGPoint(x: x + s + dx, y: y + dy), CGPoint(x: x + s + dx, y: y + s + dy), CGPoint(x: x + s, y: y + s)]); p.closeSubpath()
                    ctx.fill(p, with: .color(f.right))
                }
            }}
            for r in 0..<rows { for c in 0..<cols where filled(r, c) {
                ctx.fill(Path(CGRect(x: ox + CGFloat(c) * s - 0.25, y: oy + CGFloat(r) * s - 0.25, width: s + 0.5, height: s + 0.5)),
                         with: .color(faces(r, c).front))
            }}
        }
        .frame(width: size, height: size * (6 + 0.315) / (5 + 0.315))
        .accessibilityHidden(true)
    }
}

/// "Quod" in flat pixels: the icon's Q, then a narrow lowercase "uod". The Q's tail is the one
/// voxel in it, three cubes in the accent. Same grid as quod.app's header (site/scripts/marks.ts).
public struct QuodWordmark: View {
    @Environment(\.theme) private var theme
    @Environment(\.displayScale) private var displayScale
    /// Cap height in points. The cell snaps to whole device pixels, so the drawn height can be a
    /// fraction of a point shorter.
    var height: CGFloat

    public init(height: CGFloat = 16) { self.height = height }

    /// `#` ink, `*` tail cube, `.` paper. Letters are separated by one empty column.
    static let rows: [[Character]] = {
        let letters: [[String]] = [
            [".###.", "#...#", "#...#", "#.*.#", "#..*.", ".##.*"],
            ["....", "....", "#..#", "#..#", "#..#", ".###"],
            ["....", "....", ".##.", "#..#", "#..#", ".##."],
            ["...#", "...#", ".###", "#..#", "#..#", ".###"],
        ]
        return (0..<6).map { r in Array(letters.map { $0[r] }.joined(separator: ".")) }
    }()

    static var columns: Int { rows[0].count }

    public var body: some View {
        let cell = max(1, (height / 6 * displayScale).rounded(.down)) / displayScale
        let tail = theme.tint.voxel
        Canvas { ctx, _ in
            let rows = Self.rows
            let depth = (cell * 0.315 * displayScale).rounded() / displayScale
            func at(_ r: Int, _ c: Int) -> Character {
                r >= 0 && r < rows.count && c >= 0 && c < rows[r].count ? rows[r][c] : "."
            }
            // One path per colour, so neighbouring cells never show a seam.
            var ink = Path(), front = Path(), top = Path(), side = Path()
            for r in rows.indices { for c in rows[r].indices {
                let x = CGFloat(c) * cell, y = CGFloat(r) * cell
                switch at(r, c) {
                case "#": ink.addRect(CGRect(x: x, y: y, width: cell, height: cell))
                case "*":
                    front.addRect(CGRect(x: x, y: y, width: cell, height: cell))
                    if at(r - 1, c) != "*" {
                        top.addLines([CGPoint(x: x, y: y), CGPoint(x: x + cell, y: y),
                                      CGPoint(x: x + cell + depth, y: y - depth), CGPoint(x: x + depth, y: y - depth)])
                        top.closeSubpath()
                    }
                    if at(r, c + 1) != "*" {
                        side.addLines([CGPoint(x: x + cell, y: y), CGPoint(x: x + cell + depth, y: y - depth),
                                       CGPoint(x: x + cell + depth, y: y + cell - depth), CGPoint(x: x + cell, y: y + cell)])
                        side.closeSubpath()
                    }
                default: break
                }
            }}
            // The cubes recede behind the flat letters, so their faces go down first.
            ctx.fill(top, with: .color(tail.top))
            ctx.fill(side, with: .color(tail.side))
            ctx.fill(ink, with: .color(theme.palette.ink))
            ctx.fill(front, with: .color(tail.front))
        }
        .frame(width: cell * CGFloat(Self.columns), height: cell * 6)
        .accessibilityElement()
        .accessibilityLabel("Quod")
        .accessibilityAddTraits(.isHeader)
    }
}

/// The app icon for a tint, drawn live: the voxel Q on the icon's near-black ground.
public struct AppIconTile: View {
    var tint: Tint
    var size: CGFloat

    public init(tint: Tint, size: CGFloat = 48) {
        self.tint = tint
        self.size = size
    }

    public var body: some View {
        RoundedRectangle(cornerRadius: size * 0.225, style: .continuous)
            .fill(LinearGradient(colors: [Color(hex: 0x26272C), Color(hex: 0x0B0B0D)],
                                 startPoint: .topLeading, endPoint: UnitPoint(x: 0.3, y: 1)))
            .overlay(VoxelQ(size: size * 0.5, onDark: true, tint: tint).offset(y: size * 0.01))
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

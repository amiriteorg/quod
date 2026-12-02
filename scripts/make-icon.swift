// Draws the Quod app icon: the pixel Q from Quod's 5×7 Pixel face, built from voxel cubes and seen
// straight on. Each cube shows a sliver of its top and right side; the Q's diagonal tail is tangerine.
//
// Usage: swift scripts/make-icon.swift <output-dir>
// Writes AppIcon.png (any appearance), AppIcon-Dark.png and AppIcon-Tinted.png (grayscale for iOS tinting).
import AppKit

let glyph = [".###.", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"]
let tail: Set<[Int]> = [[3, 2], [4, 3], [5, 4]]

struct Faces { let front: UInt32; let top: UInt32; let right: UInt32 }
let ivory = Faces(front: 0xF7F1E6, top: 0xFFFFFF, right: 0xCFC3AE)
let tangerine = Faces(front: 0xF58A35, top: 0xFFC089, right: 0xB8520F)

func color(_ hex: UInt32, gray: Bool = false) -> CGColor {
    var r = CGFloat((hex >> 16) & 0xFF) / 255, g = CGFloat((hex >> 8) & 0xFF) / 255, b = CGFloat(hex & 0xFF) / 255
    if gray { let l = 0.2126 * r + 0.7152 * g + 0.0722 * b; r = l; g = l; b = l }
    return CGColor(srgbRed: r, green: g, blue: b, alpha: 1)
}

func draw(gray: Bool, to url: URL) {
    let S: CGFloat = 1024
    let ctx = CGContext(data: nil, width: Int(S), height: Int(S), bitsPerComponent: 8, bytesPerRow: 0,
                        space: CGColorSpace(name: CGColorSpace.sRGB)!,
                        bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
    ctx.translateBy(x: 0, y: S)
    ctx.scaleBy(x: 1, y: -1)

    // Ground: near-black with a faint lift toward the top left.
    let ground = CGGradient(colorsSpace: nil, colors: [color(0x26272C, gray: gray), color(0x0B0B0D, gray: gray)] as CFArray, locations: [0, 1])!
    ctx.drawLinearGradient(ground, start: CGPoint(x: 0, y: 0), end: CGPoint(x: S * 0.3, y: S), options: [.drawsAfterEndLocation])

    let cols = glyph[0].count, rows = glyph.count
    let s: CGFloat = 104, depth: CGFloat = 0.42
    let dx = depth * s * 0.75, dy = -depth * s * 0.75
    let ox = 512 - (CGFloat(cols) * s + dx) / 2
    let oy = 512 - (CGFloat(rows) * s - dy) / 2 - dy + 6

    // A soft shadow cast on the ground: the ellipse itself is drawn off-canvas and only its blur lands.
    ctx.saveGState()
    let shadowRect = CGRect(x: ox + CGFloat(cols) * s / 2 + dx / 2 - CGFloat(cols) * s * 0.46,
                            y: oy + CGFloat(rows) * s + 46 - 38, width: CGFloat(cols) * s * 0.92, height: 76)
    ctx.setShadow(offset: CGSize(width: 0, height: -4000), blur: 44, color: CGColor(gray: 0, alpha: 0.75))
    ctx.setFillColor(CGColor(gray: 0, alpha: 1))
    ctx.fillEllipse(in: shadowRect.offsetBy(dx: 0, dy: -4000))
    ctx.restoreGState()

    func filled(_ r: Int, _ c: Int) -> Bool {
        r >= 0 && r < rows && c >= 0 && c < cols && Array(glyph[r])[c] == "#"
    }
    func poly(_ pts: [CGPoint], _ fill: CGColor) {
        ctx.beginPath(); ctx.addLines(between: pts); ctx.closePath(); ctx.setFillColor(fill); ctx.fillPath()
    }
    // Sides first, then every front face over them.
    for r in 0..<rows { for c in 0..<cols where filled(r, c) {
        let f = tail.contains([r, c]) ? tangerine : ivory
        let x = ox + CGFloat(c) * s, y = oy + CGFloat(r) * s
        if !filled(r - 1, c) {
            poly([CGPoint(x: x, y: y), CGPoint(x: x + s, y: y), CGPoint(x: x + s + dx, y: y + dy), CGPoint(x: x + dx, y: y + dy)], color(f.top, gray: gray))
        }
        if !filled(r, c + 1) {
            poly([CGPoint(x: x + s, y: y), CGPoint(x: x + s + dx, y: y + dy), CGPoint(x: x + s + dx, y: y + s + dy), CGPoint(x: x + s, y: y + s)], color(f.right, gray: gray))
        }
    }}
    for r in 0..<rows { for c in 0..<cols where filled(r, c) {
        let f = tail.contains([r, c]) ? tangerine : ivory
        ctx.setFillColor(color(f.front, gray: gray))
        ctx.fill(CGRect(x: ox + CGFloat(c) * s - 0.5, y: oy + CGFloat(r) * s - 0.5, width: s + 1, height: s + 1))
    }}

    let rep = NSBitmapImageRep(cgImage: ctx.makeImage()!)
    try! rep.representation(using: .png, properties: [:])!.write(to: url)
}

let out = URL(fileURLWithPath: CommandLine.arguments[1])
draw(gray: false, to: out.appendingPathComponent("AppIcon.png"))
draw(gray: false, to: out.appendingPathComponent("AppIcon-Dark.png"))
draw(gray: true, to: out.appendingPathComponent("AppIcon-Tinted.png"))
